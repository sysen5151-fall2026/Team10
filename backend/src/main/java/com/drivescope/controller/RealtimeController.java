package com.drivescope.controller;

import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.AssetAccessService;
import com.drivescope.service.AnalysisService;
import com.drivescope.service.MediaAdmission;
import com.drivescope.service.WorkerClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/realtime")
@RequiredArgsConstructor
public class RealtimeController {
    private final MediaAssetRepository assets;
    private final AssetAccessService access;
    private final MediaAdmission admission;
    private final WorkerClient worker;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    private final com.drivescope.repository.ModelReleaseRepository releases;

    public record FrameRequest(UUID assetId) {}

    @PostMapping("/frame")
    public JsonNode frame(@RequestBody FrameRequest request) throws Exception {
        var asset = assets.findById(request.assetId()).orElseThrow();
        access.requireRead(CurrentUser.require(), asset);
        var input = admission.verify(asset);
        var release=releases.findFirstByPipelineAndStatusOrderByPublishedAtDesc("yolov8n","PUBLISHED").orElseThrow(()->new IllegalArgumentException("No published detector"));
        JsonNode result = worker.request("/infer", Map.of(
                "modelKey", "yolov8n", "expectedModelVersion",release.modelVersion,"releaseConfiguration",mapper.readTree(release.configuration),
                "path", input.path().toString(),
                "validatedInputSha256", input.sha256(),
                "requestId", UUID.randomUUID().toString(),
                "jobId", UUID.randomUUID().toString()));
        AnalysisService.validateModelResult(result);
        if(!release.modelVersion.equals(result.path("modelVersion").asText())) throw new IllegalArgumentException("Unexpected detector version");
        return result;
    }
}
