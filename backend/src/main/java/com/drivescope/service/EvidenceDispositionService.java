package com.drivescope.service;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;

@Service
@RequiredArgsConstructor
public class EvidenceDispositionService {
    private final MediaAssetRepository assets;
    private final AnalysisJobRepository jobs;
    private final ReviewCaseRepository reviews;
    private final StorageService storage;
    private final BusinessAccess access;
    private final AuditService audit;

    @Transactional(rollbackFor=Exception.class)
    public String decide(UUID id, String action, String reason) throws IOException {
        AppUser admin = access.role(UserRole.ADMIN);
        if (reason == null || reason.isBlank() || reason.length() > 500)
            throw new IllegalArgumentException("A decision reason of 1 to 500 characters is required");
        MediaAsset asset = assets.lockById(id).orElseThrow();
        List<AnalysisJob> linked = jobs.findByAssetId(id);
        if (asset.getScope() == AssetScope.BUILTIN || asset.isWithdrawn())
            throw new IllegalArgumentException("No eligible governed evidence");
        if (linked.stream().anyMatch(j -> j.getStatus()==JobStatus.QUEUED || j.getStatus()==JobStatus.PROCESSING))
            throw new IllegalArgumentException("Analysis is still active");
        switch (action) {
            case "ARCHIVE" -> {
                if (!Files.isRegularFile(storage.resolve(asset.getRelativePath())))
                    throw new IllegalArgumentException("Original evidence is missing and cannot be archived");
                asset.setDisposition("ARCHIVED");
            }
            case "DELETE" -> {
                if (reviews.existsByJobAssetIdAndStatusNot(id,"CLOSED"))
                    throw new IllegalArgumentException("Evidence has an open review");
                asset.setDisposition("DELETE_PENDING");
            }
            case "EXPORT" -> writeExport(asset, linked);
            default -> throw new IllegalArgumentException("Unknown disposition action");
        }
        audit.record(admin, asset.getOrganization(), "EVIDENCE_"+action, id, reason);
        return asset.getDisposition();
    }

    public Path exportPath(UUID id) { return storage.resolve("exports/"+id+".zip"); }

    private void writeExport(MediaAsset asset, List<AnalysisJob> linked) throws IOException {
        Path target = exportPath(asset.getId());
        Files.createDirectories(target.getParent());
        Path staged = Files.createTempFile(target.getParent(), "evidence-", ".part");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(staged))) {
                zip.putNextEntry(new ZipEntry("original"));
                Files.copy(storage.resolve(asset.getRelativePath()), zip);
                zip.closeEntry();
                for (AnalysisJob job : linked) {
                    if (job.getResultJson()==null) continue;
                    zip.putNextEntry(new ZipEntry("jobs/"+job.getId()+".json"));
                    zip.write(job.getResultJson().getBytes(StandardCharsets.UTF_8));
                    zip.closeEntry();
                }
            }
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(staged); }
    }

    // The authorized decision commits before any destructive I/O. Repeating this step after interruption is safe.
    @Transactional(rollbackFor=Exception.class)
    public void finishDelete(UUID id) throws IOException {
        MediaAsset asset = assets.lockById(id).orElseThrow();
        if (!"DELETE_PENDING".equals(asset.getDisposition())) return;
        for (AnalysisJob job : jobs.findByAssetId(id)) {
            if (job.getOutputRelativePath()!=null) Files.deleteIfExists(storage.resolve(job.getOutputRelativePath()));
            job.setResultJson(null);
            job.setOutputRelativePath(null);
        }
        storage.delete(asset);
        Files.deleteIfExists(exportPath(id));
        asset.setDisposition("DELETED");
    }
}
