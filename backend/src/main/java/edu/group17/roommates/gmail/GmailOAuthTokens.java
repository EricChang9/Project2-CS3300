package edu.group17.roommates.gmail;

import java.time.Instant;

/** Server-side Google OAuth credentials. */
public record GmailOAuthTokens(String accessToken, String refreshToken, Instant expiresAt) {
    @Override
    public String toString() {
        return "GmailOAuthTokens[redacted]";
    }
}
