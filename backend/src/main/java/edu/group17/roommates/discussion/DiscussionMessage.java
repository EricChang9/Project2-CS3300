package edu.group17.roommates.discussion;

import java.time.Instant;

public record DiscussionMessage(String id, String text, String senderId, String senderName, Instant createdAt) {}
