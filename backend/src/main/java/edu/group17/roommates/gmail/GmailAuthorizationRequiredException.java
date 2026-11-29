package edu.group17.roommates.gmail;

public class GmailAuthorizationRequiredException extends RuntimeException {
    public GmailAuthorizationRequiredException() {
        super("Connect or reauthorize Gmail before using it");
    }
}
