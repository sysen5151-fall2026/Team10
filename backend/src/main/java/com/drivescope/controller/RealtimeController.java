package com.drivescope.controller;

import com.drivescope.repository.MediaAssetRepository;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.AssetAccessService;
import com.drivescope.service.AnalysisService;
import com.drivescope.service.StorageService;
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
    private final StorageService storage;
    private final WorkerClient worker;

    public record FrameRequest(UUID assetId) {}

    @PostMapping("/frame")
    public JsonNode frame(@RequestBody FrameRequest request) throws Exception {
        var asset = assets.findById(request.assetId()).orElseThrow();
        access.requireRead(CurrentUser.require(), asset);
        var input = storage.resolve(asset.getRelativePath());
        JsonNode result = worker.request("/infer", Map.of(
                "modelKey", "yolov8n",
                "path", input.toString(),
                "requestId", UUID.randomUUID().toString(),
                "jobId", UUID.randomUUID().toString()));
        AnalysisService.validateModelResult(result);
        return result;
    }
}
