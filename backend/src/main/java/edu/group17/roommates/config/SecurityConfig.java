package edu.group17.roommates.config;

import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

@Configuration
@EnableWebSecurity
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        // Firebase authentication uses bearer headers. The Gmail callback verifies its own state and browser binding.
        return http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(resource -> resource.jwt(Customizer.withDefaults()))
                .authorizeHttpRequests(authorize -> authorize
                // Let Spring's error forward through, so a 400/404/410 from an allowed request keeps its
                // status instead of becoming 403. server.error.include-message=never keeps the body generic.
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/health", "/", "/index.html", "/assets/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/gmail/callback").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/me").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/gmail/connect").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/gmail/connection").authenticated()
                .requestMatchers(HttpMethod.DELETE, "/api/gmail/connection").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/households").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/households/*/expenses", "/api/households/*/expenses/*",
                        "/api/households/*/balances").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/expenses").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/settlements").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/households/*/payment-requests",
                        "/api/households/*/payment-requests/*").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/payment-requests").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/payment-requests/*/pay").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/payment-requests/*/reminders").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/households/*/expenses/*/messages",
                        "/api/households/*/payment-requests/*/messages").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/expenses/*/messages",
                        "/api/households/*/payment-requests/*/messages").authenticated()
                .requestMatchers(HttpMethod.POST, "/api/households/*/invitations", "/api/invitations/redeem").authenticated()
                .anyRequest().denyAll())
                .build();
    }
}
