package net.rka.ai.agent;

import net.rka.ai.config.Env;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;

import java.util.Map;
import java.util.Set;

/**
 * How hard the model thinks for one request. The agent runs at a low effort by default (short thinking is most of the speed of a local
 * model); the steps that decide where a change belongs, and whether it does what was asked, ask for more.
 * <p>
 * Where the effort goes depends on the server ({@code MODEL_EFFORT_FIELD}): {@code reasoning_effort} (default) is the OpenAI field, which
 * Magnitude and other OpenAI-compatible servers read and map to what the model has; {@code chat_template_kwargs} hands it to llama.cpp's
 * chat template as a variable (Lemonade). Magnitude passes {@code chat_template_kwargs} to the template unchanged, and Qwen4's template
 * refuses an effort it does not know: "medium" was HTTP 400 there, while {@code reasoning_effort: medium} works.
 */
public final class Effort {

    public static final Set<String> LEVELS = Set.of("low", "medium", "high");
    /** The value of {@code MODEL_EFFORT_FIELD} that sends the effort as a chat template variable. */
    static final String TEMPLATE = "chat_template_kwargs";

    private Effort() {
    }

    /** Whether the effort goes into {@code chat_template_kwargs} (llama.cpp, Lemonade) instead of {@code reasoning_effort}. */
    static boolean inTemplate() {
        return Env.get("MODEL_EFFORT_FIELD", "reasoning_effort").strip().equalsIgnoreCase(TEMPLATE);
    }

    /** The request parameters that set the effort for one request. */
    public static OpenAiChatRequestParameters parameters(String level) {
        return parameters(level, inTemplate());
    }

    static OpenAiChatRequestParameters parameters(String level, boolean inTemplate) {
        if (inTemplate) {
            return OpenAiChatRequestParameters.builder()
                    .customParameters(Sampling.with(Map.of(TEMPLATE, Map.of("reasoning_effort", level))))
                    .build();
        }
        // The request's own extra fields would replace the model's (top_k): it has none, so the model's stay
        return OpenAiChatRequestParameters.builder().reasoningEffort(level).build();
    }

    /** The extra request fields every request carries for the default effort ({@code effort}; empty: none). */
    static Map<String, Object> defaultExtra(String effort, boolean inTemplate) {
        return Sampling.with(effort.isEmpty() || !inTemplate ? Map.of() : Map.of(TEMPLATE, Map.of("reasoning_effort", effort)));
    }

    /** The default effort as the OpenAI field, or null when it travels in the template (or there is none). */
    static String defaultField(String effort, boolean inTemplate) {
        return effort.isEmpty() || inTemplate ? null : effort;
    }
}
