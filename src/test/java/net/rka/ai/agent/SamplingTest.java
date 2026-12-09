package net.rka.ai.agent;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SamplingTest {

    @Test
    void topKTravelsWithTheOtherExtraFieldsOfARequest() {
        Map<String, Object> extra = Sampling.with(Map.of("chat_template_kwargs", Map.of("reasoning_effort", "low")));

        assertEquals(Map.of("reasoning_effort", "low"), extra.get("chat_template_kwargs"));
        assertTrue(Sampling.topK() <= 0 || extra.containsKey("top_k"), extra.toString());
    }

    @Test
    void aRequestWithAnEffortInTheTemplateStillCarriesTopK() {
        var parameters = Effort.parameters("high", true);

        assertEquals(Map.of("reasoning_effort", "high"), parameters.customParameters().get("chat_template_kwargs"));
        assertTrue(Sampling.topK() <= 0 || parameters.customParameters().containsKey("top_k"), parameters.customParameters().toString());
    }

    @Test
    void anEffortAsTheOpenAiFieldLeavesTheModelsExtraFieldsAlone() {
        // Magnitude: reasoning_effort is read and mapped; in chat_template_kwargs Qwen4's template refused "medium" (HTTP 400)
        var parameters = Effort.parameters("medium", false);

        assertEquals("medium", parameters.reasoningEffort());
        assertTrue(parameters.customParameters() == null || parameters.customParameters().isEmpty(), "no extra fields of its own: the model's (top_k) stay");
        assertEquals(null, Effort.defaultField("low", true));
        assertEquals("low", Effort.defaultField("low", false));
        assertEquals(null, Effort.defaultExtra("low", false).get("chat_template_kwargs"));
    }
}
