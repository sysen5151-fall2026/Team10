package com.drivescope;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.drivescope.service.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class UserDeactivationTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired AuthSessionRepository sessions;
    @Autowired MediaAssetRepository assets;
    @Autowired AnalysisJobRepository jobs;
    @Autowired AuditEventRepository events;
    @Autowired StorageService storage;

    private MockHttpServletRequestBuilder credentials(String username, String password) throws Exception {
        return post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(Map.of("username", username, "password", password)));
    }

    private JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
        return mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    private MockHttpServletRequestBuilder deactivate(UUID id, String token) {
        return put("/api/admin/users/{id}/deactivate", id).header("Authorization", "Bearer " + token);
    }

    @Test
    void administratorRevokesAllSessionsAndReconcilesRetiredUserEvidence() throws Exception {
        String admin = ok(credentials("admin", "12345")).get("token").asText();
        String adminHeader = "Bearer " + admin;
        String username = "retiring-" + UUID.randomUUID();
        String password = "fixture-password";
        JsonNode account = ok(post("/api/admin/users").header("Authorization", adminHeader)
            .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsBytes(Map.of(
                "username", username, "displayName", username, "password", password, "role", "DRIVER"))));
        UUID id = UUID.fromString(account.get("id").asText());
        String first = ok(credentials(username, password)).get("token").asText();
        String second = ok(credentials(username, password)).get("token").asText();
        assertNotEquals(first, second);

        // One governed original and an already completed job form the retirement inventory.
        AppUser owner = users.findById(id).orElseThrow();
        var file = MediaTestFixture.png();
        byte[] original = file.getBytes();
        MediaAsset asset = storage.store(file,
            owner, AssetScope.USER_UPLOAD, null, new CaptureMetadata(Instant.now(), "retirement-fixture"));
        AnalysisJob job = new AnalysisJob();
        job.setRequestedBy(owner);
        job.setAsset(asset);
        job.setStatus(JobStatus.COMPLETED);
        job.setResultJson("{\"complete\":true}");
        jobs.save(job);
        String contentPath = "/api/assets/" + asset.getId() + "/content";
        mvc.perform(get(contentPath).header("Authorization", "Bearer " + first))
            .andExpect(status().isOk()).andExpect(content().bytes(original));

        String enterprise = ok(credentials("enterprise", "12345")).get("token").asText();
        mvc.perform(deactivate(id, enterprise)).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + second)).andExpect(status().isOk());
        assertFalse(ok(deactivate(id, admin)).get("enabled").asBoolean());
        assertFalse(ok(deactivate(id, admin)).get("enabled").asBoolean());
        assertFalse(users.findById(id).orElseThrow().isEnabled());
        for (String token : List.of(first, second)) {
            assertFalse(sessions.existsById(token));
            mvc.perform(get(contentPath).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
        mvc.perform(credentials(username, password)).andExpect(status().isUnauthorized());
        List<AuditEvent> deactivations = events.findAll().stream().filter(e ->
            "USER_DEACTIVATE".equals(e.getAction()) && "SUCCESS".equals(e.getOutcome())
                && id.toString().equals(e.getResourceId())).toList();
        assertEquals(1, deactivations.size());
        assertEquals("sessionsRevoked=2", deactivations.get(0).getDetail());
        assertEquals("admin", deactivations.get(0).getActorName());

        assertTrue(ok(get("/api/assets").header("Authorization", adminHeader))
            .findValuesAsText("id").contains(asset.getId().toString()));
        String path = "/api/assets/" + asset.getId() + "/disposition/";
        String reason = "{\"reason\":\"Close retired pilot account evidence\"}";
        var exported = mvc.perform(post(path + "EXPORT").header("Authorization", adminHeader)
            .contentType(MediaType.APPLICATION_JSON).content(reason)).andExpect(status().isOk()).andReturn().getResponse();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(exported.getContentAsByteArray()))) {
            assertEquals("original", zip.getNextEntry().getName());
            assertArrayEquals(original, zip.readAllBytes());
            assertEquals("jobs/" + job.getId() + ".json", zip.getNextEntry().getName());
            assertEquals(job.getResultJson(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            assertNull(zip.getNextEntry());
        }
        assertEquals("DELETED", ok(post(path + "DELETE").header("Authorization", adminHeader)
            .contentType(MediaType.APPLICATION_JSON).content(reason)).get("disposition").asText());
        assertEquals("DELETED", assets.findById(asset.getId()).orElseThrow().getDisposition());
        assertFalse(Files.exists(storage.resolve(asset.getRelativePath())));
        assertNull(jobs.findById(job.getId()).orElseThrow().getResultJson());
        assertFalse(ok(get("/api/assets").header("Authorization", adminHeader))
            .findValuesAsText("id").contains(asset.getId().toString()));
    }

    @Test
    void selfDeactivationIsDeniedAndUnknownAccountReturnsNotFound() throws Exception {
        JsonNode login = ok(credentials("admin", "12345"));
        String token = login.get("token").asText();
        UUID self = UUID.fromString(login.get("user").get("id").asText());
        mvc.perform(deactivate(self, token)).andExpect(status().isForbidden());
        mvc.perform(deactivate(UUID.randomUUID(), token)).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
    }
}
