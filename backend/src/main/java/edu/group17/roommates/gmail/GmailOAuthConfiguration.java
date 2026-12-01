package edu.group17.roommates.gmail;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.gmail.enabled", havingValue = "true")
public class GmailOAuthConfiguration {
    @Bean
    GmailOAuthSettings gmailOAuthSettings(@Value("${app.gmail.client-id:}") String clientId,
                                         @Value("${app.gmail.client-secret:}") String clientSecret,
                                         @Value("${app.gmail.redirect-uri:}") String redirectUri) {
        URI uri;
        try {
            uri = URI.create(redirectUri);
        } catch (IllegalArgumentException failure) {
            throw new IllegalArgumentException("Invalid Gmail OAuth redirect URI");
        }
        return new GmailOAuthSettings(clientId, clientSecret, uri);
    }

    @Bean
    Clock gmailOAuthClock() {
        return Clock.systemUTC();
    }
}
