package com.drivescope.domain;
import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
@Entity @Getter @Setter @NoArgsConstructor
public class ReviewCase {
 @Version private long lockVersion;
 @Id private UUID id = UUID.randomUUID();
 @ManyToOne(optional=false) private AnalysisJob job; @ManyToOne(optional=false) private AppUser reporter; private String organization; @Column(length=2000) private String reason; private String feedbackType = "MODEL_ERROR"; private String status = "OPEN"; private String resolution; private UUID reviewerId; private String researchNote; private UUID researcherId;
 @Column(length=2000) private String correctedSummary; private String correctedRiskLevel; @Column(length=1000) private String correctedLabels; @Column(length=1000) private String correctedDirections;
 @ElementCollection
 @CollectionTable(name = "review_correction_history", joinColumns = @JoinColumn(name = "review_id"))
 @OrderColumn(name = "revision_index")
 private List<ReviewCorrectionRevision> corrections = new ArrayList<>();

 public List<ReviewCorrectionRevision> correctionHistory() {
  if (corrections.isEmpty() && correctedSummary != null) {
   // Earlier installations retained only the latest text; a later case decision could replace reviewerId.
   return List.of(new ReviewCorrectionRevision(null, null, correctedSummary, correctedRiskLevel, correctedLabels, correctedDirections));
  }
  return List.copyOf(corrections);
 }

 public void recordCorrection(ReviewCorrectionRevision revision) {
  if (corrections.isEmpty() && correctedSummary != null) corrections.addAll(correctionHistory());
  corrections.add(revision);
  correctedSummary = revision.getSummary();
  correctedRiskLevel = revision.getRiskLevel();
  correctedLabels = revision.getLabels();
  correctedDirections = revision.getDirections();
  reviewerId = revision.getReviewerId();
 }
 public static ReviewCase forUnverifiedModel(AnalysisJob job) {
  ReviewCase review = new ReviewCase();
  review.setJob(job);
  review.setReporter(job.getRequestedBy());
  review.setOrganization(job.getAsset().getOrganization());
  review.setFeedbackType("LLM_REVIEW_REQUIRED");
  review.setReason("Automatically queued for independent review of unverified model output.");
  return review;
 }
 private Instant createdAt = Instant.now();
}
