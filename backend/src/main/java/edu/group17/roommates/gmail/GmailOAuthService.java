package edu.group17.roommates.gmail;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "app.gmail.enabled", havingValue = "true")
public class GmailOAuthService {
    public static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);
    private static final Pattern NONCE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Base64.Encoder BASE64_URL = Base64.getUrlEncoder().withoutPadding();

    private final GmailOAuthProvider provider;
    private final GmailOAuthStore store;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public GmailOAuthService(GmailOAuthProvider provider, GmailOAuthStore store,
                            @Qualifier("gmailOAuthClock") Clock clock) {
        this.provider = provider;
        this.store = store;
        this.clock = clock;
    }

    public ConnectionStart start(String uid) {
        requireUid(uid);
        String state = randomNonce();
        String browserNonce = randomNonce();
        String verifier = randomNonce();
        URI authorizationUrl = provider.authorizationUri(state, BASE64_URL.encodeToString(sha256(verifier)));
        var pending = new GmailOAuthStore.Pending(uid, store.read(uid).revision(), digest(browserNonce), verifier,
                clock.instant().plus(STATE_TTL));
        store.savePending(digest(state), pending);
        return new ConnectionStart(authorizationUrl, browserNonce);
    }

    public CallbackOutcome complete(String state, String browserNonce, String code, String error) {
        if (!isNonce(state) || !isNonce(browserNonce)) return CallbackOutcome.INVALID_STATE;
        var pending = store.consumePending(digest(state), digest(browserNonce), clock.instant()).orElse(null);
        if (pending == null || !Objects.equals(pending.revision(), store.read(pending.uid()).revision())) {
            return CallbackOutcome.INVALID_STATE;
        }
        if ("access_denied".equals(error)) return CallbackOutcome.DENIED;
        if (error != null || code == null || code.isBlank() || code.length() > 4096) {
            return CallbackOutcome.REAUTHORIZATION_REQUIRED;
        }

        GmailOAuthTokens tokens;
        try {
            tokens = provider.exchangeCode(code, pending.codeVerifier());
        } catch (GmailOAuthProviderException failure) {
            return failure.authorizationRejected() ? CallbackOutcome.REAUTHORIZATION_REQUIRED
                    : CallbackOutcome.PROVIDER_UNAVAILABLE;
        }
        if (!usableAccess(tokens, clock.instant()) || !nonblank(tokens.refreshToken())) {
            return CallbackOutcome.REAUTHORIZATION_REQUIRED;
        }
        return store.replace(pending.uid(), pending.revision(), GmailConnectionStatus.CONNECTED, tokens)
                ? CallbackOutcome.CONNECTED : CallbackOutcome.INVALID_STATE;
    }

    public GmailConnectionStatus status(String uid) {
        requireUid(uid);
        return store.read(uid).status();
    }

    /** Obtains a Gmail credential for a trusted backend caller. */
    public String accessToken(String uid) {
        var current = readConnected(uid);
        var tokens = current.tokens();
        if (usableAccess(tokens, clock.instant().plus(REFRESH_MARGIN))) return tokens.accessToken();
        return refresh(uid, current);
    }

    /** Replaces a credential explicitly rejected by Gmail, or uses a newer credential already stored for the sender. */
    public String refreshAccessToken(String uid, String rejectedAccessToken) {
        var current = readConnected(uid);
        var tokens = current.tokens();
        if (!Objects.equals(tokens.accessToken(), rejectedAccessToken)
                && usableAccess(tokens, clock.instant().plus(REFRESH_MARGIN))) {
            return tokens.accessToken();
        }
        return refresh(uid, current);
    }

    private GmailOAuthStore.Connection readConnected(String uid) {
        requireUid(uid);
        var current = store.read(uid);
        if (current.status() != GmailConnectionStatus.CONNECTED) throw new GmailAuthorizationRequiredException();
        return current;
    }

    private String refresh(String uid, GmailOAuthStore.Connection current) {
        var tokens = current.tokens();
        GmailOAuthTokens refreshed;
        try {
            refreshed = provider.refresh(tokens.refreshToken());
        } catch (GmailOAuthProviderException failure) {
            if (!failure.authorizationRejected()) throw failure;
            if (store.replace(uid, current.revision(), GmailConnectionStatus.REAUTHORIZATION_REQUIRED, null)) {
                throw new GmailAuthorizationRequiredException();
            }
            return accessTokenAfterConcurrentChange(uid);
        }
        if (!usableAccess(refreshed, clock.instant())) throw new GmailOAuthProviderException(false);
        var updated = new GmailOAuthTokens(refreshed.accessToken(), nonblank(refreshed.refreshToken())
                ? refreshed.refreshToken() : tokens.refreshToken(), refreshed.expiresAt());
        return store.replace(uid, current.revision(), GmailConnectionStatus.CONNECTED, updated)
                ? updated.accessToken() : accessTokenAfterConcurrentChange(uid);
    }

    public RevocationOutcome disconnect(String uid) {
        requireUid(uid);
        var previous = store.disconnect(uid);
        if (previous.credentialsUnreadable()) return RevocationOutcome.UNCONFIRMED;
        if (previous.refreshToken() == null) return RevocationOutcome.NOT_ATTEMPTED;
        try {
            provider.revoke(previous.refreshToken());
            return RevocationOutcome.CONFIRMED;
        } catch (GmailOAuthProviderException failure) {
            return RevocationOutcome.UNCONFIRMED;
        }
    }

    private String accessTokenAfterConcurrentChange(String uid) {
        var latest = readConnected(uid);
        if (!usableAccess(latest.tokens(), clock.instant())) throw new GmailOAuthProviderException(false);
        return latest.tokens().accessToken();
    }

    private String randomNonce() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return BASE64_URL.encodeToString(bytes);
    }

    private static boolean isNonce(String value) {
        return value != null && NONCE.matcher(value).matches();
    }

    private static String digest(String value) {
        return HexFormat.of().formatHex(sha256(value));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static void requireUid(String uid) {
        if (uid == null || uid.isBlank() || uid.length() > 128) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private static boolean usableAccess(GmailOAuthTokens tokens, Instant after) {
        return tokens != null && nonblank(tokens.accessToken()) && tokens.expiresAt() != null
                && tokens.expiresAt().isAfter(after);
    }

    private static boolean nonblank(String value) {
        return value != null && !value.isBlank();
    }

    public record ConnectionStart(URI authorizationUrl, String browserNonce) {
        @Override
        public String toString() {
            return "GmailOAuthService.ConnectionStart[redacted]";
        }
    }

    public enum CallbackOutcome {
        CONNECTED,
        DENIED,
        INVALID_STATE,
        REAUTHORIZATION_REQUIRED,
        PROVIDER_UNAVAILABLE
    }

    public enum RevocationOutcome {
        CONFIRMED,
        UNCONFIRMED,
        NOT_ATTEMPTED
    }
}
