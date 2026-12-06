package com.drivescope.service;
import com.drivescope.domain.*;
import com.drivescope.repository.AnalysisJobRepository;
import com.drivescope.repository.ReviewCaseRepository;
import com.drivescope.dto.LlmEvidence;
import org.springframework.transaction.support.TransactionTemplate;
import com.fasterxml.jackson.databind.*;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.*;
import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
@Service @RequiredArgsConstructor
public class AnalysisService {
 private final WorkerClient worker;private final AnalysisJobRepository jobs;private final StorageService storage;private final NuScenesImportService dataset;private final ObjectMapper mapper;
 @Value("${drivescope.worker-url:http://127.0.0.1:8090}") private String workerUrl;
 @Value("${drivescope.inference-timeout:PT5M}") private Duration inferenceTimeout;
 private final ReviewCaseRepository reviews;
 private final TransactionTemplate transaction;
 private static final Logger log=LoggerFactory.getLogger(AnalysisService.class);
 @Async public void analyze(AnalysisJob job) {
  try {
   job.setStatus(JobStatus.PROCESSING);job.setStartedAt(Instant.now());jobs.save(job);
   JsonNode result;
   if(job.getModelKey().equals("dataset-ground-truth")) result=dataset.summary(job.getAsset().getSceneToken());
   else {
    Path input=job.getAsset().getType()==AssetType.NUSCENES_SCENE?dataset.firstCamera(job.getAsset().getSceneToken()):storage.resolve(job.getAsset().getRelativePath());
    Map<String,Object> payload=new HashMap<>();
    if (job.getValidatedInputSha256() != null) payload.put("validatedInputSha256", job.getValidatedInputSha256());
    payload.put("modelKey",job.getModelKey());payload.put("path",input.toString());
    payload.put("jobId",job.getId().toString());payload.put("requestId",Objects.requireNonNullElse(job.getRequestId(),job.getId().toString()));
    payload.put("expectedModelVersion",Objects.requireNonNull(job.getApprovedModelVersion(),"Missing approved model version"));
    payload.put("releaseConfiguration",mapper.readTree(job.getReleaseConfiguration()));
    if(job.getExperimentConfig()!=null){
     payload.put("experimentConfig",mapper.readTree(job.getExperimentConfig()));payload.put("experimentInput",job.getExperimentInput());
    }
    String body=mapper.writeValueAsString(payload);
    HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();HttpResponse<String> response=null;
    for(int attempt=1;attempt<=3;attempt++){
     job.setAttempts(attempt);jobs.save(job);
     try {response=client.send(HttpRequest.newBuilder(URI.create(workerUrl+"/infer")).timeout(inferenceTimeout).header("X-Worker-Token",worker.token()).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),HttpResponse.BodyHandlers.ofString());if(response.statusCode()<500)break;}
     catch(java.io.IOException e){if(attempt==3)throw new IllegalStateException("Inference service is unavailable. Check Worker.",e);}
     if(attempt<3)Thread.sleep(attempt==1?1000:3000);
    }
    if(response==null||response.statusCode()!=200)throw new IllegalStateException("Inference failed: "+(response==null?"no response":"worker HTTP "+response.statusCode()));
    if(response.body().length()>900000)throw new IllegalArgumentException("Model result exceeds size limit");
    result=mapper.readTree(response.body());
    validateModelResult(result);
    if(!job.getApprovedModelVersion().equals(result.path("modelVersion").asText())) throw new IllegalArgumentException("Worker version differs from approved release");
   }
   boolean reviewRequired = LlmEvidence.quarantine(result);
   String json = mapper.writeValueAsString(result);
   Path output = storage.outputPath(job.getId());
   Files.writeString(output, json);
   job.setResultJson(json);
   job.setModelVersion(result.path("modelVersion").asText());
   job.setSchemaVersion(result.path("schemaVersion").asText());
   job.setInputSha256(result.path("inputSha256").asText());
   job.setEvidenceLinkJson(mapper.writeValueAsString(result.path("evidenceLink")));
   job.setOutputRelativePath(storage.resolve("").relativize(output).toString());
   transaction.executeWithoutResult(status -> {
    if (reviewRequired) reviews.save(ReviewCase.forUnverifiedModel(job));
    job.setStatus(JobStatus.COMPLETED);
    job.setCompletedAt(Instant.now());
    jobs.save(job);
   });
  } catch (Exception e) {
   job.setResultJson(null);
   job.setOutputRelativePath(null);
   job.setStatus(JobStatus.FAILED);
   String message = e instanceof java.io.IOException ? "Evidence storage or transport unavailable" : Objects.requireNonNullElse(e.getMessage(), "Inference error");
   job.setErrorMessage(message.substring(0, Math.min(250, message.length())));
   job.setCompletedAt(Instant.now());
   jobs.save(job);
  } finally {
   log.info("request_id={} job_id={} status={} model_version={} attempts={}",job.getRequestId(),job.getId(),job.getStatus(),job.getModelVersion(),job.getAttempts());
  }
 }
 public static void validateModelResult(JsonNode result) {
  if (result == null || !result.isObject()) throw new IllegalArgumentException("Expected worker result object");
  if (!"drivescope-worker-result-v1".equals(result.path("schemaVersion").textValue()))
   throw new IllegalArgumentException("Invalid schemaVersion");
  if (!Set.of("yolo-inference", "ms2-parallel-yolo-inference").contains(result.path("mode").asText("")))
   throw new IllegalArgumentException("Invalid worker mode");
  if (!requireText(result, "inputSha256").matches("[0-9a-f]{64}"))
   throw new IllegalArgumentException("Invalid inputSha256");
  requireText(result, "modelVersion");
  requireText(result, "notice");
  JsonNode evidenceLink = result.path("evidenceLink");
  requireText(evidenceLink, "inputReference");
  requireText(evidenceLink, "modelVersion");
  JsonNode detections = result.path("detections");
  if (!detections.isArray()) throw new IllegalArgumentException("Expected detections array");
  for (JsonNode detection : detections) {
   requireText(detection, "label");
   JsonNode box = detection.path("bbox");
   if (!box.isArray() || box.size()!=4) throw new IllegalArgumentException("Expected four bbox pixel coordinates");
   for (JsonNode coordinate : box) {
    if (!coordinate.isNumber() || !Double.isFinite(coordinate.doubleValue()))
     throw new IllegalArgumentException("Invalid bbox pixel coordinate");
   }
   JsonNode confidence = detection.path("confidence");
   if (!confidence.isNumber() || !(confidence.doubleValue() >= 0 && confidence.doubleValue() <= 1))
    throw new IllegalArgumentException("Invalid detection confidence");
  }
  requireStatusObject(result, "roadGeometry", Set.of("AVAILABLE", "UNAVAILABLE", "INSUFFICIENT_EVIDENCE"));
  requireStatusObject(result, "tracking", Set.of("AVAILABLE", "INSUFFICIENT_EVIDENCE"));
  requireStatusObject(result, "trajectoryPrediction", Set.of("AVAILABLE", "INSUFFICIENT_EVIDENCE"));
  if (!"constant-image-velocity-v1".equals(result.path("trajectoryPrediction").path("method").textValue()))
   throw new IllegalArgumentException("Invalid trajectoryPrediction.method");
  JsonNode risk = result.path("visualAttentionRisk");
  if (!Set.of("AVAILABLE", "INSUFFICIENT_EVIDENCE").contains(requireText(risk, "status")) ||
      !Set.of("LOW", "MEDIUM", "HIGH", "UNKNOWN").contains(requireText(risk, "level")))
   throw new IllegalArgumentException("Invalid visual attention risk contract");
 }

 private static String requireText(JsonNode node, String field) {
  String text = node.path(field).textValue();
  if (text == null || text.isEmpty()) throw new IllegalArgumentException("Expected nonempty string for " + field);
  return text;
 }

 private static void requireStatusObject(JsonNode result, String field, Set<String> statuses) {
  JsonNode node = result.path(field);
  requireText(node, "method");
  requireText(node, "reason");
  if (!statuses.contains(requireText(node, "status"))) throw new IllegalArgumentException("Invalid " + field + ".status");
 }
}
