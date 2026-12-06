package com.drivescope.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorkerResultContractTests {
 private final ObjectMapper mapper = new ObjectMapper();

 private JsonNode valid() throws Exception {
  return mapper.readTree("""
   {"schemaVersion":"drivescope-worker-result-v1","inputSha256":"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855","evidenceLink":{"inputReference":"test.jpg","modelVersion":"yolov8n-sha256:test"},"notice":"Advisory only.","mode":"yolo-inference","modelVersion":"yolov8n-sha256:test","detections":[],
    "roadGeometry":{"status":"UNAVAILABLE","method":"clrnet-unavailable-classical-fallback-v1","reason":"No lane evidence","warning":"fallback"},
    "tracking":{"status":"INSUFFICIENT_EVIDENCE","method":"same-class-centroid-association-v1","reason":"Need two observations"},
    "trajectoryPrediction":{"status":"INSUFFICIENT_EVIDENCE","method":"constant-image-velocity-v1","reason":"Need three observations"},
    "visualAttentionRisk":{"status":"INSUFFICIENT_EVIDENCE","level":"UNKNOWN"}}
   """);
 }

 @Test void validBackwardCompatibleWorkerResultPasses() throws Exception {
  assertDoesNotThrow(() -> AnalysisService.validateModelResult(valid()));
 }

 @Test void missingRequiredRoadGeometryFieldFailsClosed() throws Exception {
  JsonNode result = valid();
  ((com.fasterxml.jackson.databind.node.ObjectNode) result).with("roadGeometry").remove("method");
  assertThrows(IllegalArgumentException.class, () -> AnalysisService.validateModelResult(result));
 }

 @Test void wrongTypeAndUnknownEnumFailClosed() throws Exception {
  JsonNode wrongType = valid();
  ((com.fasterxml.jackson.databind.node.ObjectNode) wrongType).with("tracking").put("status", 4);
  assertThrows(IllegalArgumentException.class, () -> AnalysisService.validateModelResult(wrongType));
  JsonNode unknown = valid();
  ((com.fasterxml.jackson.databind.node.ObjectNode) unknown).with("roadGeometry").put("status", "NEW_STATUS");
  assertThrows(IllegalArgumentException.class, () -> AnalysisService.validateModelResult(unknown));
 }

 @Test void invalidRiskLevelFailsClosed() throws Exception {
  JsonNode result = valid();
  ((com.fasterxml.jackson.databind.node.ObjectNode) result).with("visualAttentionRisk").put("level", "CRITICAL");
  assertThrows(IllegalArgumentException.class, () -> AnalysisService.validateModelResult(result));
 }
}
