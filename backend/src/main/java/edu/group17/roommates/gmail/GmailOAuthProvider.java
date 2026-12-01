package edu.group17.roommates.gmail;

import java.net.URI;

public interface GmailOAuthProvider {
    URI authorizationUri(String state, String codeChallenge);
    GmailOAuthTokens exchangeCode(String code, String verifier);
    GmailOAuthTokens refresh(String refreshToken);
    void revoke(String refreshToken);
}
