package com.drivescope;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.drivescope.security.InstallationGate;
import com.drivescope.service.StorageService;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext.HierarchyMode;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Execution(ExecutionMode.SAME_THREAD)
class InstallationRetirementTests {
    @TempDir Path installation;
    // Each scenario gets a disposable file database. A fresh Spring context opens the same installation on restart.
    @SpringBootTest(classes = DriveScopeApplication.class)
    @AutoConfigureMockMvc
    static class Pilot {
        static Path path;
        @DynamicPropertySource static void isolate(DynamicPropertyRegistry properties) {
            Path root = path;
            properties.add("drivescope.storage-root", () -> root.resolve("storage").toString());
            properties.add("spring.datasource.url", () -> "jdbc:h2:file:" + root.resolve("database") + ";DB_CLOSE_ON_EXIT=FALSE");
            properties.add("spring.jpa.hibernate.ddl-auto", () -> "update");
        }
        @Autowired MockMvc mvc;
        @Autowired ObjectMapper mapper;
        @Autowired StorageService storage;
        @Autowired UserRepository users;
        @Autowired AuthSessionRepository sessions;
        @Autowired AnalysisJobRepository jobs;
        @Autowired ReviewCaseRepository reviews;
        @Autowired AuditEventRepository events;
        @Autowired InstallationRetirementRepository retirements;

        JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
            return mapper.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        }
        void registerProviders(String... identifiers) throws Exception {
            mapper.writeValue(storage.resolve(".provider-credentials.json").toFile(), List.of(identifiers));
        }
        String token(String name) throws Exception {
            return "Bearer " + ok(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("username", name, "password", "12345")))).get("token").asText();
        }
        MockHttpServletRequestBuilder complete(String auth, UUID... tasks) throws Exception {
            return completeWithProviders(auth, Map.of(), tasks);
        }
        MockHttpServletRequestBuilder completeWithProviders(String auth, Map<String,?> providers, UUID... tasks) throws Exception {
            return post(InstallationGate.COMPLETE).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsBytes(Map.of("reason", "Approved end of classroom pilot",
                    "custodian", "Course evidence custodian", "transferTaskIds", List.of(tasks), "providerDecisions", providers)));
        }
        MediaAsset original() throws Exception {
            var driver = users.findByUsername("driver").orElseThrow();
            return storage.store(MediaTestFixture.png(), driver, AssetScope.USER_UPLOAD, null,
                new CaptureMetadata(Instant.now(), "retirement-rehearsal"));
        }
        AnalysisJob job(MediaAsset asset, JobStatus status) {
            var job = new AnalysisJob(); job.setAsset(asset); job.setRequestedBy(asset.getOwner()); job.setStatus(status);
            return jobs.save(job);
        }
        ReviewCase review(AnalysisJob job, String state) {
            var review = new ReviewCase(); review.setJob(job); review.setReporter(job.getRequestedBy()); review.setStatus(state);
            return reviews.save(review);
        }
        void disposition(String admin, MediaAsset asset, String action) throws Exception {
            ok(post("/api/assets/{id}/disposition/{action}", asset.getId(), action).header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Authorized pilot closure decision\"}"));
        }
        void assertClosed(String admin, String driver) throws Exception {
            assertEquals(0, sessions.count());
            assertEquals(0, users.countByEnabledTrue());
            for (String credential : List.of(admin, driver)) {
                mvc.perform(get("/api/assets").header("Authorization", credential)).andExpect(status().isGone());
            }
            mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"12345\"}")).andExpect(status().isGone());
            mvc.perform(complete(admin)).andExpect(status().isGone());
            var entries = events.findAll().stream().filter(e -> "RETIREMENT_COMPLETE".equals(e.getAction())).toList();
            assertEquals(1, entries.size());
            assertEquals("SUCCESS", entries.get(0).getOutcome());
            assertEquals("admin", entries.get(0).getActorName());
            assertNotNull(entries.get(0).getActorId());
            assertNotNull(entries.get(0).getCreatedAt());
        }
    }

    private Pilot boot(TestContextManager context) throws Exception {
        Pilot.path = installation;
        Pilot pilot = new Pilot();
        Files.createDirectories(installation.resolve("storage"));
        context.prepareTestInstance(pilot);
        return pilot;
    }

    @Test void reconcilesEvidenceAndTasksRevokesEveryCredentialAndStaysClosedAfterRestart() throws Exception {
        var context = new TestContextManager(Pilot.class);
        try {
            Pilot p = boot(context);
            String admin = p.token("admin"), driver = p.token("driver");
            p.mvc.perform(p.complete(driver)).andExpect(status().isForbidden());
            assertTrue(p.events.findAll().stream().anyMatch(e -> "driver".equals(e.getActorName()) &&
                "REJECTED".equals(e.getOutcome()) && InstallationGate.COMPLETE.equals(e.getResourceId())));

            var missing = p.ok(get("/api/admin/retirement").header("Authorization", admin));
            assertTrue(missing.at("/blockers/0").asText().contains("credential inventory"));
            p.mvc.perform(p.complete(admin)).andExpect(status().isBadRequest());
            p.registerProviders("openai:environment", "ark:saved-config");
            var providerHandover = Map.of("openai:environment", Map.of("action", "TRANSFERRED", "reference", "PILOT-51"),
                "ark:saved-config", Map.of("action", "ISSUER_REVOKED", "reference", "c8070bb5-f7f4-4b07-890b-59cca696da95"));
            var archive = p.original();
            var deleted = p.original();
            var job = p.job(archive, JobStatus.PROCESSING);
            var discardedJob = p.job(deleted, JobStatus.FAILED);
            var openReview = p.review(job, "OPEN");
            var closedReview = p.review(job, "CLOSED");
            var snapshot = p.ok(get("/api/admin/retirement").header("Authorization", admin));
            assertEquals(3, snapshot.get("blockers").size());
            p.mvc.perform(p.complete(admin, openReview.getId())).andExpect(status().isBadRequest());
            assertEquals(0, p.retirements.count());
            job.setStatus(JobStatus.COMPLETED);
            job.setResultJson("{\"result\":\"fixture\"}");
            p.jobs.save(job);
            p.disposition(admin, archive, "ARCHIVE");
            p.disposition(admin, deleted, "DELETE");
            Path original = p.storage.resolve(archive.getRelativePath());
            byte[] originalBytes = Files.readAllBytes(original);
            Files.writeString(original, "changed");
            Path orphanOutput = p.storage.outputPath(discardedJob.getId());
            Files.writeString(orphanOutput, "obsolete");
            var damaged = p.ok(get("/api/admin/retirement").header("Authorization", admin));
            assertEquals(2, damaged.get("blockers").size());
            p.mvc.perform(p.complete(admin, openReview.getId())).andExpect(status().isBadRequest());
            Files.write(original, originalBytes);
            Files.delete(orphanOutput);
            p.mvc.perform(p.complete(admin)).andExpect(status().isBadRequest());
            assertFalse(Files.exists(installation.resolve("storage/.retired")));

            long accountCount = p.users.count();
            p.mvc.perform(p.complete(admin, openReview.getId())).andExpect(status().isBadRequest());
            p.mvc.perform(p.completeWithProviders(admin, Map.of("openai:environment", Map.of("action", "TRANSFERRED", "reference", "PILOT-51")),
                openReview.getId())).andExpect(status().isBadRequest());
            var blankReference = Map.of("ark:saved-config", providerHandover.get("ark:saved-config"),
                "openai:environment", Map.of("action", "TRANSFERRED", "reference", " "));
            p.mvc.perform(p.completeWithProviders(admin, blankReference, openReview.getId())).andExpect(status().isBadRequest());
            JsonNode receipt = p.ok(p.completeWithProviders(admin, providerHandover, openReview.getId()));
            assertEquals(2, receipt.at("/inventory/providerCredentials").size());
            assertEquals("ISSUER_REVOKED", receipt.at("/providerDecisions/ark:saved-config/action").asText());
            assertEquals("PILOT-51", receipt.at("/providerDecisions/openai:environment/reference").asText());
            assertEquals("COMPLETE", receipt.get("state").asText());
            assertEquals(2, receipt.at("/inventory/evidence").size());
            assertEquals(2, receipt.at("/inventory/jobs").size());
            assertEquals(0, receipt.at("/inventory/blockers").size());
            assertTrue(receipt.at("/inventory/evidence").findValuesAsText("originalSha256").stream().anyMatch(h -> h.matches("[0-9a-f]{64}")));
            assertEquals(openReview.getId().toString(), receipt.at("/transferredTaskIds/0").asText());
            assertEquals(closedReview.getId().toString(), receipt.at("/closedTaskIds/0").asText());
            assertEquals(accountCount, receipt.get("newlyDisabledAccounts").asLong());
            assertEquals(2, receipt.get("revokedSessions").asLong());
            assertEquals(0, receipt.get("remainingEnabledAccounts").asInt());
            assertEquals(0, receipt.get("remainingSessions").asInt());
            assertTrue(Files.exists(installation.resolve("storage/.retired")));
            Path copy = installation.resolve("storage/retirement-receipt.json");
            assertEquals(receipt, p.mapper.readTree(copy.toFile()));
            p.assertClosed(admin, driver);
            context.getTestContext().markApplicationContextDirty(HierarchyMode.CURRENT_LEVEL);
            Files.delete(installation.resolve("storage/.retired"));
            Files.delete(copy); // A storage restore omitted the fence and receipt. The database retains the authoritative decision.
            Pilot restarted = boot(context);
            assertTrue(Files.isRegularFile(installation.resolve("storage/.retired")));
            restarted.assertClosed(admin, driver);
            assertEquals(accountCount, restarted.users.count());
            assertEquals(receipt, restarted.mapper.readTree(copy.toFile()));
        } finally { context.getTestContext().markApplicationContextDirty(HierarchyMode.CURRENT_LEVEL); }
    }

    @Test void interruptedCredentialRevocationRecoversOnceAfterRestart() throws Exception {
        var context = new TestContextManager(Pilot.class);
        try {
            Pilot p = boot(context);
            String admin = p.token("admin"), driver = p.token("driver");
            p.registerProviders();
            Path lock = installation.resolve("storage/.worker-access.lock");
            Files.createDirectories(lock); // Simulate unavailable worker fencing storage.
            p.mvc.perform(p.complete(admin)).andExpect(status().isServiceUnavailable());
            assertNull(p.retirements.findById(InstallationGate.ID).orElseThrow().completedAt);
            assertFalse(Files.exists(installation.resolve("storage/retirement-receipt.json")));
            p.mvc.perform(get("/api/assets").header("Authorization", driver)).andExpect(status().isGone());
            context.getTestContext().markApplicationContextDirty(HierarchyMode.CURRENT_LEVEL);
            Files.delete(lock);
            Pilot recovered = boot(context);
            recovered.assertClosed(admin, driver);
            assertTrue(Files.isRegularFile(installation.resolve("storage/retirement-receipt.json")));
            assertNotNull(recovered.retirements.findById(InstallationGate.ID).orElseThrow().completedAt);
        } finally { context.getTestContext().markApplicationContextDirty(HierarchyMode.CURRENT_LEVEL); }
    }
}
