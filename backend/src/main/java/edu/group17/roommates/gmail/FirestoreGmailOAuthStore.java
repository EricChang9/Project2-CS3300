package edu.group17.roommates.gmail;

import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.Blob;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static edu.group17.roommates.gmail.GmailConnectionStatus.CONNECTED;
import static edu.group17.roommates.gmail.GmailConnectionStatus.DISCONNECTED;
import static java.nio.charset.StandardCharsets.UTF_8;

@Repository
@ConditionalOnProperty(name = "app.gmail.enabled", havingValue = "true")
public class FirestoreGmailOAuthStore implements GmailOAuthStore {
    private static final String STATES = "gmailOAuthStates";
    private static final String CONNECTIONS = "gmailOAuthConnections";
    private static final int NONCE_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final byte ENVELOPE_VERSION = 1;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Firestore firestore;
    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    public FirestoreGmailOAuthStore(Firestore firestore,
                                   @Value("${app.gmail.token-encryption-key:}") String encodedKey) {
        this.firestore = firestore;
        this.key = decodeKey(encodedKey);
    }

    @Override
    public void savePending(String stateId, Pending pending) {
        var fields = new HashMap<String, Object>();
        fields.put("uid", pending.uid());
        if (pending.revision() != null) fields.put("revision", pending.revision());
        fields.put("browserHash", pending.browserHash());
        fields.put("expiresAt", timestamp(pending.expiresAt()));
        fields.put("verifierEnvelope", encrypt(pending.codeVerifier().getBytes(UTF_8), stateContext(stateId, pending.uid())));
        await(firestore.collection(STATES).document(stateId).create(fields));
    }

    @Override
    public Optional<Pending> consumePending(String stateId, String browserHash, Instant now) {
        var reference = firestore.collection(STATES).document(stateId);
        return await(firestore.runTransaction(transaction -> {
            var document = await(transaction.get(reference));
            if (!document.exists() || !matchesHash(browserHash, document.getString("browserHash"))) {
                return Optional.empty();
            }
            var expiresAt = instant(document.getTimestamp("expiresAt"));
            if (!expiresAt.isAfter(now)) {
                transaction.delete(reference);
                return Optional.empty();
            }
            String uid = document.getString("uid");
            var verifier = decrypt(document.getBlob("verifierEnvelope"), stateContext(stateId, uid));
            try {
                var pending = new Pending(uid, document.getString("revision"), browserHash,
                        new String(verifier, UTF_8), expiresAt);
                transaction.delete(reference);
                return Optional.of(pending);
            } finally {
                Arrays.fill(verifier, (byte) 0);
            }
        }));
    }

    @Override
    public Connection read(String uid) {
        return connection(uid, await(connectionRef(uid).get()));
    }

    @Override
    public boolean replace(String uid, String expectedRevision, GmailConnectionStatus status, GmailOAuthTokens tokens) {
        String revision = UUID.randomUUID().toString();
        var fields = connectionFields(uid, revision, status, tokens);
        var reference = connectionRef(uid);
        return await(firestore.runTransaction(transaction -> {
            var document = await(transaction.get(reference));
            if (!Objects.equals(expectedRevision, revisionOf(document))) return false;
            transaction.set(reference, fields);
            return true;
        }));
    }

    @Override
    public Disconnection disconnect(String uid) {
        var reference = connectionRef(uid);
        var fields = connectionFields(uid, UUID.randomUUID().toString(), DISCONNECTED, null);
        var previous = await(firestore.runTransaction(transaction -> {
            var document = await(transaction.get(reference));
            // Keep a fresh revision even if there was no previous connection so pending flows cannot reconnect it.
            transaction.set(reference, fields);
            return document;
        }));
        try {
            var tokens = connection(uid, previous).tokens();
            return new Disconnection(tokens == null ? null : tokens.refreshToken(), false);
        } catch (ResponseStatusException failure) {
            // Local disconnection already committed. Revocation needs the previous credential.
            return new Disconnection(null, true);
        }
    }

