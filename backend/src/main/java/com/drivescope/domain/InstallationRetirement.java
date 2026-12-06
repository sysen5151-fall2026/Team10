package com.drivescope.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
public class InstallationRetirement {
    @Id public String id = "local-installation";
    public UUID decisionId = UUID.randomUUID();
    public UUID authorizedBy;
    public String custodian;
    @Column(length = 500) public String reason;
    public Instant authorizedAt = Instant.now();
    public Instant completedAt;
    @Lob public String inventoryJson;
    @Lob public String providerDecisionsJson;
    public int revokedAccounts;
    public long revokedSessions;
}
