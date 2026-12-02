package edu.group17.roommates.config;

import edu.group17.roommates.support.TestIdentityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Uses a real servlet container: MockMvc does not perform the container's forward to /error,
 * which is where rejection statuses used to be turned into 403.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.firestore.enabled=false", "app.gmail.enabled=false"})
@Import(TestIdentityConfiguration.class)
class ErrorStatusIntegrationTest {
    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> get(String path, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void anAllowedRequestKeepsItsErrorStatusInsteadOfBecomingForbidden() throws Exception {
        // Gmail is disabled, so this authenticated, permitted route has no handler: a 404 sent through /error.
        var response = get("/api/gmail/connection", token("alice"));
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).doesNotContain("Exception").doesNotContain("trace");
    }

    @Test void theErrorForwardDoesNotOpenProtectedOrUnlistedRoutes() throws Exception {
        assertThat(get("/api/gmail/connection", null).statusCode()).isEqualTo(401);
        assertThat(get("/api/not-a-route", token("alice")).statusCode()).isEqualTo(403);
        assertThat(get("/error", null).statusCode()).isEqualTo(401);
    }
}
