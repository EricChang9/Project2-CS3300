package edu.group17.roommates.gmail;

import java.time.Instant;
import java.util.Optional;

public interface GmailOAuthStore {
    void savePending(String stateId, Pending pending);
    Optional<Pending> consumePending(String stateId, String browserHash, Instant now);
    Connection read(String uid);
    boolean replace(String uid, String expectedRevision, GmailConnectionStatus status, GmailOAuthTokens tokens);
    Disconnection disconnect(String uid);

    record Pending(String uid, String revision, String browserHash, String codeVerifier, Instant expiresAt) {
        @Override
        public String toString() {
            return "GmailOAuthStore.Pending[redacted]";
        }
    }

    record Connection(String revision, GmailConnectionStatus status, GmailOAuthTokens tokens) {}

    record Disconnection(String refreshToken, boolean credentialsUnreadable) {
        @Override
        public String toString() {
            return "GmailOAuthStore.Disconnection[redacted]";
        }
    }
}
