package com.drivescope.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Embeddable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
public class ReviewCorrectionRevision {
    private UUID reviewerId;
    private Instant recordedAt;
    @Column(length = 2000) private String summary;
    private String riskLevel;
    @Column(length = 1000) private String labels;
    @Column(length = 1000) private String directions;
}
