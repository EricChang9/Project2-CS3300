package edu.group17.roommates.payment;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class ReminderController {
    private final ReminderService service;

    public ReminderController(ReminderService service) {
        this.service = service;
    }

    @PostMapping("/api/households/{householdId}/payment-requests/{requestId}/reminders")
    public ResponseEntity<ReminderReceipt> remind(@PathVariable String householdId, @PathVariable String requestId,
                                                  @RequestHeader("Idempotency-Key") String idempotencyKey,
                                                  @AuthenticationPrincipal Jwt identity) {
        var receipt = service.requestReminder(householdId, requestId, identity.getSubject(), idempotencyKey);
        return ResponseEntity.status(receipt.pending() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(receipt);
    }
}
