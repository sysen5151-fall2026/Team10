package com.drivescope.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity @Getter @Setter @NoArgsConstructor
public class AnalysisJob {
    @Lob private String experimentPermission;
    @Id private UUID id = UUID.randomUUID();
    @ManyToOne(optional = false) private AppUser requestedBy;
    @ManyToOne(optional = false) private MediaAsset asset;
    @Enumerated(EnumType.STRING) private JobStatus status = JobStatus.QUEUED;
    private String modelKey;
    private UUID releaseId;
    @Column(length=4000) private String releaseConfiguration;
    private UUID replayOf;
    @Column(length=4000) private String experimentConfig;
    private String experimentInput;
    private String approvedModelVersion;
    @Column(length = 1000000) private String resultJson;
    private String outputRelativePath;
    private String errorMessage;
    private String requestId;
    private String modelVersion;
    private String schemaVersion;
    private String inputSha256;
    @Column(length = 64) private String validatedInputSha256;
    @Column(length = 10000) private String evidenceLinkJson;
    private int attempts;
    private Instant startedAt;
    private Instant createdAt = Instant.now();
    private Instant completedAt;
}
