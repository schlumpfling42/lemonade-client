package net.rka.ai.agent;

import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;

/**
 * A request whose answer is exactly one function call: the code of an edit or a repair ({@code write_code}), the plan
 * ({@code submit_plan}), the analysis of a message ({@code route}, {@code ask_user} or one read tool). It is sent with
 * {@code parallel_tool_calls: false}, so the model server's parser takes one call and ends the answer after it.
 * <p>
 * Without it the server accepts any number of calls, and the local model sometimes wrote its call again, and again, until the output
 * limit cut it: a repair then ran 2,500 tokens (167 s) for a fix that was whole after a third of them, and the cut answer reached the
 * client as text. Everywhere else parallel calls stay on: the chat agent and a skill's tool steps read several files in one answer.
 */
final class SingleCall {

    private SingleCall() {
    }

    /** The given parameters (null: none of its own) with parallel tool calls turned off. */
    static OpenAiChatRequestParameters parameters(ChatRequestParameters base) {
        OpenAiChatRequestParameters.Builder builder = OpenAiChatRequestParameters.builder();
        if (base != null) builder.overrideWith(base);
        return builder.parallelToolCalls(false).build();
    }
}
