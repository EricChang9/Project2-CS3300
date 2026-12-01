package edu.group17.roommates.payment;

import com.google.api.core.ApiFuture;
import edu.group17.roommates.household.HouseholdStorageException;
import org.springframework.web.server.ResponseStatusException;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

final class PaymentFirestore {
    static final String REQUESTS = "paymentRequests";
    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private PaymentFirestore() {}

    static boolean validResourceId(String id) {
        return id != null && RESOURCE_ID.matcher(id).matches();
    }

    static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(15, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new HouseholdStorageException(exception);
        } catch (ExecutionException | TimeoutException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ResponseStatusException status) throw status;
            }
            throw new HouseholdStorageException(exception);
        }
    }
}
