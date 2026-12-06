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
    @PostMapping public JobView create(@RequestBody CreateJobRequest r) { AppUser user=CurrentUser.require(); MediaAsset asset=assets.findById(r.assetId()).orElseThrow();access.requireRead(user,asset);AnalysisJob job=new AnalysisJob();job.setRequestedBy(user);job.setAsset(asset);String key=Objects.requireNonNullElse(r.modelKey(),"organization-default");if(key.equals("organization-default"))key=defaultModel(asset);job.setModelKey(key);job.setRequestId(org.slf4j.MDC.get("requestId"));if(!java.util.Set.of("yolov8n","ms2-yolov8n","clrnet-yolov8n","yolo-llm","yolo-llm-gemma3","yolo-llm-qwen25vl","dataset-ground-truth").contains(job.getModelKey()))throw new IllegalArgumentException("Unsupported model");if(job.getModelKey().equals("dataset-ground-truth")&&asset.getType()!=AssetType.NUSCENES_SCENE)throw new IllegalArgumentException("Label statistics only apply to simulated scenes");jobs.save(job);JobView submitted=JobView.from(job,user);try{analysis.analyze(job);}catch(org.springframework.core.task.TaskRejectedException e){job.setStatus(JobStatus.FAILED);job.setCompletedAt(java.time.Instant.now());job.setErrorMessage("Job queue is full. Try again later.");jobs.save(job);return JobView.from(job,user);}return submitted; }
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
