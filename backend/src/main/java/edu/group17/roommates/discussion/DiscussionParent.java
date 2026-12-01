package edu.group17.roommates.discussion;

public record DiscussionParent(Type type, String id) {
    public enum Type {
        EXPENSE("expenses"),
        PAYMENT_REQUEST("paymentRequests");

        private final String collection;

        Type(String collection) {
            this.collection = collection;
        }

        String collection() {
            return collection;
        }
    }
}
