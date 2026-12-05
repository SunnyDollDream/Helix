package com.sunnydoll.helix.util;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JsonUtilsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void serializeAndDeserializeNormally() {
        String json = JsonUtils.toJson(Map.of("key", "value", "count", 3));
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = JsonUtils.fromJson(json, Map.class);
        assertThat(parsed).containsEntry("key", "value").containsEntry("count", 3);
    }

    @Test
    void toJsonSafeProducesValidJsonEvenOnSerializationFailure() {
        Object unserializable = new Object() {
            @SuppressWarnings("unused")
            public String getBroken() {
                throw new IllegalStateException("boom");
            }

            @Override
            public String toString() {
                return "line1\n\"quoted\"\\path";
            }
        };

        String fallbackJson = JsonUtils.toJsonSafe(unserializable);
        JsonNode node = objectMapper.readTree(fallbackJson);
        assertThat(node.path("raw").asString()).isEqualTo("line1\n\"quoted\"\\path");
    }
}
