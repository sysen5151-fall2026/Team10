package com.drivescope.controller;
import com.drivescope.domain.*;
import com.drivescope.repository.*;
import com.drivescope.security.CurrentUser;
import com.drivescope.service.*;
import com.drivescope.dto.AssetDtos.JobView;
import lombok.RequiredArgsConstructor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import java.time.Instant;
@RestController @RequestMapping("/api/reviews") @RequiredArgsConstructor
public class ReviewController {
 private final ReviewCaseRepository reviews;private final NoticeRepository notices;private final AnalysisJobRepository jobs;private final OrganizationRepository organizations;private final VehicleRepository vehicles;
 private final MediaAssetRepository media;
 private final NuScenesImportService dataset;
 private final BusinessAccess access;private final AssetAccessService assets;private final AuditService audit;
 public record Report(@NotNull UUID jobId,String feedbackType,@NotBlank @Size(max=2000) String reason){}
 public record Decision(@NotBlank String status,@NotBlank @Size(max=255) String resolution){}
 public record Draft(@NotBlank @Size(max=2000) String content,@NotBlank String scope,@NotBlank String risk){}
 public record Text(@NotBlank @Size(max=255) String text){}
 public record Approval(boolean approve,@NotBlank @Size(max=255) String reason){}
 public record Correction(@NotBlank @Size(max=2000) String summary,@NotBlank String riskLevel,@Size(max=1000) String labels,@Size(max=1000) String directions){}
 public record ReviewerFlag(@NotNull UUID jobId,@NotBlank @Size(max=2000) String reason){}
 public record ReviewView(UUID id,UUID jobId,String sceneKey,String assetName,String organization,String reporter,String feedbackType,String reason,String status,String resolution,UUID reviewerId,String researchNote,String correctedSummary,String correctedRiskLevel,String correctedLabels,String correctedDirections,Instant createdAt){}
 public record NoticeView(UUID id,UUID reviewId,String organization,String content,String scope,String risk,String status,int revision,Integer approvedRevision,String approvalReason,Instant publishedAt){}
 private String sceneKey(MediaAsset asset) {
  String scene = asset.getSceneToken();
  if (scene == null || scene.isBlank()) scene = dataset.sceneForCaptureSource(asset.getSourceId());
  return scene == null ? "asset:" + asset.getId() : scene;
 }
 private record ReviewGroup(String organization, String sceneKey) {}
 private ReviewGroup group(MediaAsset asset) { return new ReviewGroup(asset.getOrganization(), sceneKey(asset)); }
 private ReviewView view(ReviewCase r,AppUser viewer){boolean internal=viewer.getRole()!=UserRole.DRIVER;return new ReviewView(r.getId(),r.getJob().getId(),sceneKey(r.getJob().getAsset()),r.getJob().getAsset().getOriginalName(),r.getOrganization(),r.getReporter().getDisplayName(),r.getFeedbackType(),r.getReason(),r.getStatus(),internal?r.getResolution():null,internal?r.getReviewerId():null,internal?r.getResearchNote():null,internal?r.getCorrectedSummary():null,internal?r.getCorrectedRiskLevel():null,internal?r.getCorrectedLabels():null,internal?r.getCorrectedDirections():null,r.getCreatedAt());}
 private NoticeView view(Notice n){return new NoticeView(n.getId(),n.getReviewCase().getId(),n.getOrganization(),n.getContent(),n.getScope(),n.getRisk(),n.getStatus(),n.getRevision(),n.getApprovedRevision(),n.getApprovalReason(),n.getPublishedAt());}
 private boolean canRead(AppUser u,ReviewCase r){return Set.of(UserRole.ADMIN,UserRole.REVIEWER,UserRole.RESEARCHER).contains(u.getRole())||(u.getRole()==UserRole.DRIVER?r.getReporter().getId().equals(u.getId()):access.inOrganization(u,r.getOrganization()));}
 private AnalysisJob reviewableJob(AppUser user,UUID id){
  var job=jobs.findById(id).orElseThrow();
  var asset=media.lockById(job.getAsset().getId()).orElseThrow();
  assets.requireRead(user,asset);
  return jobs.lockById(id).orElseThrow();
 }
 @GetMapping public List<ReviewView> list(){AppUser u=CurrentUser.require();return reviews.findAll().stream().filter(r->canRead(u,r)).sorted(Comparator.comparing(ReviewCase::getCreatedAt).reversed()).map(r->view(r,u)).toList();}
 @GetMapping("/candidates") public List<JobView> candidates() {
  AppUser user = access.role(UserRole.REVIEWER);
  Set<ReviewGroup> seen = new HashSet<>();
  for (var review : reviews.findAll()) seen.add(group(review.getJob().getAsset()));
  return jobs.findAll().stream().filter(j -> assets.canReadJob(user, j))
      .filter(j -> j.getAsset().getOrganization() != null)
      .filter(j -> Set.of(JobStatus.COMPLETED, JobStatus.FAILED).contains(j.getStatus()))
      .sorted(Comparator.comparing(AnalysisJob::getCreatedAt).reversed())
      .filter(j -> seen.add(group(j.getAsset()))).map(j -> JobView.from(j, user)).toList();
 }
 public record SupportView(UUID analysisId, UUID reviewId, JobStatus analysisStatus, String issue, String failure, String responsibleFunction) {}
 @GetMapping("/{id}/support")
 public SupportView support(@PathVariable UUID id) {
     var actor=access.role(UserRole.REVIEWER,UserRole.ADMIN,UserRole.ENTERPRISE_ADMIN);
     var review=reviews.findById(id).orElseThrow();
     var job=review.getJob();
     if (!canRead(actor,review)) throw new AccessDeniedException("Review case is not visible");
     assets.requireRead(actor,job.getAsset());
     return new SupportView(job.getId(),id,job.getStatus(),review.getReason(),job.getErrorMessage(),"F4 Support Enterprise Follow-up and Independent Review");
 }
 @GetMapping("/{id}/scene-jobs") public List<JobView> sceneJobs(@PathVariable UUID id){AppUser u=CurrentUser.require();ReviewCase r=reviews.findById(id).orElseThrow();if(!canRead(u,r))throw new AccessDeniedException("Review case is not visible");String key=sceneKey(r.getJob().getAsset());return jobs.findAll().stream().filter(j -> assets.canReadJob(u,j)).filter(j->Objects.equals(j.getAsset().getOrganization(),r.getOrganization())).filter(j->sceneKey(j.getAsset()).equals(key)).sorted(Comparator.comparing(AnalysisJob::getCreatedAt)).map(j -> JobView.from(j, u)).toList();}
 @PostMapping("/reviewer-flag") @Transactional public ReviewView reviewerFlag(@Valid @RequestBody ReviewerFlag f){AppUser u=access.role(UserRole.REVIEWER);AnalysisJob job=reviewableJob(u,f.jobId());if(job.getAsset().getOrganization()==null)throw new IllegalArgumentException("Analysis has no organization routing information");if(reviews.findAll().stream().anyMatch(r->r.getJob().getId().equals(job.getId())))throw new IllegalArgumentException("This analysis already has a review case");ReviewCase c=new ReviewCase();c.setJob(job);c.setReporter(u);c.setOrganization(job.getAsset().getOrganization());c.setFeedbackType("REVIEWER_FLAG");c.setReason(f.reason());c.setStatus("IN_REVIEW");c.setReviewerId(u.getId());reviews.save(c);audit.record(u,c.getOrganization(),"REVIEWER_FLAG",c.getId(),f.reason());return view(c,u);}
 @PostMapping @Transactional public ReviewView report(@Valid @RequestBody Report r){AppUser u=access.role(UserRole.DRIVER);AnalysisJob job=reviewableJob(u,r.jobId());if(!job.getRequestedBy().getId().equals(u.getId()))throw new AccessDeniedException("You can only report your own results");assets.requireRead(u,job.getAsset());if(job.getAsset().getOrganization()==null)throw new IllegalArgumentException("Link a vehicle before submitting for review");String type=Objects.requireNonNullElse(r.feedbackType(),"MODEL_ERROR");if(!Set.of("MODEL_ERROR","DANGER_EVENT","OTHER").contains(type))throw new IllegalArgumentException("Invalid feedback type");
 var previous=reviews.findFirstByJobIdAndReporterIdAndFeedbackTypeAndReasonOrderByCreatedAtAsc(job.getId(),u.getId(),type,r.reason());
 if(previous.isPresent())return view(previous.get(),u);
 ReviewCase c=new ReviewCase();c.setJob(job);c.setReporter(u);c.setOrganization(job.getAsset().getOrganization());c.setFeedbackType(type);c.setReason(r.reason());reviews.save(c);audit.record(u,c.getOrganization(),"ISSUE_REPORT",c.getId(),type+": "+r.reason());return view(c,u);}
 @PostMapping("/{id}/decision") @Transactional public ReviewView decision(@PathVariable UUID id,@Valid @RequestBody Decision d){AppUser u=access.role(UserRole.REVIEWER);ReviewCase r=reviews.findById(id).orElseThrow();access.organization(u,r.getOrganization());if(r.getStatus().equals("CLOSED"))throw new IllegalArgumentException("Issue is already closed");if(!Set.of("IN_REVIEW","CONFIRMED","DISMISSED","WAITING_FOR_INFO","INSUFFICIENT_EVIDENCE","CLOSED").contains(d.status()))throw new IllegalArgumentException("Invalid review status");if(d.status().equals("CLOSED")&&!Set.of("CONFIRMED","DISMISSED","INSUFFICIENT_EVIDENCE").contains(r.getStatus()))throw new IllegalArgumentException("Close only after a final review outcome");r.setStatus(d.status());r.setResolution(d.resolution());r.setReviewerId(u.getId());reviews.save(r);audit.record(u,r.getOrganization(),"REVIEW_DECISION",id,d.status()+": "+d.resolution());return view(r,u);}
 @GetMapping("/{id}/corrections") @Transactional(readOnly = true)
 public List<ReviewCorrectionRevision> correctionHistory(@PathVariable UUID id) {
  AppUser user = access.role(UserRole.REVIEWER, UserRole.RESEARCHER, UserRole.ENTERPRISE_ADMIN, UserRole.ADMIN);
  ReviewCase review = reviews.findById(id).orElseThrow();
  if (!canRead(user, review)) throw new AccessDeniedException("Review case is not visible");
  return review.correctionHistory();
 }
 @PutMapping("/{id}/correction") @Transactional
 public ReviewView correction(@PathVariable UUID id, @Valid @RequestBody Correction correction) {
  AppUser user = access.role(UserRole.REVIEWER);
  ReviewCase review = reviews.findById(id).orElseThrow();
  access.organization(user, review.getOrganization());
  if ("CLOSED".equals(review.getStatus())) throw new IllegalArgumentException("Issue is already closed");
  if (!Set.of("LOW","MEDIUM","HIGH","UNKNOWN").contains(correction.riskLevel()))
   throw new IllegalArgumentException("Invalid corrected risk level");
  ReviewCorrectionRevision revision = new ReviewCorrectionRevision(user.getId(), Instant.now(), correction.summary(),
      correction.riskLevel(), correction.labels(), correction.directions());
  review.recordCorrection(revision);
  reviews.save(review);
  String detail = correction.riskLevel() + ": " + correction.summary();
  audit.record(user, review.getOrganization(), "REVIEW_CORRECTION", id, detail.substring(0, Math.min(2000, detail.length())));
  return view(review, user);
 }
 @PostMapping("/{id}/research") @Transactional public ReviewView research(@PathVariable UUID id,@Valid @RequestBody Text note){AppUser u=access.role(UserRole.RESEARCHER);ReviewCase r=reviews.findById(id).orElseThrow();access.organization(u,r.getOrganization());r.setResearchNote(note.text());r.setResearcherId(u.getId());reviews.save(r);audit.record(u,r.getOrganization(),"RESEARCH_FEEDBACK",id,note.text());return view(r,u);}
 @PostMapping("/{id}/notices") @Transactional public NoticeView draft(@PathVariable UUID id,@Valid @RequestBody Draft d){AppUser u=access.role(UserRole.REVIEWER);ReviewCase r=reviews.findById(id).orElseThrow();access.organization(u,r.getOrganization());if(!r.getStatus().equals("CONFIRMED"))throw new IllegalArgumentException("Confirm the issue before drafting a notice");Notice n=new Notice();n.setReviewCase(r);n.setOrganization(r.getOrganization());n.setDraftedBy(u.getId());setDraft(n,d);notices.save(n);audit.record(u,n.getOrganization(),"NOTICE_DRAFT",n.getId(),d.scope()+"/"+d.risk());return view(n);}
 private void setDraft(Notice n,Draft d){if(!Set.of("VEHICLE","MODEL","ENTERPRISE").contains(d.scope())||!Set.of("LOW","HIGH").contains(d.risk()))throw new IllegalArgumentException("Invalid scope or risk level");n.setContent(d.content());n.setScope(d.scope());n.setRisk(d.risk());n.setStatus("DRAFT");n.setApprovedBy(null);n.setApprovedRevision(null);n.setApprovalReason(null);}
 @PutMapping("/notices/{id}") @Transactional public NoticeView edit(@PathVariable UUID id,@Valid @RequestBody Draft d){AppUser u=access.role(UserRole.REVIEWER);Notice n=notices.findById(id).orElseThrow();access.organization(u,n.getOrganization());if(n.getStatus().equals("PUBLISHED"))throw new IllegalArgumentException("Published notices cannot be edited in place");n.setRevision(n.getRevision()+1);setDraft(n,d);notices.save(n);audit.record(u,n.getOrganization(),"NOTICE_EDIT",id,"revision="+n.getRevision());return view(n);}
 @PostMapping("/notices/{id}/submit") @Transactional public NoticeView submit(@PathVariable UUID id){AppUser u=access.role(UserRole.REVIEWER);Notice n=notices.findById(id).orElseThrow();access.organization(u,n.getOrganization());if(!n.getStatus().equals("DRAFT"))throw new IllegalArgumentException("Only drafts can be submitted");boolean auto=organizations.findAll().stream().anyMatch(o->o.getName().equals(n.getOrganization())&&o.isAutoPublishLowRisk());if(auto&&n.getScope().equals("VEHICLE")&&n.getRisk().equals("LOW")){n.setApprovedRevision(n.getRevision());n.setApprovalReason("Preset low-risk single-vehicle rule v1");n.setStatus("PUBLISHED");n.setPublishedAt(Instant.now());}else n.setStatus("PENDING_APPROVAL");notices.save(n);audit.record(u,n.getOrganization(),"NOTICE_SUBMIT",id,n.getStatus());return view(n);}
 @PostMapping("/notices/{id}/approve") @Transactional public NoticeView approve(@PathVariable UUID id,@Valid @RequestBody Approval a){AppUser u=access.role(UserRole.ENTERPRISE_ADMIN);Notice n=notices.findById(id).orElseThrow();access.organization(u,n.getOrganization());if(u.getId().equals(n.getDraftedBy()))throw new AccessDeniedException("Independent approval required");if(!n.getStatus().equals("PENDING_APPROVAL"))throw new IllegalArgumentException("Notice is not pending approval");n.setStatus(a.approve()?"APPROVED":"DRAFT");n.setApprovedBy(a.approve()?u.getId():null);n.setApprovedRevision(a.approve()?n.getRevision():null);n.setApprovalReason(a.reason());notices.save(n);audit.record(u,n.getOrganization(),"NOTICE_APPROVAL",id,a.reason());return view(n);}
 @PostMapping("/notices/{id}/publish") @Transactional public NoticeView publish(@PathVariable UUID id){AppUser u=access.role(UserRole.ENTERPRISE_ADMIN);Notice n=notices.findById(id).orElseThrow();access.organization(u,n.getOrganization());if(!n.getStatus().equals("APPROVED")||!Objects.equals(n.getApprovedRevision(),n.getRevision()))throw new IllegalArgumentException("Current version has not been approved");n.setStatus("PUBLISHED");n.setPublishedAt(Instant.now());notices.save(n);audit.record(u,n.getOrganization(),"NOTICE_PUBLISH",id,"revision="+n.getRevision());return view(n);}
 @GetMapping("/notices") public List<NoticeView> notices(){AppUser u=CurrentUser.require();return notices.findAll().stream().filter(n->{if(u.getRole()!=UserRole.DRIVER)return canRead(u,n.getReviewCase());if(!n.getStatus().equals("PUBLISHED"))return false;Vehicle source=n.getReviewCase().getJob().getAsset().getVehicle();return source!=null&&vehicles.findByOwnerIdOrderByCreatedAtDesc(u.getId()).stream().anyMatch(v->v.getManufacturerOrganization().equals(n.getOrganization())&&(n.getScope().equals("ENTERPRISE")||n.getScope().equals("MODEL")&&v.getModelName().equals(source.getModelName())||n.getScope().equals("VEHICLE")&&v.getId().equals(source.getId())));}).map(this::view).toList();}
}
