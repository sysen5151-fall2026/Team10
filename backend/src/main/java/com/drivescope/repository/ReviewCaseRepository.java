package com.drivescope.repository;
import com.drivescope.domain.ReviewCase;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
public interface ReviewCaseRepository extends JpaRepository<ReviewCase, UUID> {
    boolean existsByJobIdAndFeedbackType(UUID jobId, String feedbackType);
}
