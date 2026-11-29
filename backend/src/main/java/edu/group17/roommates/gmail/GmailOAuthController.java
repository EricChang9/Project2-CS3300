package edu.group17.roommates.gmail;

import edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome;
import edu.group17.roommates.gmail.GmailOAuthService.RevocationOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;

@RestController
@RequestMapping("/api/gmail")
@ConditionalOnProperty(name = "app.gmail.enabled", havingValue = "true")
public class GmailOAuthController {
    private static final String SECURE_COOKIE = "__Host-gmail-oauth-binding";
    private static final String LOCAL_COOKIE = "gmail-oauth-binding";

    private final GmailOAuthService service;
    private final GmailOAuthSettings settings;

    public GmailOAuthController(GmailOAuthService service, GmailOAuthSettings settings) {
        this.service = service;
        this.settings = settings;
    }

    @PostMapping("/connect")
    public ResponseEntity<AuthorizationLink> connect(@AuthenticationPrincipal Jwt identity) {
        var start = service.start(identity.getSubject());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, browserCookie(start.browserNonce(), GmailOAuthService.STATE_TTL))
                .body(new AuthorizationLink(start.authorizationUrl()));
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(@RequestParam(required = false) String state,
                                         @RequestParam(required = false) String code,
                                         @RequestParam(required = false) String error,
                                         @CookieValue(name = SECURE_COOKIE, required = false) String secureNonce,
                                         @CookieValue(name = LOCAL_COOKIE, required = false) String localNonce) {
        CallbackOutcome outcome;
        try {
            outcome = service.complete(state, settings.secureCookies() ? secureNonce : localNonce, code, error);
        } catch (ResponseStatusException failure) {
            if (!failure.getStatusCode().isSameCodeAs(HttpStatus.SERVICE_UNAVAILABLE)) throw failure;
            return callbackRedirect(CallbackOutcome.PROVIDER_UNAVAILABLE, false);
        }
        return callbackRedirect(outcome, outcome != CallbackOutcome.INVALID_STATE);
    }

    @GetMapping("/connection")
    public ResponseEntity<Connection> connection(@AuthenticationPrincipal Jwt identity) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Connection(service.status(identity.getSubject())));
    }

    @DeleteMapping("/connection")
    public ResponseEntity<Disconnection> disconnect(@AuthenticationPrincipal Jwt identity) {
        var revocation = service.disconnect(identity.getSubject());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Disconnection(GmailConnectionStatus.DISCONNECTED, revocation));
    }

    private ResponseEntity<Void> callbackRedirect(CallbackOutcome outcome, boolean clearBinding) {
        String result = outcome.name().toLowerCase(Locale.ROOT).replace('_', '-');
        var response = ResponseEntity.status(HttpStatus.SEE_OTHER)
                .location(URI.create("/?gmail=" + result))
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer");
        if (clearBinding) response.header(HttpHeaders.SET_COOKIE, browserCookie("", Duration.ZERO));
        return response.build();
    }

    private String browserCookie(String value, Duration maxAge) {
        boolean secure = settings.secureCookies();
        return ResponseCookie.from(secure ? SECURE_COOKIE : LOCAL_COOKIE, value)
                .path("/")
                .maxAge(maxAge)
                .secure(secure)
                .httpOnly(true)
                .sameSite("Lax")
                .build().toString();
    }

    public record AuthorizationLink(URI authorizationUrl) {
        @Override
        public String toString() {
            return "AuthorizationLink[redacted]";
        }
    }
    public record Connection(GmailConnectionStatus status) {}
    public record Disconnection(GmailConnectionStatus status, RevocationOutcome revocation) {}
}