    private Map<String, Object> connectionFields(String uid, String revision, GmailConnectionStatus status,
                                                  GmailOAuthTokens tokens) {
        if (status == null || (status == CONNECTED) != (tokens != null)) {
            throw new IllegalArgumentException("Invalid Gmail connection update");
        }
        if (tokens == null) return Map.of("revision", revision, "status", status.name());
        Blob envelope = encrypt(JSON.writeValueAsBytes(tokens), connectionContext(uid, revision));
        return Map.of("revision", revision, "status", status.name(), "tokenEnvelope", envelope);
    }

    private Connection connection(String uid, DocumentSnapshot document) {
        if (!document.exists()) return new Connection(null, DISCONNECTED, null);
        try {
            String revision = revisionOf(document);
            var status = GmailConnectionStatus.valueOf(document.getString("status"));
            if (status != CONNECTED) return new Connection(revision, status, null);

            byte[] plaintext = decrypt(document.getBlob("tokenEnvelope"), connectionContext(uid, revision));
            try {
                return new Connection(revision, status, JSON.readValue(plaintext, GmailOAuthTokens.class));
            } finally {
                Arrays.fill(plaintext, (byte) 0);
            }
        } catch (RuntimeException exception) {
            throw unavailable();
        }
    }

    private static String revisionOf(DocumentSnapshot document) {
        if (!document.exists()) return null;
        String revision = document.getString("revision");
        if (revision == null || revision.isBlank()) throw unavailable();
        return revision;
    }

    private DocumentReference connectionRef(String uid) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(uid.getBytes(UTF_8));
            return firestore.collection(CONNECTIONS).document(HexFormat.of().formatHex(digest));
        } catch (NoSuchAlgorithmException exception) {
            throw unavailable();
        }
    }

    private Blob encrypt(byte[] plaintext, String context) {
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        try {
            byte[] ciphertext = cipher(Cipher.ENCRYPT_MODE, nonce, context).doFinal(plaintext);
            var envelope = ByteBuffer.allocate(1 + NONCE_LENGTH + ciphertext.length);
            return Blob.fromBytes(envelope.put(ENVELOPE_VERSION).put(nonce).put(ciphertext).array());
        } catch (GeneralSecurityException exception) {
            throw unavailable();
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private byte[] decrypt(Blob envelope, String context) {
        if (envelope == null) throw unavailable();
        byte[] encoded = envelope.toBytes();
        if (encoded.length < 1 + NONCE_LENGTH + TAG_BITS / Byte.SIZE || encoded[0] != ENVELOPE_VERSION) {
            throw unavailable();
        }
        byte[] nonce = Arrays.copyOfRange(encoded, 1, 1 + NONCE_LENGTH);
        try {
            return cipher(Cipher.DECRYPT_MODE, nonce, context).doFinal(encoded, 1 + NONCE_LENGTH,
                    encoded.length - 1 - NONCE_LENGTH);
        } catch (GeneralSecurityException exception) {
            throw unavailable();
        }
    }

    private Cipher cipher(int mode, byte[] nonce, String context) throws GeneralSecurityException {
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(context.getBytes(UTF_8));
        return cipher;
    }

    private static SecretKeySpec decodeKey(String encodedKey) {
        try {
            if (encodedKey == null) throw new IllegalArgumentException();
            byte[] key = Base64.getDecoder().decode(encodedKey);
            try {
                if (key.length != 32) throw new IllegalArgumentException();
                return new SecretKeySpec(key, "AES");
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Gmail OAuth requires a base64-encoded 32-byte token encryption key");
        }
    }

    private static String stateContext(String stateId, String uid) {
        return "gmail-state-v1:" + stateId + ":" + uid;
    }

    private static String connectionContext(String uid, String revision) {
        return "gmail-connection-v1:" + uid.length() + ":" + uid + ":" + revision;
    }

    private static boolean matchesHash(String given, String stored) {
        return given != null && stored != null && MessageDigest.isEqual(given.getBytes(UTF_8), stored.getBytes(UTF_8));
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.ofTimeSecondsAndNanos(instant.getEpochSecond(), instant.getNano());
    }

    private static Instant instant(Timestamp timestamp) {
        if (timestamp == null) throw unavailable();
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(15, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (ExecutionException | TimeoutException exception) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Gmail authorization storage is unavailable");
    }
}
