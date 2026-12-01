package edu.group17.roommates.discussion;

import edu.group17.roommates.account.UserProfileStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/households/{householdId}/{collection:expenses|payment-requests}/{parentId}/messages")
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class DiscussionController {
    private final DiscussionService service;

    public DiscussionController(DiscussionService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public DiscussionMessage append(@PathVariable String householdId, @PathVariable String collection,
                                    @PathVariable String parentId, @RequestBody JsonNode body,
                                    @AuthenticationPrincipal Jwt identity) {
        var text = body.path("text");
        if (!body.isObject() || body.size() != 1 || !text.isString()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body must contain only a text string");
        }
        String senderName = UserProfileStore.username(identity.getClaimAsString("name"), identity.getClaimAsString("email"));
        return service.append(householdId, parent(collection, parentId), identity.getSubject(), senderName, text.stringValue());
    }

    @GetMapping
    public DiscussionPage list(@PathVariable String householdId, @PathVariable String collection,
                               @PathVariable String parentId,
                               @RequestParam(defaultValue = "" + DiscussionService.DEFAULT_LIMIT) int limit,
                               @RequestParam(required = false) String cursor, @AuthenticationPrincipal Jwt identity) {
        return service.list(householdId, parent(collection, parentId), identity.getSubject(), limit, cursor);
    }

    private static DiscussionParent parent(String collection, String id) {
        var type = "expenses".equals(collection) ? DiscussionParent.Type.EXPENSE : DiscussionParent.Type.PAYMENT_REQUEST;
        return new DiscussionParent(type, id);
    }
}
