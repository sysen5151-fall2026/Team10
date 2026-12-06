package com.drivescope;

import com.drivescope.domain.AssetScope;
import com.drivescope.domain.AssetType;
import com.drivescope.domain.MediaAsset;
import com.drivescope.domain.ModelRelease;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.repository.ModelReleaseRepository;
import com.drivescope.service.AnalysisService;
import com.drivescope.service.WorkerClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:capture-metadata")
@AutoConfigureMockMvc
class CaptureMetadataTests {
    @TempDir static Path storage;
    @DynamicPropertySource
    static void storageDirectory(DynamicPropertyRegistry registry) {
        registry.add("drivescope.storage-root", () -> storage.toString());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired MediaAssetRepository assets;
    @Autowired AnalysisJobRepository jobs;
    @Autowired ModelReleaseRepository releases;
    @MockBean AnalysisService analysis;
    @MockBean WorkerClient worker;
    private String token;

    @BeforeEach void login() throws Exception {
        var response = mvc.perform(post("/api/auth/login").contentType("application/json")
                .content("{\"username\":\"researcher\",\"password\":\"12345\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        token = "Bearer " + mapper.readTree(response.getContentAsString()).get("token").asText();
    }

    private MockMultipartHttpServletRequestBuilder upload(String time, String source) {
        var request = multipart("/api/assets/upload").file(MediaTestFixture.png());
        request.header("Authorization", token);
        if (time != null) request.param("capturedAt", time);
        if (source != null) request.param("sourceId", source);
        return request;
    }

    static Stream<Arguments> invalidMetadata() {
        String valid = "2026-01-03T09:08:07Z";
        return Stream.of(
                Arguments.of(null, "CAM_FRONT", "capturedAt", "MISSING_CAPTURE_TIME"),
                Arguments.of("", "CAM_FRONT", "capturedAt", "MISSING_CAPTURE_TIME"),
                Arguments.of("2026-02-30T09:08:07Z", "CAM_FRONT", "capturedAt", "INVALID_CAPTURE_TIME"),
                Arguments.of("2026-01-03T09:08:07", "CAM_FRONT", "capturedAt", "INVALID_CAPTURE_TIME"),
                Arguments.of(valid, null, "sourceId", "MISSING_SOURCE_ID"),
                Arguments.of(valid, "   ", "sourceId", "MISSING_SOURCE_ID"),
                Arguments.of(valid, "s".repeat(256), "sourceId", "INVALID_SOURCE_ID"));
    }

    @ParameterizedTest
    @MethodSource("invalidMetadata")
    void invalidUploadRejectedBeforeStorage(String time, String source, String field, String code) throws Exception {
        long assetsBefore = assets.count();
        long filesBefore = countFiles();
        mvc.perform(upload(time, source)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.state").value("REJECTED")).andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.error", containsString(field)));
        assertEquals(assetsBefore, assets.count());
        assertEquals(filesBefore, countFiles());
        verifyNoInteractions(analysis, worker);
    }

    @Test void missingFileHasAReasonCode() throws Exception {
        long before = assets.count();
        mvc.perform(multipart("/api/assets/upload").header("Authorization", token)
                        .param("capturedAt", "2026-01-03T09:08:07Z").param("sourceId", "front"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.state").value("REJECTED"))
                .andExpect(jsonPath("$.code").value("MISSING_MEDIA"));
        assertEquals(before, assets.count());
        verifyNoInteractions(analysis, worker);
    }

    private long countFiles() throws Exception {
        try (var paths = Files.walk(storage)) {
            return paths.filter(Files::isRegularFile).count();
        }
    }

    @Test void validUploadRetainsAcquisitionMetadataAndAllowsSubmission() throws Exception {
        String utc = "2026-01-03T14:08:07Z";
        var response = mvc.perform(upload("2026-01-03T09:08:07-05:00", " CAM_FRONT "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.capturedAt").value(utc))
                .andExpect(jsonPath("$.sourceId").value("CAM_FRONT")).andReturn().getResponse();
        UUID id = UUID.fromString(mapper.readTree(response.getContentAsString()).get("id").asText());
        MediaAsset stored = assets.findById(id).orElseThrow();
        assertEquals(Instant.parse(utc), stored.getCapturedAt());
        assertEquals("CAM_FRONT", stored.getSourceId());

        var release = new ModelRelease();
        release.pipeline = "yolov8n";
        release.configuration = "{}";
        release.configurationHash = "capture-test";
        release.modelVersion = "capture-test";
        release.status = "PUBLISHED";
        release.publishedAt = Instant.now();
        releases.save(release);
        mvc.perform(post("/api/jobs").header("Authorization", token).contentType("application/json")
                        .content("{\"assetId\":\"" + id + "\",\"modelKey\":\"yolov8n\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("QUEUED"));
        verify(analysis).analyze(argThat(job -> id.equals(job.getAsset().getId())));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/jobs", "/api/experiments", "/api/realtime/frame"})
    void legacyUploadCannotReachAnalysisWithoutCaptureMetadata(String route) throws Exception {
        var asset = new MediaAsset();
        asset.setOriginalName("legacy.png");
        asset.setContentType("image/png");
        asset.setRelativePath("uploads/legacy-" + asset.getId() + ".png");
        asset.setType(AssetType.IMAGE);
        asset.setScope(AssetScope.USER_UPLOAD);
        assets.save(asset);
        long before = jobs.count();
        mvc.perform(post(route).header("Authorization", token).contentType("application/json")
                        .content("{\"assetId\":\"" + asset.getId() + "\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", containsString("capturedAt")));
        assertEquals(before, jobs.count());
        verifyNoInteractions(analysis, worker);
    }
}
