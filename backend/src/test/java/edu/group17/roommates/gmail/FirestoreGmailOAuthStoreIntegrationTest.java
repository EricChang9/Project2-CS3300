package edu.group17.roommates.gmail;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.FirestoreOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.gmail.GmailConnectionStatus.CONNECTED;
import static edu.group17.roommates.gmail.GmailConnectionStatus.DISCONNECTED;
import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
class FirestoreGmailOAuthStoreIntegrationTest {
    private static final String TEST_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final String VERIFIER = "fake-pkce-verifier-only-for-the-emulator";
    private static final Instant NOW = Instant.parse("2026-11-29T18:00:00Z");
    private static final GmailOAuthTokens TOKENS = new GmailOAuthTokens(
            "fake-access-token-only-for-the-emulator", "fake-refresh-token-only-for-the-emulator", NOW.plusSeconds(3600));

    private final String uid = "gmail-user/" + UUID.randomUUID();
    private final List<DocumentReference> cleanup = new ArrayList<>();
    private Firestore firestore;
    private FirestoreGmailOAuthStore store;

    @BeforeEach
    void connectToEmulator() {
        firestore = FirestoreOptions.newBuilder().setProjectId("demo-roommate-expenses")
                .setEmulatorHost(System.getenv("FIRESTORE_EMULATOR_HOST"))
                .setCredentials(new FirestoreOptions.EmulatorCredentials()).build().getService();
        store = new FirestoreGmailOAuthStore(firestore, TEST_KEY);
    }

    @AfterEach
    void removeFixtures() throws Exception {
        if (firestore == null) return;
        try {
            for (var reference : cleanup) reference.delete().get(10, TimeUnit.SECONDS);
        } finally {
            firestore.close();
        }
    }

    @Test
    void storesOnlyAnEncryptedVerifierAndConsumesStateForTheMatchingBrowserOnce() throws Exception {
        var reference = stateReference();
        String browserHash = digest("test-browser-cookie");
        var pending = new GmailOAuthStore.Pending(uid, "prior-revision", browserHash, VERIFIER, NOW.plusSeconds(300));
        store.savePending(reference.getId(), pending);

        var saved = reference.get().get(10, TimeUnit.SECONDS);
        assertEquals(Set.of("uid", "revision", "browserHash", "expiresAt", "verifierEnvelope"), saved.getData().keySet());
        assertEquals(browserHash, saved.getString("browserHash"));
        String envelope = new String(saved.getBlob("verifierEnvelope").toBytes(), ISO_8859_1);
        assertFalse(envelope.contains(VERIFIER));

        assertTrue(store.consumePending(reference.getId(), digest("different-browser"), NOW).isEmpty());
        assertTrue(reference.get().get(10, TimeUnit.SECONDS).exists());
        assertEquals(pending, store.consumePending(reference.getId(), browserHash, NOW).orElseThrow());
        assertTrue(store.consumePending(reference.getId(), browserHash, NOW).isEmpty());
        assertFalse(reference.get().get(10, TimeUnit.SECONDS).exists());
    }

    @Test
    void rejectsAndDeletesExpiredState() throws Exception {
        var reference = stateReference();
        String browserHash = digest("test-browser-cookie");
        store.savePending(reference.getId(), new GmailOAuthStore.Pending(uid, null, browserHash, VERIFIER, NOW));

        assertTrue(store.consumePending(reference.getId(), browserHash, NOW).isEmpty());
        assertFalse(reference.get().get(10, TimeUnit.SECONDS).exists());
    }

    @Test
    void onlyOneConcurrentCallbackCanConsumeState() throws Exception {
        var reference = stateReference();
        String browserHash = digest("test-browser-cookie");
        store.savePending(reference.getId(), new GmailOAuthStore.Pending(uid, null, browserHash, VERIFIER,
                NOW.plusSeconds(300)));

        var results = concurrently(() -> store.consumePending(reference.getId(), browserHash, NOW),
                () -> store.consumePending(reference.getId(), browserHash, NOW));

        assertEquals(1, results.stream().filter(result -> result.isPresent()).count());
        assertFalse(reference.get().get(10, TimeUnit.SECONDS).exists());
    }

