package edu.group17.roommates.discussion;

import java.util.List;

public record DiscussionPage(List<DiscussionMessage> items, String nextCursor) {
    public DiscussionPage {
        items = List.copyOf(items);
    }
}
