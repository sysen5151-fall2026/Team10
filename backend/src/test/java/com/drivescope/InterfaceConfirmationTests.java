package com.drivescope;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.drivescope.service.StorageService;
import com.drivescope.service.TemporaryAssetCleaner;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
class InterfaceConfirmationTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired MediaAssetRepository assets;
    @Autowired AnalysisJobRepository jobs;
    @Autowired StorageService storage;
    @Autowired TemporaryAssetCleaner cleaner;
    @Autowired AuditEventRepository events;
    @Autowired AuthSessionRepository sessions;

    private JsonNode perform(String label, MockHttpServletRequestBuilder request, int expected) throws Exception {
        long start = System.nanoTime();
        var response = mvc.perform(request).andReturn().getResponse();
        byte[] bytes = response.getContentAsByteArray();
        System.out.printf(Locale.ROOT, "IF_MEASURE %s expectedHttp=%d actualHttp=%d responseBytes=%d elapsedMs=%.3f%n",
            label, expected, response.getStatus(), bytes.length, (System.nanoTime() - start) / 1e6);
        assertEquals(expected, response.getStatus(), label);
        return bytes.length == 0 ? null : mapper.readTree(bytes);
    }

    private String login(String user) throws Exception {
        return "Bearer " + perform("login-" + user, post("/api/auth/login")
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(Map.of("username", user, "password", "12345"))), 200).get("token").asText();
    }

    private MediaAsset storeTemporary(String owner) throws Exception {
        // Exercise storage and retention rules on a byte payload. Image decoding is a separate worker test.
        var input = new MockMultipartFile("file", "interface.png", "image/png", new byte[]{1, 2, 3, 4});
        return storage.store(input, users.findByUsername(owner).orElseThrow(), AssetScope.TEMPORARY, null);
    }

    @Test void outcomeUsesStoredEvidenceAndJobState() throws Exception {
        var result=mapper.createObjectNode();
        for(String key:java.util.List.of("roadGeometry","tracking","trajectoryPrediction","visualAttentionRisk"))
            result.putObject(key).put("status","AVAILABLE");
        assertEquals("VALID",com.drivescope.dto.LlmEvidence.outcome(JobStatus.COMPLETED,result.toString()));
        result.withObject("/tracking").put("status","INSUFFICIENT_EVIDENCE");
        assertEquals("INCOMPLETE",com.drivescope.dto.LlmEvidence.outcome(JobStatus.COMPLETED,result.toString()));
        result.withObject("/tracking").put("status","UNSUPPORTED");
        assertEquals("UNSUPPORTED",com.drivescope.dto.LlmEvidence.outcome(JobStatus.COMPLETED,result.toString()));
        result.putObject("llm").put("rawResponse","claim");
        assertEquals("LOW_CONFIDENCE",com.drivescope.dto.LlmEvidence.outcome(JobStatus.COMPLETED,result.toString()));
        assertEquals("PENDING",com.drivescope.dto.LlmEvidence.outcome(JobStatus.PROCESSING,null));
        assertEquals("FAILED",com.drivescope.dto.LlmEvidence.outcome(JobStatus.FAILED,null));
    }
    @Test void securityFilterDenialsReachPersistentAudit() throws Exception {
        for (String actor : java.util.List.of("anonymous","driver")) {
            String path = actor.equals("driver") ? "/h2-console/test" : "/api/reviews/"+UUID.randomUUID();
            var request = get(path);
            if (actor.equals("driver")) request.header("Authorization",login("driver"));
            perform("IF13-filter-"+actor,request,403);
            var found=events.findAll().stream().filter(e -> path.equals(e.getResourceId()) && actor.equals(e.getActorName())).findFirst().orElseThrow();
            assertEquals("GET",found.getAction());
            assertEquals("REJECTED",found.getOutcome());
            assertNotNull(found.getCreatedAt());
        }
    }
    @Test void listAndIdVisibilityAcrossFiveRoles() throws Exception {
        var asset=storeTemporary("driver");
        var job=new AnalysisJob();job.setAsset(asset);job.setRequestedBy(asset.getOwner());jobs.save(job);
        for(String role:java.util.List.of("driver","enterprise","researcher","reviewer","admin")){
            String auth=login(role);
            for(String ownership:java.util.List.of("own-org","foreign-org")){
                asset.setOrganization(ownership.equals("own-org")?users.findByUsername("enterprise").orElseThrow().getOrganization():"Foreign org");
                assets.save(asset);
                boolean allowed=!role.equals("enterprise") || ownership.equals("own-org");
                var list=perform("IF09-list-"+role+"-"+ownership,get("/api/jobs").header("Authorization",auth),200);
                assertEquals(allowed,list.findValuesAsText("id").contains(job.getId().toString()));
                perform("IF09-id-"+role+"-"+ownership,get("/api/jobs/"+job.getId()).header("Authorization",auth),allowed?200:403);
            }
        }
        perform("IF09-anonymous",get("/api/jobs"),403);
        String auth=login("driver");
        var session=sessions.findByToken(auth.substring(7)).orElseThrow();session.setExpiresAt(Instant.now().minusSeconds(1));sessions.save(session);
        perform("IF09-expired",get("/api/jobs").header("Authorization",auth),403);
        auth=login("driver");var user=users.findByUsername("driver").orElseThrow();
        user.setEnabled(false);users.save(user);
        try{perform("IF09-disabled",get("/api/jobs").header("Authorization",auth),403);}
        finally{user.setEnabled(true);users.save(user);}
    }

    @Test
    void expiredAssetBlocksReadsAndActiveJobDefersFileCleanup() throws Exception {
        var asset = storeTemporary("researcher");
        var token = login("researcher");
        assertTrue(asset.getExpiresAt().isAfter(Instant.now()));
        assertEquals(4, Files.size(storage.resolve(asset.getRelativePath())));
        asset.setExpiresAt(Instant.now().minusSeconds(1));
        assets.save(asset);
        perform("IF12-expired-read", get("/api/assets/{id}/content", asset.getId()).header("Authorization", token), 403);
        var job = new AnalysisJob();
        job.setRequestedBy(users.findByUsername("researcher").orElseThrow());
        job.setAsset(asset);
        job.setStatus(JobStatus.PROCESSING);
        jobs.save(job);
        cleaner.clean();
        var original = storage.resolve(asset.getRelativePath());
        assertTrue(Files.exists(original), "cleanup must defer while processing");
        job.setStatus(JobStatus.COMPLETED);
        job.setResultJson("{}");
        Path output = storage.outputPath(job.getId());
        Files.writeString(output, "{}");
        job.setOutputRelativePath("outputs/" + job.getId() + "/result.json");
        jobs.save(job);
        asset.setOrganization("Demo Automotive Group");assets.save(asset);
        var candidates=perform("IF05-expired-candidate",get("/api/reviews/candidates").header("Authorization",login("reviewer")),200);
        assertFalse(candidates.findValuesAsText("id").contains(job.getId().toString()),"Expired input cannot expose results in reviewer candidate list");
        long start = System.nanoTime();
        cleaner.clean();
        assertTrue(Files.exists(original),"expiry alone cannot authorize governed deletion");
        String url="/api/assets/"+asset.getId()+"/disposition/";
        String admin=login("admin");
        var decision=mapper.writeValueAsBytes(Map.of("reason","Course retention decision"));
        perform("IF12-deny",post(url+"DELETE").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(decision),403);
        perform("IF12-archive",post(url+"ARCHIVE").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(decision),200);
        assertEquals("ARCHIVED",assets.findById(asset.getId()).orElseThrow().getDisposition());
        var exported=mvc.perform(post(url+"EXPORT").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(decision)).andReturn().getResponse();
        assertEquals(200,exported.getStatus());
        try(var zip=new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(exported.getContentAsByteArray()))){
            assertEquals("original",zip.getNextEntry().getName());assertArrayEquals(Files.readAllBytes(original),zip.readAllBytes());
            assertEquals("jobs/"+job.getId()+".json",zip.getNextEntry().getName());assertEquals("{}",new String(zip.readAllBytes()));
        }
        perform("IF12-delete",post(url+"DELETE").header("Authorization",admin).contentType(MediaType.APPLICATION_JSON).content(decision),200);
        assertEquals("DELETED",assets.findById(asset.getId()).orElseThrow().getDisposition());
        var actions=events.findAll().stream().filter(e->asset.getId().toString().equals(e.getResourceId())).toList();
        assertTrue(actions.stream().anyMatch(e->"REJECTED".equals(e.getOutcome())));
        assertEquals(3,actions.stream().filter(e->"SUCCESS".equals(e.getOutcome())).count());
        assertFalse(Files.exists(original));
        assertFalse(Files.exists(output));
        var persisted = jobs.findById(job.getId()).orElseThrow();
        assertNull(persisted.getResultJson());
        assertNull(persisted.getOutputRelativePath());
        System.out.printf(Locale.ROOT, "IF_MEASURE IF12-clean job=%s asset=%s originalBytes=4 outputBytes=2 elapsedMs=%.3f deferredWhileProcessing=true clearedAfterAuthorizedDelete=true%n",
            job.getId(), asset.getId(), (System.nanoTime() - start) / 1e6);
    }

    @Test
    void registeredAssetRejectsUnknownResearchPipelineBeforeQueueing() throws Exception {
        var token = login("researcher");
        var asset = storeTemporary("researcher");
        var list = perform("IF06-asset-list", get("/api/assets").header("Authorization", token), 200);
        assertTrue(list.findValuesAsText("id").contains(asset.getId().toString()));
        var before = jobs.count();
        perform("IF14-unregistered-pipeline", post("/api/jobs").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(Map.of("assetId", asset.getId(), "modelKey", "unregistered-experiment"))), 400);
        assertEquals(before, jobs.count());
    }

    @Test
    void reviewerStoresInsufficientOutcomeAndSeparateUnknownCorrection() throws Exception {
        var asset = storeTemporary("driver");
        var job = new AnalysisJob();
        job.setRequestedBy(users.findByUsername("driver").orElseThrow());
        job.setAsset(asset);
        job.setStatus(JobStatus.COMPLETED);
        job.setResultJson("{\"original\":true}");
        jobs.save(job);
        // Fixture supplies the organization normally obtained through vehicle binding.
        asset.setOrganization(users.findByUsername("reviewer").orElseThrow().getOrganization());
        assets.save(asset);
        String driver = login("driver"), reviewer = login("reviewer");
        var created = perform("IF07-report", post("/api/reviews").header("Authorization", driver)
            .contentType(MediaType.APPLICATION_JSON)
            .content(mapper.writeValueAsBytes(Map.of("jobId", job.getId(), "reason", "Fixture has no scene evidence"))), 200);
        String reviewId = created.get("id").asText();
        String url = "/api/reviews/" + reviewId;
        var photo=mvc.perform(get("/api/assets/"+asset.getId()+"/content").header("Authorization",reviewer)).andReturn().getResponse();
        assertEquals(200,photo.getStatus());assertArrayEquals(new byte[]{1,2,3,4},photo.getContentAsByteArray());
        perform("IF05-missing",get("/api/assets/"+UUID.randomUUID()+"/content").header("Authorization",reviewer),400);
        perform("IF12-review-hold",post("/api/assets/"+asset.getId()+"/disposition/DELETE").header("Authorization",login("admin"))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Open review test\"}"),400);
        assertTrue(Files.isRegularFile(storage.resolve(asset.getRelativePath())));
        perform("IF07-invalid-close",post(url+"/decision").header("Authorization",reviewer).contentType(MediaType.APPLICATION_JSON)
            .content("{\"status\":\"CLOSED\",\"resolution\":\"No final outcome\"}"),400);
        var rejected=events.findAll().stream().filter(e->reviewId.equals(e.getResourceId()) && "REJECTED".equals(e.getOutcome())).findFirst().orElseThrow();
        assertEquals("decision",rejected.getAction());assertEquals("reviewer",rejected.getActorName());assertNotNull(rejected.getCreatedAt());
        var decision = perform("IF07-insufficient", post(url + "/decision").header("Authorization", reviewer)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"status\":\"INSUFFICIENT_EVIDENCE\",\"resolution\":\"Fixture has no scene evidence\"}"), 200);
        assertEquals("INSUFFICIENT_EVIDENCE", decision.get("status").asText());
        assertEquals("Fixture has no scene evidence", decision.get("resolution").asText());
        var correction = perform("IF05-unknown-correction", put(url + "/correction").header("Authorization", reviewer)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"summary\":\"No assessment possible\",\"riskLevel\":\"UNKNOWN\"}"), 200);
        assertEquals("UNKNOWN", correction.get("correctedRiskLevel").asText());
        assertEquals("{\"original\":true}", jobs.findById(job.getId()).orElseThrow().getResultJson());
        var cases = perform("IF05-reviewer-read", get("/api/reviews").header("Authorization", reviewer), 200);
        assertTrue(cases.findValuesAsText("id").contains(reviewId));
        String enterprise = login("enterprise");
        var audit = perform("IF13-audit", get("/api/organization/audit").header("Authorization", enterprise), 200);
        assertTrue(java.util.stream.StreamSupport.stream(audit.spliterator(), false).anyMatch(
            event -> event.path("resourceId").asText().equals(reviewId)
                && event.path("action").asText().equals("REVIEW_DECISION")
                && !event.path("actorId").asText().isBlank() && Instant.parse(event.path("createdAt").asText()) != null));
        perform("IF13-audit-driver", get("/api/organization/audit").header("Authorization", driver), 403);
        System.out.printf("IF_MEASURE IF05/07/13 job=%s review=%s actorAssigned=%s originalRetained=true%n",
            job.getId(), reviewId, correction.get("reviewerId"));
    }
}
