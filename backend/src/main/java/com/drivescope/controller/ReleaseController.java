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
    public record Candidate(String pipeline,String modelVersion) {}
    @GetMapping public List<ModelRelease> list(){return releases.findAll();}
    @PostMapping public ModelRelease nominate(@RequestBody Candidate c) throws Exception{
        var actor=access.role(UserRole.RESEARCHER);
        if(c.pipeline()==null || !Set.of("yolov8n","ms2-yolov8n","yolo-llm","yolo-llm-gemma3","yolo-llm-qwen25vl","clrnet-yolov8n").contains(c.pipeline())
                || c.modelVersion()==null || !c.modelVersion().matches("yolov8n-sha256:[0-9a-f]{64}"))
            throw new IllegalArgumentException("Supply a registered pipeline and exact YOLO checkpoint version");
        var row=new ModelRelease(); row.pipeline=c.pipeline(); row.modelVersion=c.modelVersion(); row.nominatedBy=actor.getId();
        var runtime=worker.request("/runtime/"+c.pipeline(),null);
        if(!row.modelVersion.equals(runtime.path("detector").asText())) throw new IllegalArgumentException("Candidate differs from installed detector");
        row.configuration=runtime.toString();
        row.configurationHash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(row.configuration.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        return releases.save(row);
    }
    @Transactional @PostMapping("/{id}/approve") public ModelRelease approve(@PathVariable UUID id){
        var actor=access.role(UserRole.REVIEWER);var row=releases.findById(id).orElseThrow();
        if(!row.status.equals("CANDIDATE")) throw new IllegalArgumentException("Expected a pending candidate");
        row.approvedBy=actor.getId();row.approvedAt=Instant.now();row.status="APPROVED";return row;
    }
    @Transactional @PostMapping("/{id}/publish") public ModelRelease publish(@PathVariable UUID id){
        var actor=access.role(UserRole.ADMIN);var row=releases.findById(id).orElseThrow();
        if(!row.status.equals("APPROVED")) throw new IllegalArgumentException("Independent approval required before publication");
        row.publishedBy=actor.getId();row.publishedAt=Instant.now();row.status="PUBLISHED";return row;
    }
}
