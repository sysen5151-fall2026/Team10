package com.drivescope.dto;

import com.drivescope.domain.AppUser;
import com.drivescope.domain.UserRole;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

public final class LlmEvidence {
    private static final ObjectMapper JSON = new ObjectMapper();

    private LlmEvidence() {}

    /** Model responses, including legacy answer objects, never authorize their own acceptance. */
    public static boolean quarantine(JsonNode result) {
        if (!(result.path("llm") instanceof ObjectNode llm)) return false;
        JsonNode legacy = llm.remove("answer");
        if (legacy != null && !llm.has("rawAnswer")) llm.set("rawAnswer", legacy);
        if (!llm.hasNonNull("rawAnswer") && !llm.hasNonNull("rawResponse")) return false;
        llm.put("verificationStatus", "UNVERIFIED");
        return true;
    }

    /** Categorical result quality, separate from asynchronous execution state. */
    public static String outcome(com.drivescope.domain.JobStatus state, String json) {
        if (state == com.drivescope.domain.JobStatus.FAILED) return "FAILED";
        if (state != com.drivescope.domain.JobStatus.COMPLETED) return "PENDING";
        if (json == null) return "INCOMPLETE";
        try {
            var result = JSON.readTree(json);
            if (result == null || !result.isObject()) return "INCOMPLETE";
            if ("dataset-ground-truth".equals(result.path("mode").asText())) return "UNSUPPORTED";
            var provider = result.path("llm");
            if (provider.hasNonNull("rawResponse") || provider.hasNonNull("rawAnswer") || provider.hasNonNull("answer")
                    || "UNVERIFIED".equals(provider.path("verificationStatus").asText())) return "LOW_CONFIDENCE";
            if (!provider.isMissingNode() && !"COMPLETED".equals(provider.path("status").asText())) return "INCOMPLETE";
            for (String key : List.of("roadGeometry","tracking","trajectoryPrediction","visualAttentionRisk")) {
                String status = result.path(key).path("status").asText();
                if ("UNSUPPORTED".equals(status)) return "UNSUPPORTED";
                if (!"AVAILABLE".equals(status)) return "INCOMPLETE";
            }
            return "VALID";
        } catch (JsonProcessingException e) {
            return "INCOMPLETE";
        }
    }

    public static String forViewer(String json, AppUser viewer) {
        if (json == null) return null;
        try {
            var result = (ObjectNode) JSON.readTree(json);
            quarantine(result);
            if (result.path("llm") instanceof ObjectNode llm) {
                if (viewer.getRole() != UserRole.REVIEWER && viewer.getRole() != UserRole.ADMIN)
                    llm.remove(List.of("rawAnswer", "rawResponse"));
                if (viewer.getRole() == UserRole.DRIVER)
                    llm.remove(List.of("provider", "model", "requestedModel"));
            }
            if (viewer.getRole() == UserRole.DRIVER) result.remove(List.of("modelVersion", "mode"));
            return result.toString();
        } catch (JsonProcessingException | ClassCastException e) {
            throw new IllegalStateException("Stored result is unreadable", e);
        }
    }
}