    @Test
    void encryptsTokenDataAndRejectsAnEnvelopeCopiedToAnotherUser() throws Exception {
        var reference = connectionReference(uid);
        assertEquals(new GmailOAuthStore.Connection(null, DISCONNECTED, null), store.read(uid));
        assertTrue(store.replace(uid, null, CONNECTED, TOKENS));

        var saved = reference.get().get(10, TimeUnit.SECONDS);
        assertEquals(Set.of("revision", "status", "tokenEnvelope"), saved.getData().keySet());
        String ciphertext = new String(saved.getBlob("tokenEnvelope").toBytes(), ISO_8859_1);
        assertFalse(ciphertext.contains(TOKENS.accessToken()));
        assertFalse(ciphertext.contains(TOKENS.refreshToken()));
        assertEquals(TOKENS, store.read(uid).tokens());

        String other = "other-gmail-user/" + UUID.randomUUID();
        connectionReference(other).set(saved.getData()).get(10, TimeUnit.SECONDS);
        var error = assertThrows(ResponseStatusException.class, () -> store.read(other));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.getStatusCode());
        assertNull(error.getCause());
    }

    @Test
    void successfulReplacementChangesRevisionAndRejectsConcurrentStaleWriters() throws Exception {
        connectionReference(uid);
        assertTrue(store.replace(uid, null, CONNECTED, TOKENS));
        var previous = store.read(uid);

        var replacement = new GmailOAuthTokens("fake-new-access-token", TOKENS.refreshToken(), NOW.plusSeconds(7200));
        var results = concurrently(() -> store.replace(uid, previous.revision(), CONNECTED, replacement),
                () -> store.replace(uid, previous.revision(), CONNECTED, replacement));

        assertEquals(1, results.stream().filter(Boolean::booleanValue).count());
        var current = store.read(uid);
        assertNotEquals(previous.revision(), current.revision());
        assertEquals(replacement, current.tokens());
    }

    @Test
    void disconnectRemovesTokensAndInvalidatesPendingWritersEvenWithoutAPreviousConnection() throws Exception {
        var reference = connectionReference(uid);
        assertTrue(store.replace(uid, null, CONNECTED, TOKENS));
        var connected = store.read(uid);

        assertEquals(new GmailOAuthStore.Disconnection(TOKENS.refreshToken(), false), store.disconnect(uid));
        var disconnected = store.read(uid);
        assertNotEquals(connected.revision(), disconnected.revision());
        assertEquals(DISCONNECTED, disconnected.status());
        assertNull(disconnected.tokens());
        assertEquals(Set.of("revision", "status"), reference.get().get(10, TimeUnit.SECONDS).getData().keySet());
        assertFalse(store.replace(uid, connected.revision(), CONNECTED, TOKENS));

        String newUser = "never-connected/" + UUID.randomUUID();
        connectionReference(newUser);
        assertEquals(new GmailOAuthStore.Disconnection(null, false), store.disconnect(newUser));
        assertNotNull(store.read(newUser).revision());
        assertFalse(store.replace(newUser, null, CONNECTED, TOKENS));
    }

    @Test
    void disconnectRemovesAnUnreadableEnvelopeAndReportsRevocationIsUnconfirmed() throws Exception {
        var reference = connectionReference(uid);
        assertTrue(store.replace(uid, null, CONNECTED, TOKENS));
        String earlierRevision = store.read(uid).revision();
        byte[] differentKey = new byte[32];
        differentKey[0] = 1;
        var differentStore = new FirestoreGmailOAuthStore(firestore, Base64.getEncoder().encodeToString(differentKey));

        assertThrows(ResponseStatusException.class, () -> differentStore.read(uid));
        assertEquals(new GmailOAuthStore.Disconnection(null, true), differentStore.disconnect(uid));

        var disconnected = differentStore.read(uid);
        assertEquals(DISCONNECTED, disconnected.status());
        assertNotEquals(earlierRevision, disconnected.revision());
        assertEquals(Set.of("revision", "status"), reference.get().get(10, TimeUnit.SECONDS).getData().keySet());
        assertFalse(store.replace(uid, earlierRevision, CONNECTED, TOKENS));
    }

    private DocumentReference stateReference() throws Exception {
        var reference = firestore.collection("gmailOAuthStates").document(digest(UUID.randomUUID().toString()));
        cleanup.add(reference);
        return reference;
    }

    private DocumentReference connectionReference(String user) throws Exception {
        var reference = firestore.collection("gmailOAuthConnections").document(digest(user));
        cleanup.add(reference);
        return reference;
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(UTF_8)));
    }

    private static <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = List.of(first, second).stream().map(operation -> workers.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS), "Workers were not released");
                return operation.call();
            })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Workers did not start");
            start.countDown();
            return List.of(results.getFirst().get(30, TimeUnit.SECONDS), results.getLast().get(30, TimeUnit.SECONDS));
        }
    }
}
