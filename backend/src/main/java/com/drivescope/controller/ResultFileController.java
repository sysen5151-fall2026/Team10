package com.drivescope.controller;
import com.drivescope.dto.LlmEvidence;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.StorageService;
import lombok.RequiredArgsConstructor;
import java.nio.file.Files;
import java.io.IOException;
import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController @RequestMapping("/api/files/jobs") @RequiredArgsConstructor
public class ResultFileController {
    private final com.drivescope.service.AssetAccessService access; private final AnalysisJobRepository jobs; private final StorageService storage;
    @GetMapping("/{id}") public ResponseEntity<String> result(@PathVariable UUID id) throws IOException {
        var job=jobs.findById(id).orElseThrow();var user=CurrentUser.require();
        access.requireJob(user,job);
        if(job.getOutputRelativePath()==null || !Files.isRegularFile(storage.resolve(job.getOutputRelativePath())))return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(LlmEvidence.forViewer(Files.readString(storage.resolve(job.getOutputRelativePath())),user));
    }
}
