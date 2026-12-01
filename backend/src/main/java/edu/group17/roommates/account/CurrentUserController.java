package edu.group17.roommates.account;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.beans.factory.ObjectProvider;

@RestController
public class CurrentUserController {
    private final ObjectProvider<UserProfileStore> profiles;
    public CurrentUserController(ObjectProvider<UserProfileStore> profiles) { this.profiles = profiles; }

    @GetMapping("/api/me")
    public CurrentUser currentUser(@AuthenticationPrincipal Jwt identity) {
        var store = profiles.getIfAvailable();
        String displayName = identity.getClaimAsString("name");
        String email = identity.getClaimAsString("email");
        if (store != null) {
            boolean verified = Boolean.TRUE.equals(identity.getClaim("email_verified"))
                    && identity.getClaim("email") instanceof String;
            store.sync(identity.getSubject(), displayName, email, verified);
        }
        return new CurrentUser(identity.getSubject(), email, displayName);
    }

    public record CurrentUser(String uid, String email, String displayName) {}
}
