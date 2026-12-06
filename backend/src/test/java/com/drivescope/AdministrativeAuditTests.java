package com.drivescope;

import com.drivescope.domain.AppUser;
import com.drivescope.domain.AuditEvent;
import com.drivescope.domain.UserRole;
import com.drivescope.repository.AuditEventRepository;
import com.drivescope.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SRD-1.5.5 / 3.5.5: ten successful and denied administrative changes, each audited with an explicit outcome. */
@SpringBootTest @AutoConfigureMockMvc
class AdministrativeAuditTests {
    @Autowired MockMvc mvc; @Autowired ObjectMapper mapper; @Autowired UserRepository users;
    @Autowired AuditEventRepository events; @Autowired PasswordEncoder encoder;

    private AppUser fresh(String prefix, UserRole role, boolean inEnterprise) {
        AppUser ent = users.findByUsername("enterprise").orElseThrow();
        AppUser u = new AppUser();
        u.setUsername(prefix + "-" + UUID.randomUUID()); u.setPasswordHash(encoder.encode("12345"));
        u.setDisplayName(prefix); u.setRole(role);
        if (inEnterprise) { u.setOrganization(ent.getOrganization()); u.setEnterprise(ent.getEnterprise()); }
        return users.save(u);
    }
    private String login(String username) throws Exception {
        String json = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("username", username, "password", "12345"))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(json).get("token").asText();
    }
    private JsonNode call(MockHttpServletRequestBuilder b, String token, Object body, int expected) throws Exception {
        String r = mvc.perform(b.header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();
        return r.isEmpty() ? null : mapper.readTree(r);
    }
    private AuditEvent find(String what, Predicate<AuditEvent> p) {
        List<AuditEvent> found = events.findAll().stream().filter(p).toList();
        assertFalse(found.isEmpty(), "No audit event for " + what);
        return found.get(0);
    }
    private void complete(AuditEvent e, String outcome) {
        assertNotNull(e.getActorName()); assertNotNull(e.getAction()); assertNotNull(e.getResourceId());
        assertNotNull(e.getCreatedAt()); assertEquals(outcome, e.getOutcome());
    }
    private void success(String action, String resourceId) {
        complete(find(action, e -> action.equals(e.getAction()) && resourceId.equals(e.getResourceId())), "SUCCESS");
    }
    private void rejected(String actor, String method, String path, String resourceId) {
        complete(find(actor + " " + method, e -> actor.equals(e.getActorName()) && "REJECTED".equals(e.getOutcome())
                && ((method.equals(e.getAction()) && (resourceId == null || resourceId.equals(e.getResourceId())))
                    || path.equals(e.getResourceId()))), "REJECTED");
    }

    @Test void tenAdministrativeChangesAreAuditedWithExplicitOutcomes() throws Exception {
        String admin = login("admin"), enterprise = login("enterprise");
        AppUser driverUser = fresh("audit-driver", UserRole.DRIVER, false);
        AppUser reviewerUser = fresh("audit-reviewer", UserRole.REVIEWER, true);
        String driver = login(driverUser.getUsername()), reviewer = login(reviewerUser.getUsername());
        String tag = UUID.randomUUID().toString().substring(0, 8);

        // Five successful changes
        String createdId = call(post("/api/admin/users"), admin, Map.of("username", "audit-new-" + tag, "password", "12345678",
                "displayName", "Audit New", "role", "DRIVER"), 200).get("id").asText();
        String memberId = call(post("/api/organization/members"), enterprise, Map.of("username", "audit-member-" + tag,
                "password", "12345678", "displayName", "Audit Member", "role", "REVIEWER"), 200).get("id").asText();
        call(put("/api/organization/members/" + memberId + "/password"), enterprise, Map.of("password", "87654321"), 200);
        String modelId = call(post("/api/vehicles/models"), enterprise, Map.of("modelCode", "AUD-" + tag, "brand", "Audit",
                "modelName", "Audit " + tag, "modelYear", 2024, "seats", 5, "analysisModelKey", "yolo-llm"), 200).get("id").asText();
        call(post("/api/admin/users/" + createdId + "/disable"), admin, Map.of("reason", "Audit test " + tag), 200);

        // Five denied changes
        call(post("/api/admin/users"), driver, Map.of("username", "audit-x-" + tag, "password", "12345678",
                "displayName", "X", "role", "DRIVER"), 403);
        call(post("/api/organization/members"), driver, Map.of("username", "audit-y-" + tag, "password", "12345678",
                "displayName", "Y", "role", "REVIEWER"), 403);
        call(put("/api/organization/members/" + memberId + "/password"), reviewer, Map.of("password", "11112222"), 403);
        call(post("/api/vehicles/models"), reviewer, Map.of("modelCode", "AUX-" + tag, "brand", "Audit",
                "modelName", "Denied " + tag, "modelYear", 2024, "seats", 5, "analysisModelKey", "yolo-llm"), 403);
        call(post("/api/admin/users/" + memberId + "/disable"), driver, Map.of("reason", "not allowed"), 403);

        success("USER_CREATE", createdId);
        success("MEMBER_CREATE", memberId);
        success("MEMBER_PASSWORD_RESET", memberId);
        success("VEHICLE_MODEL_CREATE", modelId);
        success("USER_DISABLE", createdId);
        String d = driverUser.getUsername(), r = reviewerUser.getUsername();
        rejected(d, "create", "/api/admin/users", null);
        rejected(d, "member", "/api/organization/members", null);
        rejected(r, "resetPassword", "/api/organization/members/" + memberId + "/password", memberId);
        rejected(r, "createModel", "/api/vehicles/models", null);
        rejected(d, "disable", "/api/admin/users/" + memberId + "/disable", memberId);
        assertTrue(users.findById(UUID.fromString(memberId)).orElseThrow().isEnabled(), "denied disable must not change the account");
    }
}
