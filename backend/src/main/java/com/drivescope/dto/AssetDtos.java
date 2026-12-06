package com.drivescope.dto;
import com.drivescope.domain.*;
import java.time.Instant;
import java.util.UUID;

public final class AssetDtos {
    private AssetDtos() {}
    public record AssetView(UUID id, String originalName, String contentType, long sizeBytes, AssetType type,
                            AssetScope scope, String datasetVersion, String sceneToken, String ownerName,
                            String organization, UUID vehicleId, String vehicleCode, Instant createdAt, Instant expiresAt, String disposition,
                            Instant capturedAt, String sourceId) {
        public static AssetView from(MediaAsset asset) {
            String ownerName = asset.getOwner() == null ? "System built-in" : asset.getOwner().getDisplayName();
            return new AssetView(asset.getId(), asset.getOriginalName(), asset.getContentType(), asset.getSizeBytes(),
                    asset.getType(), asset.getScope(), asset.getDatasetVersion(), asset.getSceneToken(), ownerName,
                    asset.getOrganization(), asset.getVehicle() == null ? null : asset.getVehicle().getId(),
                    asset.getVehicle() == null ? null : asset.getVehicle().getVehicleCode(),
                    asset.getCreatedAt(), asset.getExpiresAt(), asset.getDisposition(), asset.getCapturedAt(), asset.getSourceId());
        }
    }
    public record UploadView(@com.fasterxml.jackson.annotation.JsonUnwrapped AssetView asset, String state, String code) {
        public static UploadView accepted(MediaAsset asset) {
            return new UploadView(AssetView.from(asset), "ACCEPTED", "VALID");
        }
    }
    public record CreateJobRequest(UUID assetId, String modelKey) {}
    public record JobView(UUID id, UUID assetId, String assetName, JobStatus status, String modelKey, String modelVersion,
                          String requestedBy, String organization, String resultJson, String outputUrl,
                          String errorMessage, Instant createdAt, Instant completedAt, String analysisOutcome) {
        public static JobView from(AnalysisJob job, AppUser viewer) {
            boolean driver = viewer != null && viewer.getRole() == UserRole.DRIVER;
            String result = LlmEvidence.forViewer(job.getResultJson(), viewer);
            return new JobView(job.getId(), job.getAsset().getId(), job.getAsset().getOriginalName(),
                    job.getStatus(), driver ? null : job.getModelKey(), driver ? null : job.getModelVersion(), job.getRequestedBy().getDisplayName(),
                    job.getAsset().getOrganization(), result,
                    job.getOutputRelativePath() == null ? null : "/api/files/jobs/" + job.getId(),
                    job.getErrorMessage(), job.getCreatedAt(), job.getCompletedAt(), LlmEvidence.outcome(job.getStatus(),job.getResultJson()));
        }
    }
}
