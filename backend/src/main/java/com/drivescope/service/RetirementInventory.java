package com.drivescope.service;

import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class RetirementInventory {
    private final MediaAssetRepository assets;
    private final AnalysisJobRepository jobs;
    private final ReviewCaseRepository reviews;
    private final NoticeRepository notices;
    private final ModelReleaseRepository releases;
    private final UserRepository users;
    private final AuthSessionRepository sessions;
    private final StorageService storage;
    private final NuScenesImportService dataset;
    private final ObjectMapper json;

    public record Evidence(UUID id, String name, String disposition, String reference, String originalSha256) {}
    public record Task(String kind, UUID id, String status, boolean needsTransfer) {}
    public record Job(UUID id, UUID assetId, JobStatus status) {}
    public record Inventory(List<Evidence> evidence, List<Job> jobs, List<Task> tasks,
                            List<UUID> accounts, long sessions, List<String> providerCredentials, List<String> blockers) {}

    public Inventory inspect() throws IOException {
        List<Evidence> evidence = new ArrayList<>();
        List<Job> jobInventory = new ArrayList<>();
        List<Task> tasks = new ArrayList<>();
        List<String> blockers = new ArrayList<>();
        for (var asset : assets.findAll()) {
            String state = asset.getDisposition();
            String digest = null;
            if (asset.getScope() == AssetScope.BUILTIN) {
                // The shared licensed source stays with the custodian. Its stable dataset/scene reference is preserved.
                state = "DATASET_REFERENCE";
                try { dataset.get("scene", asset.getSceneToken()); }
                catch (IOException | RuntimeException e) { blockers.add(asset.getId() + ": dataset reference cannot be resolved"); }
            } else if ("ARCHIVED".equals(state)) {
                Path original = storage.resolve(asset.getRelativePath());
                if (Files.isRegularFile(original)) {
                    digest = StorageService.sha256(original);
                    if (asset.getValidatedSha256() != null && !asset.getValidatedSha256().equals(digest))
                        blockers.add(asset.getId() + ": archived original differs from admission digest");
                }
                else blockers.add(asset.getId() + ": archived original is missing");
            } else if ("DELETED".equals(state)) {
                if (Files.exists(storage.resolve(asset.getRelativePath())) || Files.exists(storage.resolve("exports/" + asset.getId() + ".zip")))
                    blockers.add(asset.getId() + ": deleted evidence still has local bytes");
            } else {
                blockers.add(asset.getId() + ": authorize archive or deletion and finish disposition");
            }
            evidence.add(new Evidence(asset.getId(), asset.getOriginalName(), state, asset.getRelativePath(), digest));
        }
        for (var job : jobs.findAll()) {
            jobInventory.add(new Job(job.getId(), job.getAsset().getId(), job.getStatus()));
            if (job.getStatus() == JobStatus.PROCESSING || job.getStatus() == JobStatus.QUEUED)
                blockers.add(job.getId() + ": analysis is still active");
            if (job.getAsset().isWithdrawn() && (job.getOutputRelativePath() != null || job.getResultJson() != null
                    || Files.exists(storage.resolve("outputs/" + job.getId() + "/result.json"))))
                blockers.add(job.getId() + ": deleted evidence still has results");
            if (job.getOutputRelativePath() != null && !Files.isRegularFile(storage.resolve(job.getOutputRelativePath())))
                blockers.add(job.getId() + ": retained result file is missing");
        }
        reviews.findAll().forEach(r -> tasks.add(new Task("review", r.getId(), r.getStatus(), !"CLOSED".equals(r.getStatus()))));
        notices.findAll().forEach(n -> tasks.add(new Task("notice", n.getId(), n.getStatus(), !"PUBLISHED".equals(n.getStatus()))));
        releases.findAll().forEach(r -> tasks.add(new Task("release", r.id, r.status,
            !Set.of("PUBLISHED", "REJECTED").contains(r.status))));
        List<String> providers = List.of();
        try { providers = providerCredentials(); }
        catch (IOException unavailable) { blockers.add("Worker credential inventory is unavailable. Start the matching worker and refresh."); }
        return new Inventory(evidence, jobInventory, tasks, users.findAll().stream().map(AppUser::getId).toList(),
            sessions.count(), providers, blockers);
    }


    List<String> providerCredentials() throws IOException {
        Path registry = storage.resolve(".provider-credentials.json");
        if (!Files.isRegularFile(registry) || Files.size(registry) > 2048)
            throw new IOException("Worker credential inventory unavailable");
        var entries = json.readTree(registry.toFile());
        if (entries == null || !entries.isArray()) throw new IOException("Invalid worker credential inventory");
        Set<String> identifiers = new TreeSet<>();
        for (var entry : entries) {
            if (!entry.isTextual() || !entry.textValue().matches("(openai|ark|qwen|nvidia|ollama|local):(environment|saved-config)")
                    || !identifiers.add(entry.textValue()))
                throw new IOException("Invalid worker credential inventory");
        }
        return List.copyOf(identifiers);
    }
}
