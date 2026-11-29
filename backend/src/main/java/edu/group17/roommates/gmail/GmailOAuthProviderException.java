package edu.group17.roommates.gmail;

/** Carries only a safe classification of a provider failure. */
public class GmailOAuthProviderException extends RuntimeException {
    private final boolean authorizationRejected;

    public GmailOAuthProviderException(boolean authorizationRejected) {
        super(authorizationRejected ? "Google rejected Gmail authorization" : "Gmail OAuth provider is unavailable");
        this.authorizationRejected = authorizationRejected;
    }

    public boolean authorizationRejected() {
        return authorizationRejected;
    }
}
