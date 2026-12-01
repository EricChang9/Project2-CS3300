package edu.group17.roommates.account;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.http.HttpHeaders.AUTHORIZATION;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@AutoConfigureMockMvc
@Import(TestIdentityConfiguration.class)
class UserProfileSyncIntegrationTest {
    @Autowired Firestore firestore;
    @Autowired MockMvc mvc;
    @Autowired UserProfileStore profiles;

    private final String uid = "profile-sync-" + UUID.randomUUID();
    private final Map<String, Object> existingProfile = Map.of("uid", uid, "username", "previous", "theme", "dark");
    private DocumentReference profile;

    @BeforeEach
    void seedExistingProfile() throws Exception {
        profile = firestore.collection("userProfiles").document(UserProfileStore.documentId(uid));
        profile.set(existingProfile).get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void removeProfile() throws Exception {
        if (profile != null) {
            profile.delete().get(10, TimeUnit.SECONDS);
        }
    }

    @Test
    void blankDisplayNameUsesTheEmailUsernameAndPreservesOtherFields() throws Exception {
        String identity = token(uid, Map.of("name", "  ", "email", "avery@example.test"), false);

        mvc.perform(get("/api/me").header(AUTHORIZATION, "Bearer " + identity))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uid").value(uid));

        var updated = profile.get().get(10, TimeUnit.SECONDS);
        assertEquals(Map.of("uid", uid, "username", "avery", "theme", "dark"), updated.getData());
    }

    @Test
    void unusableClaimsLeaveAnExistingProfileIntact() throws Exception {
        String identity = token(uid, Map.of("name", "  ", "email", "@example.test"), false);

        mvc.perform(get("/api/me").header(AUTHORIZATION, "Bearer " + identity))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uid").value(uid));

        var unchanged = profile.get().get(10, TimeUnit.SECONDS);
        assertEquals(existingProfile, unchanged.getData());

        profile.delete().get(10, TimeUnit.SECONDS);
        mvc.perform(get("/api/me").header(AUTHORIZATION, "Bearer " + identity))
                .andExpect(status().isOk());
        assertFalse(profile.get().get(10, TimeUnit.SECONDS).exists());
    }

    @Test
    void syncsAValidVerifiedEmailForServerReadsAndClearsItWithoutReplacingAnExistingName() throws Exception {
        String email = "avery@example.test";
        String verifiedIdentity = token(uid, Map.of("name", "Avery", "email", email, "email_verified", true), false);

        mvc.perform(get("/api/me").header(AUTHORIZATION, "Bearer " + verifiedIdentity))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.verifiedEmail").doesNotExist());
        assertEquals(email, storedReminderAddress());

        var missingEmail = new HashMap<String, Object>();
        missingEmail.put("name", null);
        missingEmail.put("email", null);
        String noEmailIdentity = token(uid, missingEmail, false);
        mvc.perform(get("/api/me").header(AUTHORIZATION, "Bearer " + noEmailIdentity))
                .andExpect(status().isOk());

        assertNull(storedReminderAddress());
        assertEquals(Map.of("uid", uid, "username", "Avery", "theme", "dark"),
                profile.get().get(10, TimeUnit.SECONDS).getData());
    }

    @Test
    void clearsAddressForNonBooleanVerificationOrAnInvalidMailbox() throws Exception {
        for (Map<String, Object> claims : List.<Map<String, Object>>of(
                Map.of("email", "avery@example.test", "email_verified", "true"),
                Map.of("email", "avery@example.test", "email_verified", false),
                Map.of("email", "avery@example.test, outsider@example.test", "email_verified", true))) {
            profile.update("verifiedEmail", "old@example.test").get(10, TimeUnit.SECONDS);
            String identity = token(uid, claims, false);

            mvc.perform(get("/api/me?verifiedEmail=forged@example.test").header(AUTHORIZATION, "Bearer " + identity))
                    .andExpect(status().isOk());

            assertNull(storedReminderAddress());
        }
    }

    @Test
    void trustsOnlyAValidAddressOnTheMatchingProfile() throws Exception {
        profile.update("verifiedEmail", "avery@example.test", "uid", "someone-else").get(10, TimeUnit.SECONDS);
        assertNull(storedReminderAddress());

        profile.update("verifiedEmail", "Avery <avery@example.test>", "uid", uid).get(10, TimeUnit.SECONDS);
        assertNull(storedReminderAddress());
    }

    private String storedReminderAddress() throws Exception {
        return firestore.runTransaction(transaction -> profiles.verifiedEmail(transaction, uid))
                .get(10, TimeUnit.SECONDS);
    }
}
