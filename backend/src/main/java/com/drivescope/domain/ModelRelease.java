package com.drivescope.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(uniqueConstraints=@UniqueConstraint(columnNames={"pipeline","configurationHash"}))
public class ModelRelease {
    @Id public UUID id = UUID.randomUUID();
    @Version public long revision;
    @Column(nullable=false) public String pipeline;
    @Column(nullable=false) public String modelVersion;
    @Column(nullable=false,length=4000) public String configuration;
    @Column(nullable=false) public String configurationHash;
    @Lob public String evaluationManifest;
    public UUID rejectedBy;
    public Instant rejectedAt;
    @Column(length=1000) public String rejectionReason;
    public String status = "CANDIDATE";
    public UUID nominatedBy, approvedBy, publishedBy;
    public Instant nominatedAt = Instant.now(), approvedAt, publishedAt;
}
