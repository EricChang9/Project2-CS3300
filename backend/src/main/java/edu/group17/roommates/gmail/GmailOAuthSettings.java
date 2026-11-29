package edu.group17.roommates.gmail;

import java.net.URI;

public record GmailOAuthSettings(String clientId, String clientSecret, URI redirectUri) {
    public GmailOAuthSettings {
        if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
            throw new IllegalArgumentException("Gmail OAuth client ID and client secret are required");
        }
        if (redirectUri == null || redirectUri.getHost() == null || redirectUri.getRawUserInfo() != null
                || redirectUri.getRawQuery() != null || redirectUri.getRawFragment() != null
                || !"/api/gmail/callback".equals(redirectUri.getRawPath())
                || !("https".equals(redirectUri.getScheme()) || isLoopbackHttp(redirectUri))) {
            throw new IllegalArgumentException("Gmail OAuth redirect must use /api/gmail/callback over HTTPS or loopback HTTP");
        }
    }

    public boolean secureCookies() {
        return !isLoopbackHttp(redirectUri);
    }

    private static boolean isLoopbackHttp(URI uri) {
        return "http".equals(uri.getScheme()) && ("localhost".equalsIgnoreCase(uri.getHost())
                || "127.0.0.1".equals(uri.getHost()) || "[::1]".equals(uri.getHost()));
    }

    @Override
    public String toString() {
        return "GmailOAuthSettings[redacted]";
    }
}
