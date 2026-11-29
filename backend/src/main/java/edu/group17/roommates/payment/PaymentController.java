package edu.group17.roommates.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class PaymentController {
    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping("/api/households/{householdId}/payment-requests/{requestId}/pay")
    public PaymentAttempt pay(@PathVariable String householdId, @PathVariable String requestId,
                              @RequestHeader("Idempotency-Key") String idempotencyKey,
                              @Valid @RequestBody MockPaymentRequest request,
                              @AuthenticationPrincipal Jwt identity) {
        return service.pay(householdId, requestId, identity.getSubject(), idempotencyKey,
                PaymentStatus.valueOf(request.scenario()));
    }

    public record MockPaymentRequest(@NotNull @Pattern(regexp = "SUCCEEDED|FAILED") String scenario) {}
}
