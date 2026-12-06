package com.drivescope.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity @Getter @Setter @NoArgsConstructor
public class MediaAsset {
    @Id private UUID id = UUID.randomUUID();
    @ManyToOne private AppUser owner;
    @ManyToOne private Vehicle vehicle;
    private String organization;
    @Column(nullable = false) private String originalName;
    @Column(nullable = false, unique = true) private String relativePath;
    @Column(nullable = false) private String contentType;
    private long sizeBytes;
    @Column(length = 64) private String validatedSha256;
    @Enumerated(EnumType.STRING) private AssetType type;
    @Enumerated(EnumType.STRING) private AssetScope scope;
    @Lob private String researchPermission;
    private long permissionRevision;
    private String datasetVersion;
    private String sceneToken;
    private Instant capturedAt;
    private String sourceId;

    public CaptureMetadata requireCaptureMetadata() {
        return new CaptureMetadata(capturedAt, sourceId);
    }

    private Instant createdAt = Instant.now();
    private Instant expiresAt;
    // Existing rows predate disposition tracking.
    private String disposition;
    public String getDisposition() { return disposition == null ? "RETAINED" : disposition; }
    public boolean isWithdrawn() { return getDisposition().startsWith("DELET"); }
}
