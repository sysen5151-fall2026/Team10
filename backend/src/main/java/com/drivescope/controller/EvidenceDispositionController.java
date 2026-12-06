package com.drivescope.controller;

import com.drivescope.service.EvidenceDispositionService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/assets/{id}/disposition")
public class EvidenceDispositionController {
    private final EvidenceDispositionService service;
    public record Decision(String reason) {}

    @PostMapping("/{action}")
    public ResponseEntity<?> decide(@PathVariable UUID id, @PathVariable String action,
                                    @RequestBody Decision decision) throws IOException {
        String state = service.decide(id, action, decision.reason());
        if ("EXPORT".equals(action))
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename="+id+".zip")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).body(new FileSystemResource(service.exportPath(id)));
        if ("DELETE".equals(action)) {
            try {
                service.finishDelete(id);
            } catch (IOException unavailable) {
                return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("assetId",id,"disposition","DELETE_PENDING","error","Deletion authorized; storage cleanup will retry"));
            }
            state = "DELETED";
        }
        return ResponseEntity.ok(Map.of("assetId",id,"disposition",state));
    }
}
