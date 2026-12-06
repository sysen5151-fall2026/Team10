package com.drivescope.domain;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;
@Entity @Getter @Setter @NoArgsConstructor
public class AuditEvent {
 @Id private UUID id = UUID.randomUUID();
 private UUID actorId; private String actorName; private String organization; private String action; private String resourceId; private String requestId; @Column(length=2000) private String detail;
 private String outcome;
 private Instant createdAt = Instant.now();
}
