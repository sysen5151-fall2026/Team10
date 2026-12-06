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
