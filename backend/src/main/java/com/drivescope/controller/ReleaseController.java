package com.drivescope.controller;

import com.drivescope.domain.*;
import com.drivescope.repository.ModelReleaseRepository;
import com.drivescope.service.BusinessAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.*;

@RestController @RequestMapping("/api/releases") @RequiredArgsConstructor
public class ReleaseController {
    private final ModelReleaseRepository releases;
    private final BusinessAccess access;
    private final com.drivescope.service.WorkerClient worker;
    private final com.drivescope.service.AuditService audit;
    public record Candidate(String pipeline,String modelVersion) {}
    @GetMapping public List<ModelRelease> list(){return releases.findAll();}
    @Transactional(rollbackFor=Exception.class) @PostMapping public ModelRelease nominate(@RequestBody Candidate c) throws Exception{
        var actor=access.role(UserRole.RESEARCHER);
        if(c.pipeline()==null || !Set.of("yolov8n","ms2-yolov8n","yolo-llm","yolo-llm-gemma3","yolo-llm-qwen25vl","clrnet-yolov8n").contains(c.pipeline())
                || c.modelVersion()==null || !c.modelVersion().matches("yolov8n-sha256:[0-9a-f]{64}"))
            throw new IllegalArgumentException("Supply a registered pipeline and exact YOLO checkpoint version");
        var row=new ModelRelease(); row.pipeline=c.pipeline(); row.modelVersion=c.modelVersion(); row.nominatedBy=actor.getId();
        var runtime=worker.request("/runtime/"+c.pipeline(),null);
        if(!row.modelVersion.equals(runtime.path("detector").asText())) throw new IllegalArgumentException("Candidate differs from installed detector");
        row.configuration=runtime.toString();
        row.configurationHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(row.configuration.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        releases.save(row);
        audit.record(actor, null, "RELEASE_NOMINATE", row.id, row.pipeline);
        return row;
    }
    public record Evaluation(String evidencePath, String sha256, String conclusion) {}
    public record Rejection(String reason) {}
    @Transactional @PostMapping("/{id}/evaluation")
    public ModelRelease attach(@PathVariable UUID id, @RequestBody Evaluation evaluation) throws Exception {
        var actor = access.role(UserRole.RESEARCHER);
        var row = releases.findById(id).orElseThrow();
        if (!"CANDIDATE".equals(row.status) || evaluation.evidencePath()==null || evaluation.evidencePath().isBlank()
                || evaluation.sha256()==null || !evaluation.sha256().matches("[0-9a-f]{64}")
                || evaluation.conclusion()==null || evaluation.conclusion().isBlank())
            throw new IllegalArgumentException("Pending candidate, evidence reference, SHA-256 and conclusion required");
        row.evaluationManifest = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(evaluation);
        audit.record(actor, null, "RELEASE_EVALUATION", id, evaluation.sha256());
        return row;
    }
    @Transactional @PostMapping("/{id}/reject")
    public ModelRelease reject(@PathVariable UUID id, @RequestBody Rejection decision) {
        var actor = access.role(UserRole.REVIEWER);
        var row = releases.findById(id).orElseThrow();
        if (!"CANDIDATE".equals(row.status) || decision.reason()==null || decision.reason().isBlank() || decision.reason().length()>1000)
            throw new IllegalArgumentException("Pending candidate and rejection reason required");
        row.status="REJECTED";
        row.rejectedBy=actor.getId();
        row.rejectedAt=Instant.now();
        row.rejectionReason=decision.reason();
        audit.record(actor, null, "RELEASE_REJECT", id, row.pipeline);
        return row;
    }
    @Transactional @PostMapping("/{id}/approve") public ModelRelease approve(@PathVariable UUID id){
        var actor=access.role(UserRole.REVIEWER);var row=releases.findById(id).orElseThrow();
        if(!row.status.equals("CANDIDATE")) throw new IllegalArgumentException("Expected a pending candidate");
        row.approvedBy=actor.getId();row.approvedAt=Instant.now();row.status="APPROVED";
        audit.record(actor, null, "RELEASE_APPROVE", id, row.pipeline);
        return row;
    }
    @Transactional @PostMapping("/{id}/publish") public ModelRelease publish(@PathVariable UUID id){
        var actor=access.role(UserRole.ADMIN);var row=releases.findById(id).orElseThrow();
        if(!row.status.equals("APPROVED")) throw new IllegalArgumentException("Independent approval required before publication");
        row.publishedBy=actor.getId();row.publishedAt=Instant.now();row.status="PUBLISHED";
        audit.record(actor, null, "RELEASE_PUBLISH", id, row.pipeline);
        return row;
    }
}
