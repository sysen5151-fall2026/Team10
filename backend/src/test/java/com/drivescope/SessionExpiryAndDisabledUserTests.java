package com.drivescope;

import com.drivescope.domain.AppUser;
import com.drivescope.domain.AuthSession;
import com.drivescope.domain.UserRole;
import com.drivescope.repository.AuthSessionRepository;
import com.drivescope.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SRD-1.5.1 / 3.5.1 User Authentication (#254322).
 * Exercises configured session expiry and a disabled user separately, using a fresh
 * test-only Driver account so the seeded demonstration accounts are not changed.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SessionExpiryAndDisabledUserTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired AuthSessionRepository sessions;
    @Autowired PasswordEncoder encoder;

    private AppUser newDriver() {
        AppUser u = new AppUser();
        u.setUsername("auth-test-" + UUID.randomUUID());
        u.setPasswordHash(encoder.encode("12345"));
        u.setDisplayName("Authentication test driver");
        u.setRole(UserRole.DRIVER);
        u.setOrganization("Demo Automotive Group");
        return users.save(u);
    }

    private String login(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", username, "password", "12345"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).path("token").asText();
    }

    @Test
    void expiredSessionIsRejected() throws Exception {
        AppUser user = newDriver();
        String token = login(user.getUsername());
        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        AuthSession session = sessions.findByToken(token).orElseThrow();
        assertTrue(session.getExpiresAt().isAfter(Instant.now()), "A new session must start unexpired");
        session.setExpiresAt(Instant.now().minusSeconds(1));
        sessions.save(session);

        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test
    void disabledUserIsRejectedForExistingSessionAndNewLogin() throws Exception {
        AppUser user = newDriver();
        String token = login(user.getUsername());
        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + token)).andExpect(status().isOk());

        user.setEnabled(false);
        users.save(user);

        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", user.getUsername(), "password", "12345"))))
                .andExpect(status().isUnauthorized());
    }
}
