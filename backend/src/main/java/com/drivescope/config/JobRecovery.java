package com.drivescope.config;

import com.drivescope.domain.JobStatus;
import com.drivescope.domain.ReviewCase;
import com.drivescope.dto.LlmEvidence;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.repository.ReviewCaseRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;

@Component @RequiredArgsConstructor
public class JobRecovery implements CommandLineRunner {
    private final AnalysisJobRepository jobs;
    private final ReviewCaseRepository reviews;
    private final ObjectMapper mapper;
    private static final Logger log = LoggerFactory.getLogger(JobRecovery.class);

    @Override @Transactional
    public void run(String... args) {
        for (var job : jobs.findAll()) {
            if (job.getStatus() == JobStatus.QUEUED || job.getStatus() == JobStatus.PROCESSING) {
                job.setStatus(JobStatus.FAILED);
                job.setCompletedAt(Instant.now());
                job.setErrorMessage("Service restart interrupted this job. Please submit it again.");
                jobs.save(job);
            } else if (job.getStatus() == JobStatus.COMPLETED && job.getResultJson() != null) {
                try {
                    var result = mapper.readTree(job.getResultJson());
                    if (LlmEvidence.quarantine(result) && !reviews.existsByJobIdAndFeedbackType(job.getId(), "LLM_REVIEW_REQUIRED")) {
                        reviews.save(ReviewCase.forUnverifiedModel(job));
                    }
                } catch (JsonProcessingException e) {
                    log.warn("Unparseable historical result for job {}", job.getId());
                }
            }
        }
    }
}
