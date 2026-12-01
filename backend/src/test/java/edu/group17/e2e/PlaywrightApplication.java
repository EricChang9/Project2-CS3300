package edu.group17.e2e;

import edu.group17.roommates.RoommateExpensesApplication;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/** Explicit test launcher, outside the production application's component scan. */
public final class PlaywrightApplication {
    private PlaywrightApplication() {}

    public static void main(String[] args) {
        String emulator = requireLocalEmulator(System.getenv("FIRESTORE_EMULATOR_HOST"));
        String project = TestIdentityConfiguration.PROJECT;
        SpringApplication.run(new Class<?>[] {RoommateExpensesApplication.class, FixturesConfiguration.class},
                new String[] {"--server.address=127.0.0.1", "--server.port=18080", "--app.firestore.enabled=true",
                        "--app.firestore.project-id=" + project, "--app.firestore.emulator-host=" + emulator,
                        "--app.auth.project-id=" + project, "--app.gmail.enabled=false", "--app.email.provider=fake"});
    }

    private static String requireLocalEmulator(String host) {
        if (host == null || !host.matches("(?:127\\.0\\.0\\.1|localhost):[1-9]\\d{0,4}")
                || Integer.parseInt(host.substring(host.lastIndexOf(':') + 1)) > 65_535) {
            throw new IllegalStateException("Playwright requires FIRESTORE_EMULATOR_HOST on local loopback");
        }
        return host;
    }

    @TestConfiguration(proxyBeanMethods = false)
    @Import({TestIdentityConfiguration.class, PlaywrightFixtures.class})
    static class FixturesConfiguration {
        @Bean
        @Order(0)
        SecurityFilterChain playwrightFixtures(HttpSecurity http) throws Exception {
            String identities = "/api/test-support/identity/*";
            return http.securityMatcher(identities, "/api/test-support/households/*",
                            "/api/households/*/payment-requests", "/api/households/*/payment-requests/*")
                    .csrf(AbstractHttpConfigurer::disable)
                    .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                    .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
                    .authorizeHttpRequests(authorize -> authorize.requestMatchers(HttpMethod.GET, identities).permitAll()
                            .anyRequest().authenticated())
                    .build();
        }
    }
}
