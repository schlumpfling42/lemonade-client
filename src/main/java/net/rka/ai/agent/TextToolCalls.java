package net.rka.ai.agent;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import net.rka.ai.tracing.AgentLog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A tool call the model wrote into its text instead of calling the tool: the local model sometimes answers
 * {@code write_code<|content_invoke_tool_json|>{"name":"write_code","args":{"texts":[...]}}} as text, its chat template's
 * form of a call that the server did not turn into one. The repair of a reactive test once wrote a good fix that way, twice, and
 * the job threw it away and was rolled back. Such a call, for a tool the request offered, becomes a real call.
 * <p>
 * Only when the reply has no real call and the text holds the marker: plain JSON in a text answer stays text (a plan or a
 * roadmap is JSON on purpose). A call written more than once counts once, the last whole one (the model's revision); a call cut off
 * by the output limit is not whole and is dropped.
 */
final class TextToolCalls {

    static final String MARKER = "<|content_invoke_tool_json|>";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonFactory FACTORY = JSON.getFactory();

    private TextToolCalls() {
    }

    static ChatResponse recover(ChatRequest request, ChatResponse response) {
        AiMessage reply = response.aiMessage();
        if (reply == null || reply.hasToolExecutionRequests() || reply.text() == null || !reply.text().contains(MARKER)) return response;
        List<ToolSpecification> tools = request.toolSpecifications() == null ? List.of() : request.toolSpecifications();
        Set<String> offered = tools.stream().map(ToolSpecification::name).collect(Collectors.toSet());
        List<ToolExecutionRequest> calls = parse(reply.text(), offered);
        if (calls.isEmpty()) return response;
        AgentLog.current().line("   ↺ the model wrote " + calls.size() + " tool call(s) as text (" + calls.stream().map(ToolExecutionRequest::name)
                .collect(Collectors.joining(", ")) + "): taken as calls");
        AiMessage recovered = reply.thinking() == null ? AiMessage.from(calls) : AiMessage.builder().thinking(reply.thinking()).toolExecutionRequests(calls).build();
        // Only whole calls are taken, so the answer did end with a call: what the limit cut was a repeat after it. Left as "cut off", the
        // call would be dropped as half-written (ContextFittingChatModel), and a repair's good fix was lost that way
        // (the finish reason lives in the metadata: the builder refuses both)
        dev.langchain4j.model.output.FinishReason ended = dev.langchain4j.model.output.FinishReason.TOOL_EXECUTION;
        return response.metadata() == null
                ? ChatResponse.builder().aiMessage(recovered).finishReason(ended).build()
                : ChatResponse.builder().aiMessage(recovered).metadata(response.metadata().toBuilder().finishReason(ended).build()).build();
    }

    /** The calls written as text, for offered tools only, one per tool (its last whole writing), in order of first appearance. */
    static List<ToolExecutionRequest> parse(String text, Set<String> offered) {
        Map<String, String> argumentsByTool = new LinkedHashMap<>();
        int at = text.indexOf(MARKER);
        while (at >= 0) {
            int json = at + MARKER.length();
            String declared = nameBefore(text, at);
            try (JsonParser parser = FACTORY.createParser(text.substring(json))) {
                JsonNode node = JSON.readTree(parser);
                String name = node.path("name").asText(declared);
                JsonNode arguments = node.has("args") ? node.get("args") : node.has("arguments") ? node.get("arguments") : node;
                if (arguments.isTextual()) arguments = JSON.readTree(arguments.asText()); // arguments as a JSON string
                if (offered.contains(name) && arguments.isObject()) {
                    argumentsByTool.remove(name); // the last whole writing wins, in the place of the first
                    argumentsByTool.put(name, JSON.writeValueAsString(arguments));
                }
            } catch (Exception e) {
                // not whole (cut by the output limit) or not JSON: not a call
            }
            at = text.indexOf(MARKER, json);
        }
        List<ToolExecutionRequest> calls = new ArrayList<>();
        argumentsByTool.forEach((name, arguments) -> calls.add(ToolExecutionRequest.builder()
                .id("text-" + UUID.randomUUID().toString().substring(0, 8)).name(name).arguments(arguments).build()));
        return calls;
    }

    private static String nameBefore(String text, int marker) {
        int start = marker;
        while (start > 0 && (Character.isLetterOrDigit(text.charAt(start - 1)) || text.charAt(start - 1) == '_')) start--;
        return text.substring(start, marker);
    }
}
