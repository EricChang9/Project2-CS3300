package edu.group17.roommates.gmail;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static edu.group17.roommates.gmail.GmailConnectionStatus.DISCONNECTED;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.CONNECTED;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.DENIED;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.INVALID_STATE;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.PROVIDER_UNAVAILABLE;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.REAUTHORIZATION_REQUIRED;
import static edu.group17.roommates.gmail.GmailOAuthService.RevocationOutcome.CONFIRMED;
import static edu.group17.roommates.gmail.GmailOAuthService.RevocationOutcome.NOT_ATTEMPTED;
import static edu.group17.roommates.gmail.GmailOAuthService.RevocationOutcome.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GmailOAuthServiceTest {
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private static final String ALICE = "alice";
    private static final String BOB = "bob";

    private final FakeProvider provider = new FakeProvider();
    private final MemoryStore store = new MemoryStore();
    private final GmailOAuthService service = serviceAt(NOW);

    @Test
    void callbackIsBoundToTheInitiatingBrowserAndUserAndCannotBeReplayed() throws Exception {
        var otherBrowser = service.start(BOB);
        var start = service.start(ALICE);

        assertEquals(INVALID_STATE, service.complete(state(start), otherBrowser.browserNonce(), "code", null));
        assertEquals(0, provider.exchanges);
        assertEquals(CONNECTED, complete(start));
        assertEquals(GmailConnectionStatus.CONNECTED, service.status(ALICE));
        assertEquals(DISCONNECTED, service.status(BOB));
        assertEquals(INVALID_STATE, complete(start));
        assertEquals(1, provider.exchanges);

        var challenge = MessageDigest.getInstance("SHA-256")
                .digest(provider.exchangedVerifier.getBytes(StandardCharsets.US_ASCII));
        assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(challenge), provider.challenge);
        assertNotEquals(state(start), start.browserNonce());
        assertNotEquals(state(start), provider.exchangedVerifier);
    }

    @Test
    void expiredOrDeniedStateDoesNotExchangeAnAuthorizationCode() {
        var expired = service.start(ALICE);
        var later = serviceAt(NOW.plus(GmailOAuthService.STATE_TTL));
        assertEquals(INVALID_STATE, later.complete(state(expired), expired.browserNonce(), "code", null));

        var denied = service.start(ALICE);
        assertEquals(DENIED, service.complete(state(denied), denied.browserNonce(), null, "access_denied"));
        assertEquals(INVALID_STATE, complete(denied));
        assertEquals(0, provider.exchanges);
        assertEquals(DISCONNECTED, service.status(ALICE));
    }

    @Test
    void failedReauthorizationPreservesTheExistingConnection() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        var previous = store.read(ALICE);
        provider.exchangeFailure = new GmailOAuthProviderException(false);
        assertEquals(PROVIDER_UNAVAILABLE, complete(service.start(ALICE)));
        assertEquals(previous, store.read(ALICE));

        provider.exchangeFailure = null;
        provider.exchangeTokens = new GmailOAuthTokens("unusable-access", null, NOW.plusSeconds(300));
        assertEquals(REAUTHORIZATION_REQUIRED, complete(service.start(ALICE)));
        assertEquals(previous, store.read(ALICE));
    }

    @Test
    void refreshPersistsTheNewAccessTokenAndKeepsAnOmittedRefreshToken() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        assertEquals("initial-access", service.accessToken(ALICE));
        assertEquals(0, provider.refreshes);

        assertEquals("refreshed-access", serviceAt(NOW.plusSeconds(3500)).accessToken(ALICE));
        assertEquals("initial-refresh", provider.refreshedToken);
        assertEquals("initial-refresh", store.read(ALICE).tokens().refreshToken());
        assertEquals("refreshed-access", store.read(ALICE).tokens().accessToken());
    }

    @Test
    void refreshesARejectedTokenBeforeExpiryAndReusesTheNewerStoredCredential() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));

        assertEquals("refreshed-access", service.refreshAccessToken(ALICE, "initial-access"));
        assertEquals("initial-refresh", provider.refreshedToken);
        assertEquals("refreshed-access", service.refreshAccessToken(ALICE, "initial-access"));
        assertEquals(1, provider.refreshes);
    }

    @Test
    void rejectedRefreshClearsCredentialsAndAllowsReauthorization() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        provider.refreshFailure = new GmailOAuthProviderException(true);

        assertThrows(GmailAuthorizationRequiredException.class, () -> serviceAt(NOW.plusSeconds(3600)).accessToken(ALICE));
        assertEquals(GmailConnectionStatus.REAUTHORIZATION_REQUIRED, service.status(ALICE));
        assertNull(store.read(ALICE).tokens());
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        assertEquals(GmailConnectionStatus.CONNECTED, service.status(ALICE));
    }

    @Test
    void disconnectClearsCredentialsAndCannotBeUndoneByAnOlderCallback() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        var older = service.start(ALICE);

        assertEquals(CONFIRMED, service.disconnect(ALICE));
        assertEquals(List.of("initial-refresh"), provider.revoked);
        assertNull(store.read(ALICE).tokens());
        assertEquals(DISCONNECTED, service.status(ALICE));
        assertEquals(INVALID_STATE, complete(older));
        assertEquals(1, provider.exchanges);
        assertEquals(NOT_ATTEMPTED, service.disconnect(ALICE));
        assertEquals(1, provider.revoked.size());
    }

    @Test
    void disconnectStaysEffectiveIfRevocationFailsOrRefreshWasAlreadyInFlight() {
        assertEquals(CONNECTED, complete(service.start(ALICE)));
        provider.revokeFailure = true;
        provider.duringRefresh = () -> assertEquals(UNCONFIRMED, service.disconnect(ALICE));

        assertThrows(GmailAuthorizationRequiredException.class, () -> serviceAt(NOW.plusSeconds(3600)).accessToken(ALICE));
        assertEquals(List.of("initial-refresh"), provider.revoked);
        assertEquals(DISCONNECTED, service.status(ALICE));
        assertNull(store.read(ALICE).tokens());
        assertEquals(NOT_ATTEMPTED, service.disconnect(ALICE));
    }

    private GmailOAuthService serviceAt(Instant instant) {
        return new GmailOAuthService(provider, store, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static String state(GmailOAuthService.ConnectionStart start) {
        return start.authorizationUrl().getQuery().substring("state=".length());
    }

    private GmailOAuthService.CallbackOutcome complete(GmailOAuthService.ConnectionStart start) {
        return service.complete(state(start), start.browserNonce(), "code", null);
    }

    private static final class FakeProvider implements GmailOAuthProvider {
        private String challenge;
        private String exchangedVerifier;
        private int exchanges;
        private String refreshedToken;
        private int refreshes;
        private final List<String> revoked = new ArrayList<>();
        private boolean revokeFailure;
        private Runnable duringRefresh = () -> {};
        private GmailOAuthProviderException exchangeFailure;
        private GmailOAuthProviderException refreshFailure;
        private GmailOAuthTokens exchangeTokens = new GmailOAuthTokens("initial-access", "initial-refresh", NOW.plusSeconds(3540));

        @Override
        public URI authorizationUri(String state, String codeChallenge) {
            challenge = codeChallenge;
            return URI.create("https://consent.example/?state=" + state);
        }

        @Override
        public GmailOAuthTokens exchangeCode(String code, String verifier) {
            exchanges++;
            exchangedVerifier = verifier;
            if (exchangeFailure != null) throw exchangeFailure;
            return exchangeTokens;
        }

        @Override
        public GmailOAuthTokens refresh(String refreshToken) {
            refreshedToken = refreshToken;
            refreshes++;
            duringRefresh.run();
            if (refreshFailure != null) throw refreshFailure;
            return new GmailOAuthTokens("refreshed-access", null, NOW.plusSeconds(7100));
        }

        @Override
        public void revoke(String refreshToken) {
            revoked.add(refreshToken);
            if (revokeFailure) throw new GmailOAuthProviderException(false);
        }
    }

    private static final class MemoryStore implements GmailOAuthStore {
        private final Map<String, Connection> connections = new HashMap<>();
        private final Map<String, Pending> states = new HashMap<>();

        @Override
        public void savePending(String stateId, Pending pending) {
            states.put(stateId, pending);
        }

        @Override
        public Optional<Pending> consumePending(String stateId, String browserHash, Instant now) {
            var pending = states.get(stateId);
            if (pending == null || !pending.browserHash().equals(browserHash) || !pending.expiresAt().isAfter(now)) {
                return Optional.empty();
            }
            return Optional.of(states.remove(stateId));
        }

        @Override
        public Connection read(String uid) {
            return connections.getOrDefault(uid, new Connection(null, DISCONNECTED, null));
        }

        @Override
        public boolean replace(String uid, String expectedRevision, GmailConnectionStatus status, GmailOAuthTokens tokens) {
            if (!Objects.equals(read(uid).revision(), expectedRevision)) return false;
            connections.put(uid, new Connection(UUID.randomUUID().toString(), status, tokens));
            return true;
        }

        @Override
        public Disconnection disconnect(String uid) {
            var previous = read(uid);
            replace(uid, previous.revision(), DISCONNECTED, null);
            return new Disconnection(previous.tokens() == null ? null : previous.tokens().refreshToken(), false);
        }
    }
}
