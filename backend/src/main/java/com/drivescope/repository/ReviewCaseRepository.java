package com.drivescope.repository;
import com.drivescope.domain.ReviewCase;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
public interface ReviewCaseRepository extends JpaRepository<ReviewCase, UUID> {
    boolean existsByJobAssetIdAndStatusNot(UUID assetId, String status);
    java.util.Optional<ReviewCase> findFirstByJobIdAndReporterIdAndFeedbackTypeAndReasonOrderByCreatedAtAsc(UUID jobId, UUID reporterId, String type, String reason);
    boolean existsByJobIdAndFeedbackType(UUID jobId, String feedbackType);
}
