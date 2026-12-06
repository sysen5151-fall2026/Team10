package com.drivescope;

import com.drivescope.service.WorkerClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpMethod.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:audit-changes")
@AutoConfigureMockMvc
class AdministrativeAuditTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockBean WorkerClient worker;
    @TempDir static Path storage;
    @DynamicPropertySource
    static void temporaryStorage(DynamicPropertyRegistry registry) {
        registry.add("drivescope.storage-root", () -> storage.toString());
    }

    private record Actor(String name, String id, String bearer) {}
    private record Expected(String requestId, Actor actor, String action, String resource, String outcome) {}
    private final List<Expected> expected = new ArrayList<>();

    private Actor login(String name, String password) throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(Map.of("username", name, "password", password))))
                .andExpect(status().isOk()).andReturn();
        JsonNode response = json(result);
        return new Actor(name, response.at("/user/id").asText(), "Bearer " + response.path("token").asText());
    }

    private JsonNode json(MvcResult result) throws Exception {
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    private JsonNode change(HttpMethod method, String path, Map<String, ?> body, Actor allowed, Actor denied,
                            String successAction, String denialAction, String targetId) throws Exception {
        return change(method, path, body, allowed, denied, successAction, denialAction, targetId, targetId);
    }

    private JsonNode change(HttpMethod method, String path, Map<String, ?> body, Actor allowed, Actor denied,
                            String successAction, String denialAction, String targetId, String successResource) throws Exception {
        byte[] payload = mapper.writeValueAsBytes(body);
        var rejected = mvc.perform(request(method, path).header("Authorization", denied.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isForbidden()).andReturn();
        expected.add(new Expected(rejected.getResponse().getHeader("X-Request-ID"), denied, denialAction,
                targetId == null ? path : targetId, "REJECTED"));

        var accepted = mvc.perform(request(method, path).header("Authorization", allowed.bearer())
                        .contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isOk()).andReturn();
        var response = json(accepted);
        String resource = successResource;
        if (resource == null) {
            JsonNode entity = response.has("vehicle") ? response.get("vehicle") : response;
            resource = entity.path("id").asText();
        }
        assertFalse(resource.isBlank(), successAction);
        expected.add(new Expected(accepted.getResponse().getHeader("X-Request-ID"), allowed, successAction, resource, "SUCCESS"));
        return response;
    }

    @Test void tenAdministrativeChangesEachRetainTheirAllowedAndDeniedAuditOutcome() throws Exception {
        var admin = login("admin", "12345");
        var reviewer = login("reviewer", "12345");
        var driver = login("driver", "12345");
        var foreignEnterprise = login("enterprise", "12345");
        String suffix = UUID.randomUUID().toString();
        String tenantName = "Audit fixture " + suffix;
        String tenantAdmin = "audit-admin-" + suffix;
        String member = "audit-member-" + suffix;
        String password = "audit-fixture-password";
        change(POST, "/api/admin/users",
                Map.of("username", tenantAdmin, "password", password, "displayName", "Audit admin",
                        "role", "ENTERPRISE_ADMIN", "organization", tenantName),
                admin, reviewer, "USER_CREATE", "create", null);
        var enterprise = login(tenantAdmin, password);
        String memberId = change(POST, "/api/organization/members",
                Map.of("username", member, "password", password, "displayName", "Audit member", "role", "RESEARCHER"),
                enterprise, reviewer, "MEMBER_CREATE", "member", null).path("id").asText();
        var researcher = login(member, password);
        change(PUT, "/api/organization/members/" + memberId + "/password", Map.of("password", "changed-fixture-password"),
                enterprise, foreignEnterprise, "MEMBER_PASSWORD_RESET", "resetPassword", memberId);
        change(PUT, "/api/organization/policy",
                Map.of("retentionDays", 41, "autoPublishLowRisk", false, "analysisModelKey", "yolov8n"),
                enterprise, researcher, "POLICY_CHANGE", "policy", null);

        var model = Map.of("modelCode", "AUDIT", "brand", "Fixture", "modelName", "Audit model",
                "analysisModelKey", "organization-default");
        String modelId = change(POST, "/api/vehicles/models", model, enterprise, researcher,
                "VEHICLE_MODEL_CREATE", "createModel", null).path("id").asText();
        change(PUT, "/api/vehicles/models/" + modelId,
                Map.of("modelCode", "AUDIT", "brand", "Fixture", "modelName", "Revised model", "analysisModelKey", "yolov8n"),
                enterprise, foreignEnterprise, "VEHICLE_MODEL_UPDATE", "updateModel", modelId);
        String vehicleCode = "audit-" + suffix;
        var registered = change(POST, "/api/vehicles",
                Map.of("vehicleCode", vehicleCode, "modelName", "Revised model", "vehicleModelId", modelId),
                enterprise, researcher, "VEHICLE_REGISTER", "register", null);
        String vehicleId = registered.at("/vehicle/id").asText();
        var bound = change(POST, "/api/vehicles/bind",
                Map.of("vehicleCode", vehicleCode, "organization", tenantName, "bindingCode", registered.path("bindingCode").asText()),
                driver, researcher, "VEHICLE_BIND", "bind", null);
        assertEquals(driver.id(), bound.path("ownerId").asText());
        change(POST, "/api/vehicles/" + vehicleId + "/transfer", Map.of("reason", "Audit transfer test"),
                enterprise, researcher, "VEHICLE_TRANSFER", "transfer", vehicleId);

        var uploaded = mvc.perform(multipart("/api/assets/upload").file(MediaTestFixture.png())
                        .param("capturedAt", "2026-01-01T00:00:00Z").param("sourceId", "audit-fixture")
                        .header("Authorization", enterprise.bearer()))
                .andExpect(status().isOk()).andReturn();
        String assetId = json(uploaded).path("id").asText();
        var permission = change(POST, "/api/experiments/permissions/" + assetId,
                Map.of("datasetVersion", "fixture-v1", "permittedUse", "classroom", "authorityReference", "fixture consent"),
                admin, researcher, "RESEARCH_PERMISSION_CHANGE", "recordPermission", assetId);
        assertEquals(1, permission.path("revision").asInt());

        assertAuditEvents(admin, 20);
    }

    @Test void modelReleaseDecisionsRetainBothRoleRejectionsAndCommittedOutcomes() throws Exception {
        var admin = login("admin", "12345");
        var reviewer = login("reviewer", "12345");
        var researcher = login("researcher", "12345");
        var driver = login("driver", "12345");
        String version = "yolov8n-sha256:" + "a".repeat(64);
        for (String pipeline : List.of("yolov8n", "ms2-yolov8n")) {
            when(worker.request("/runtime/" + pipeline, null)).thenReturn(
                    mapper.createObjectNode().put("pipeline", pipeline).put("detector", version));
            String id = change(POST, "/api/releases", Map.of("pipeline", pipeline, "modelVersion", version),
                    researcher, driver, "RELEASE_NOMINATE", "nominate", null).path("id").asText();
            String path = "/api/releases/" + id;
            if (pipeline.equals("yolov8n")) {
                change(POST, path + "/evaluation", Map.of("evidencePath", "evaluation.json",
                        "sha256", "b".repeat(64), "conclusion", "fixture accepted"),
                        researcher, driver, "RELEASE_EVALUATION", "attach", id);
                change(POST, path + "/approve", Map.of(), reviewer, driver, "RELEASE_APPROVE", "approve", id);
                assertEquals("PUBLISHED", change(POST, path + "/publish", Map.of(),
                        admin, researcher, "RELEASE_PUBLISH", "publish", id).path("status").asText());
            } else {
                assertEquals("REJECTED", change(POST, path + "/reject", Map.of("reason", "fixture incomplete"),
                        reviewer, driver, "RELEASE_REJECT", "reject", id).path("status").asText());
            }
        }
        assertAuditEvents(admin, 12);
    }

    @Test void datasetImportAndProviderConfigurationHaveAttributableOutcomes() throws Exception {
        var admin = login("admin", "12345");
        var driver = login("driver", "12345");
        Path dataset = Files.createDirectories(storage.resolve("builtin/nuscenes/v1.0-mini/v1.0-mini"));
        for (String table : List.of("sample_data", "sample_annotation", "instance", "category", "sensor",
                                    "calibrated_sensor", "ego_pose")) {
            Files.writeString(dataset.resolve(table + ".json"), "[]");
        }
        Files.writeString(dataset.resolve("scene.json"), mapper.writeValueAsString(List.of(
                Map.of("token", "one-scene", "name", "Audit scene", "first_sample_token", "first"))));
        Files.writeString(dataset.resolve("sample.json"), mapper.writeValueAsString(List.of(
                Map.of("token", "first", "scene_token", "one-scene", "timestamp", 1770000000000000L))));
        var result = change(POST, "/api/admin/datasets/nuscenes/import-mini", Map.of(), admin, driver,
                "DATASET_IMPORT", "importMini", null, "v1.0-mini");
        assertEquals(1, result.path("created").asInt());
        when(worker.request(eq("/llm/config"), any())).thenReturn(mapper.createObjectNode().put("ready", true));
        change(PUT, "/api/llm/config", Map.of("provider", "ollama", "model", "fixture", "enabled", true,
                "apiKey", "sensitive-fixture-input"), admin, driver, "LLM_CONFIGURATION", "configure", null, "platform");
        assertAuditEvents(admin, 4);
    }

    private void assertAuditEvents(Actor admin, int count) throws Exception {
        var audit = json(mvc.perform(get("/api/organization/audit").header("Authorization", admin.bearer()))
                .andExpect(status().isOk()).andReturn());
        assertEquals(count, expected.size());
        for (var event : expected) {
            UUID.fromString(event.requestId());
            var matches = StreamSupport.stream(audit.spliterator(), false)
                    .filter(row -> event.requestId().equals(row.path("requestId").asText())).toList();
            assertEquals(1, matches.size(), event.action());
            var row = matches.get(0);
            assertEquals(event.actor().id(), row.path("actorId").asText());
            assertEquals(event.actor().name(), row.path("actorName").asText());
            assertEquals(event.action(), row.path("action").asText());
            assertEquals(event.resource(), row.path("resourceId").asText());
            assertEquals(event.outcome(), row.path("outcome").asText());
            assertFalse(row.toString().contains("sensitive-fixture-input"));
            assertDoesNotThrow(() -> Instant.parse(row.path("createdAt").asText()));
            if (event.outcome().equals("REJECTED")) assertEquals("HTTP 403", row.path("detail").asText());
            System.out.printf("3.5.5 request=%s actor=%s action=%s resource=%s time=%s outcome=%s%n",
                    event.requestId(), event.actor().id(), event.action(), event.resource(), row.path("createdAt").asText(), event.outcome());
        }
    }
}
