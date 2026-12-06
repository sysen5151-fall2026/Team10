package com.drivescope.controller;

import com.drivescope.domain.*;
import com.drivescope.dto.AssetDtos.*;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.service.BusinessAccess;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController @RequestMapping("/api/experiments") @RequiredArgsConstructor
public class ExperimentController {
    private final com.drivescope.service.AssetAccessService assetAccess;
    private final BusinessAccess access;
    private final AnalysisController analysis;
    private final AnalysisJobRepository jobs;
    private final ObjectMapper mapper;
    private final com.drivescope.repository.MediaAssetRepository assets;
    private final com.drivescope.service.AuditService audit;
    public record Permission(String datasetVersion, String permittedUse, String authorityReference) {}
    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/permissions/{id}")
    public JsonNode recordPermission(@PathVariable UUID id, @RequestBody Permission permission) {
        var actor = access.role(UserRole.ADMIN);
        var asset = assets.lockById(id).orElseThrow();
        assetAccess.requireRead(actor, asset);
        if (java.util.stream.Stream.of(permission.datasetVersion(),permission.permittedUse(),permission.authorityReference())
                .anyMatch(s -> s==null || s.isBlank() || s.length()>1000))
            throw new IllegalArgumentException("Dataset version, permitted use and authority reference required");
        var record = mapper.valueToTree(permission);
        var object = (com.fasterxml.jackson.databind.node.ObjectNode)record;
        object.put("assetId", id.toString());
        object.put("revision", asset.getPermissionRevision()+1);
        object.put("recordedBy", actor.getId().toString());
        object.put("recordedAt", java.time.Instant.now().toString());
        asset.setPermissionRevision(asset.getPermissionRevision()+1);
        asset.setResearchPermission(object.toString());
        audit.record(actor, asset.getOrganization(), "RESEARCH_PERMISSION_CHANGE", id, "revision=" + asset.getPermissionRevision());
        return object;
    }
    @PostMapping public JobView create(@RequestBody CreateJobRequest input){
        access.role(UserRole.RESEARCHER);return analysis.submit(input,null,true);
    }
    private AnalysisJob experiment(UUID id){
        var actor=access.role(UserRole.RESEARCHER);
        var job=jobs.findById(id).orElseThrow();
        assetAccess.requireRead(actor,job.getAsset());
        if(job.getExperimentConfig()==null || !job.getRequestedBy().getId().equals(actor.getId()))
            throw new IllegalArgumentException("No accessible experiment");
        return job;
    }
    @GetMapping("/{id}") public Map<String,Object> snapshot(@PathVariable UUID id) throws Exception{
        var job=experiment(id);
        var data=new LinkedHashMap<String,Object>();
        var view=JobView.from(job,access.role(UserRole.RESEARCHER));
        data.put("job",view);data.put("assetId",job.getAsset().getId());data.put("inputSha256",job.getExperimentInput());
        data.put("researchPermission", job.getExperimentPermission()==null?null:mapper.readTree(job.getExperimentPermission()));
        data.put("releaseId",job.getReleaseId());data.put("configuration",mapper.readTree(job.getExperimentConfig()));
        data.put("replayOf",job.getReplayOf());
        if(job.getReplayOf()!=null && view.resultJson()!=null){
            var parent=experiment(job.getReplayOf());
            var before=mapper.readTree(JobView.from(parent,access.role(UserRole.RESEARCHER)).resultJson());
            var after=mapper.readTree(view.resultJson());
            Set<String> keys=new TreeSet<>();before.fieldNames().forEachRemaining(keys::add);after.fieldNames().forEachRemaining(keys::add);
            keys.removeIf(k->before.path(k).equals(after.path(k)));data.put("changedResultFields",keys);
            data.put("rawProviderResponseChanged",!mapper.readTree(parent.getResultJson()).path("llm").path("rawResponse").equals(mapper.readTree(job.getResultJson()).path("llm").path("rawResponse")));
        }
        return data;
    }
    @PostMapping("/{id}/replay") public JobView replay(@PathVariable UUID id){
        var original=experiment(id);
        if(original.getStatus()!=JobStatus.COMPLETED || original.getResultJson()==null)throw new IllegalArgumentException("Completed experiment required");
        return analysis.submit(new CreateJobRequest(original.getAsset().getId(),original.getModelKey()),original,true);
    }
}
