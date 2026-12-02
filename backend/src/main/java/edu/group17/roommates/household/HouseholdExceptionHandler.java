package edu.group17.roommates.household;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import edu.group17.roommates.discussion.DiscussionController;
import edu.group17.roommates.expense.ExpenseController;
import edu.group17.roommates.payment.PaymentController;
import edu.group17.roommates.payment.PaymentRequestController;
import edu.group17.roommates.payment.ReminderController;

@RestControllerAdvice(assignableTypes = {HouseholdController.class, ExpenseController.class, edu.group17.roommates.invitation.InvitationController.class,
        edu.group17.roommates.account.CurrentUserController.class, PaymentController.class, ReminderController.class,
        DiscussionController.class, PaymentRequestController.class})
public class HouseholdExceptionHandler {
    // Do not let Spring's default validation log include submitted invitation codes.
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request fields");
    }

    @ExceptionHandler(HouseholdStorageException.class)
    public ProblemDetail unavailable() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, "Household storage is unavailable");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidRequest() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid request");
    }
}
