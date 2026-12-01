package edu.group17.roommates.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
@RequestMapping("/api/households/{householdId}/payment-requests")
public class PaymentRequestController {
    private final PaymentRequestService service;

    public PaymentRequestController(PaymentRequestService service) {
        this.service = service;
    }

    /** The creditor comes from the token; amount, currency, and parties come from the stored share. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentRequestView create(@PathVariable String householdId, @Valid @RequestBody CreateRequest request,
                                     @AuthenticationPrincipal Jwt identity) {
        return service.create(householdId, identity.getSubject(), request.expenseId(), request.debtorId(),
                request.dueDate());
    }

    @GetMapping
    public PaymentRequestView.Page list(@PathVariable String householdId, @AuthenticationPrincipal Jwt identity) {
        return service.list(householdId, identity.getSubject());
    }

    @GetMapping("/{requestId}")
    public PaymentRequestView find(@PathVariable String householdId, @PathVariable String requestId,
                                   @AuthenticationPrincipal Jwt identity) {
        return service.find(householdId, requestId, identity.getSubject());
    }

    public record CreateRequest(@NotBlank @Size(max = 128) String expenseId,
                                @NotBlank @Size(max = 128) String debtorId,
                                @Size(max = 10) String dueDate) {}
}
