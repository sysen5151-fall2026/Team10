package com.drivescope.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity @Getter @Setter @NoArgsConstructor
@org.hibernate.annotations.DynamicUpdate
@Table(name = "app_users")
public class AppUser {
    @Id private UUID id = UUID.randomUUID();
    @Column(unique = true, nullable = false) private String username;
    @Column(nullable = false) private String passwordHash;
    @Column(nullable = false) private String displayName;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private UserRole role;
    private String organization;
    @ManyToOne private Organization enterprise;
    private boolean enabled = true;
    private Instant createdAt = Instant.now();
}
