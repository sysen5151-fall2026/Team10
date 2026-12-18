package com.drivescope.controller;
import com.drivescope.domain.*;
import com.drivescope.dto.AssetDtos.*;
import com.drivescope.repository.*;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/api/jobs") @RequiredArgsConstructor
public class AnalysisController {
    private final AnalysisJobRepository jobs; private final MediaAssetRepository assets; private final OrganizationRepository organizations; private final AssetAccessService access; private final AnalysisService analysis;
    private final ModelReleaseRepository releases;
    private final org.springframework.transaction.support.TransactionTemplate transaction;
    private final WorkerClient worker;
    private final StorageService storage;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    @PostMapping public JobView create(@RequestBody CreateJobRequest r) { return submit(r,null,false); }
    JobView submit(CreateJobRequest r,AnalysisJob previous,boolean experiment) { AppUser user=CurrentUser.require(); MediaAsset asset=assets.findById(r.assetId()).orElseThrow();access.requireRead(user,asset);AnalysisJob job=new AnalysisJob();job.setRequestedBy(user);job.setAsset(asset);String key=Objects.requireNonNullElse(r.modelKey(),"organization-default");if(key.equals("organization-default"))key=defaultModel(asset);job.setModelKey(key);job.setRequestId(org.slf4j.MDC.get("requestId"));if(!java.util.Set.of("yolov8n","ms2-yolov8n","clrnet-yolov8n","yolo-llm","yolo-llm-gemma3","yolo-llm-qwen25vl","dataset-ground-truth").contains(job.getModelKey()))throw new IllegalArgumentException("Unsupported model");if(job.getModelKey().equals("dataset-ground-truth")&&asset.getType()!=AssetType.NUSCENES_SCENE)throw new IllegalArgumentException("Label statistics only apply to simulated scenes");if(!key.equals("dataset-ground-truth")){var release=releases.findFirstByPipelineAndStatusOrderByPublishedAtDesc(key,"PUBLISHED").orElseThrow(()->new IllegalArgumentException("No approved published release for this pipeline"));job.setReleaseId(release.id);job.setReleaseConfiguration(release.configuration);job.setApprovedModelVersion(release.modelVersion);}
        if(experiment){
            try {
                String config=worker.request("/runtime/"+key,null).toString();
                if(!mapper.readTree(config).equals(mapper.readTree(job.getReleaseConfiguration())))throw new IllegalArgumentException("Published detector differs from runtime");
                var digest=java.security.MessageDigest.getInstance("SHA-256");
                try(var stream=new java.security.DigestInputStream(java.nio.file.Files.newInputStream(storage.resolve(asset.getRelativePath())),digest)){
                    stream.transferTo(java.io.OutputStream.nullOutputStream());
                }
                String input=HexFormat.of().formatHex(digest.digest());
                if(previous!=null && (!input.equals(previous.getExperimentInput()) || !mapper.readTree(config).equals(mapper.readTree(previous.getExperimentConfig())) || !Objects.equals(previous.getReleaseId(),job.getReleaseId())))
                    throw new IllegalArgumentException("Experiment input, release or runtime configuration changed");
                job.setReplayOf(previous==null?null:previous.getId());job.setExperimentConfig(config);job.setExperimentInput(input);
            }catch(IllegalArgumentException e){throw e;}catch(Exception e){throw new IllegalArgumentException("Experiment configuration or input unavailable",e);}
        }
        transaction.executeWithoutResult(status -> {
            var current=assets.lockById(asset.getId()).orElseThrow();
            access.requireRead(user,current);
            if(experiment) {
                if(previous!=null && !Objects.equals(previous.getExperimentPermission(),current.getResearchPermission()))
                    throw new IllegalArgumentException("Experiment permission revision changed");
                job.setExperimentPermission(current.getResearchPermission());
            }
            if(!"RETAINED".equals(current.getDisposition()))throw new IllegalArgumentException("Evidence is closed to new analysis");
            jobs.save(job);
        });
        JobView submitted=JobView.from(job,user);try{analysis.analyze(job);}catch(org.springframework.core.task.TaskRejectedException e){job.setStatus(JobStatus.FAILED);job.setCompletedAt(java.time.Instant.now());job.setErrorMessage("Job queue is full. Try again later.");jobs.save(job);return JobView.from(job,user);}return submitted; }
    private String defaultModel(MediaAsset asset){if(asset.getVehicle()!=null&&asset.getVehicle().getVehicleModel()!=null){String override=asset.getVehicle().getVehicleModel().getAnalysisModelKey();if(override!=null&&!override.isBlank()&&!override.equals("organization-default"))return override;}return organizations.findAll().stream().filter(o->Objects.equals(o.getName(),asset.getOrganization())).findFirst().map(Organization::getAnalysisModelKey).orElse("yolo-llm");}
    @GetMapping public List<JobView> list() {
        AppUser user = CurrentUser.require();
        return jobs.findAll().stream().filter(j->access.canReadJob(user,j)).sorted(java.util.Comparator.comparing(AnalysisJob::getCreatedAt).reversed()).map(j -> JobView.from(j, user)).toList();
    }
    @GetMapping("/{id}") public JobView one(@PathVariable UUID id) {
        AnalysisJob job = jobs.findById(id).orElseThrow();
        AppUser user = CurrentUser.require();
        access.requireJob(user,job);
        return JobView.from(job, user);
    }
}
