package com.drivescope;

import com.drivescope.domain.AppUser;
import com.drivescope.domain.UserRole;
import com.drivescope.repository.AuditEventRepository;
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

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SRD-1.6.7 / 3.6.7: disabling an account revokes its credentials, blocks access and is reconciled in the audit record. */
@SpringBootTest @AutoConfigureMockMvc
class UserLifecycleTests {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users;
    @Autowired AuthSessionRepository sessions; @Autowired AuditEventRepository events; @Autowired PasswordEncoder encoder;

    private AppUser newDriver() {
        AppUser u = new AppUser();
        u.setUsername("lifecycle-" + UUID.randomUUID()); u.setPasswordHash(encoder.encode("12345"));
        u.setDisplayName("Lifecycle Driver"); u.setRole(UserRole.DRIVER);
        return users.save(u);
    }
    private String login(String username) throws Exception {
        String json = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("username", username, "password", "12345"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(json).get("token").asText();
    }
    private String reason(String text) throws Exception { return mapper.writeValueAsString(Map.of("reason", text)); }

    @Test void disablingAUserRevokesEverySessionBlocksLoginAndIsAudited() throws Exception {
        AppUser d = newDriver(); UUID id = d.getId();
        String t1 = login(d.getUsername()), t2 = login(d.getUsername());
        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + t1)).andExpect(status().isOk());
        String admin = login("admin");

        mvc.perform(post("/api/admin/users/" + id + "/disable").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content(reason("Course closure"))).andExpect(status().isOk());

        assertFalse(users.findById(id).orElseThrow().isEnabled());
        assertTrue(sessions.findAll().stream().noneMatch(s -> s.getUser().getId().equals(id)), "all sessions revoked");
        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + t1)).andExpect(status().isForbidden());
        mvc.perform(get("/api/assets").header("Authorization", "Bearer " + t2)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("username", d.getUsername(), "password", "12345"))))
            .andExpect(status().isUnauthorized());

        var e = events.findAll().stream().filter(x -> "USER_DISABLE".equals(x.getAction()) && id.toString().equals(x.getResourceId()))
                .findFirst().orElseThrow();
        assertEquals("admin", e.getActorName()); assertEquals("SUCCESS", e.getOutcome());
        assertTrue(e.getDetail().contains("sessions revoked=2"), e.getDetail());
    }

    @Test void onlyAnotherAdministratorCanDisableAnAccount() throws Exception {
        AppUser target = newDriver(), other = newDriver();
        String driver = login(other.getUsername());
        mvc.perform(post("/api/admin/users/" + target.getId() + "/disable").header("Authorization", "Bearer " + driver)
                .contentType(MediaType.APPLICATION_JSON).content(reason("not allowed"))).andExpect(status().isForbidden());
        assertTrue(users.findById(target.getId()).orElseThrow().isEnabled());

        AppUser adminUser = users.findByUsername("admin").orElseThrow();
        String admin = login("admin");
        mvc.perform(post("/api/admin/users/" + adminUser.getId() + "/disable").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content(reason("self"))).andExpect(status().isBadRequest());
        assertTrue(users.findById(adminUser.getId()).orElseThrow().isEnabled());
    }
}
