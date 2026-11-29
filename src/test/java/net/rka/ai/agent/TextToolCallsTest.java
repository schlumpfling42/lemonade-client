package net.rka.ai.agent;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A tool call the local model wrote as text, in its template's form, is taken as the call. */
class TextToolCallsTest {

    // The repair of the reactive Book test, shortened: the same call twice, the second one revised
    private static final String REPAIR = "write_code<|content_invoke_tool_json|>{\"name\":\"write_code\",\"args\":{\"texts\":[\"\\t@Test\\n\\tvoid a() {\\n\\t\\t.expectBodyList(Book.class);\\n\\t}\"]}}"
            + "write_code<|content_invoke_tool_json|>{\"name\":\"write_code\",\"args\":{\"texts\":[\"\\t@Test\\n\\tvoid a() {\\n\\t\\t.expectStatus().isOk();\\n\\t}\"]}}";

    private static ChatRequest offering(String... tools) {
        List<ToolSpecification> specs = java.util.Arrays.stream(tools).map(t -> ToolSpecification.builder().name(t).description(t).build()).toList();
        return ChatRequest.builder().messages(UserMessage.from("x")).toolSpecifications(specs).build();
    }

    @Test
    void aCallWrittenAsTextForAnOfferedToolBecomesTheCallAndItsLastWritingWins() {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from(REPAIR)).build();

        ChatResponse recovered = TextToolCalls.recover(offering("write_code"), response);

        assertTrue(recovered.aiMessage().hasToolExecutionRequests());
        List<ToolExecutionRequest> calls = recovered.aiMessage().toolExecutionRequests();
        assertEquals(1, calls.size());
        assertEquals("write_code", calls.getFirst().name());
        assertTrue(calls.getFirst().arguments().contains("isOk()") && !calls.getFirst().arguments().contains("expectBodyList"), calls.getFirst().arguments());
        assertEquals(List.of("\t@Test\n\tvoid a() {\n\t\t.expectStatus().isOk();\n\t}"), EditFunction.texts(recovered.aiMessage()));
    }

    @Test
    void aWholeCallBeforeTheCutOfTheLimitIsNotTakenForAHalfWrittenOne() {
        // The reactive author-search repair: one whole call, then the same call again, cut at 2,500 tokens
        String cut = REPAIR + "write_code<|content_invoke_tool_json|>{\"name\":\"write_code\",\"args\":{\"texts\":[\"\\t@Test";
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from(cut))
                .finishReason(dev.langchain4j.model.output.FinishReason.LENGTH).build();

        ChatResponse recovered = TextToolCalls.recover(offering("write_code"), response);

        assertEquals(dev.langchain4j.model.output.FinishReason.TOOL_EXECUTION, recovered.finishReason());
        assertEquals(List.of("\t@Test\n\tvoid a() {\n\t\t.expectStatus().isOk();\n\t}"), EditFunction.texts(recovered.aiMessage()));
    }

    @Test
    void aCallCutOffByTheLimitATextWithoutTheMarkerAndAToolNotOfferedStayText() {
        String cut = "write_code<|content_invoke_tool_json|>{\"name\":\"write_code\",\"args\":{\"texts\":[\"\\t@Test\\n\\tvoid a() {";
        assertTrue(TextToolCalls.parse(cut, Set.of("write_code")).isEmpty());
        assertTrue(TextToolCalls.parse(REPAIR, Set.of("submit_plan")).isEmpty(), "write_code was not offered");

        ChatResponse plain = ChatResponse.builder().aiMessage(AiMessage.from("{\"milestones\": []}")).build();
        assertSame(plain, TextToolCalls.recover(offering("write_code"), plain), "JSON in a text answer is not a call");
        // the whole cut text before a whole call still gives the whole call
        List<ToolExecutionRequest> mixed = TextToolCalls.parse(cut + REPAIR, Set.of("write_code"));
        assertEquals(1, mixed.size());
        assertFalse(mixed.getFirst().arguments().isBlank());
    }

    @Test
    void argumentsUnderArgumentsOrAsAStringAreReadToo() {
        List<ToolExecutionRequest> calls = TextToolCalls.parse(
                "readFile<|content_invoke_tool_json|>{\"name\":\"readFile\",\"arguments\":\"{\\\"path\\\":\\\"a.txt\\\"}\"} and "
                        + "listFiles<|content_invoke_tool_json|>{\"name\":\"listFiles\",\"arguments\":{\"path\":\"src\"}}", Set.of("readFile", "listFiles"));

        assertEquals(List.of("readFile", "listFiles"), calls.stream().map(ToolExecutionRequest::name).toList());
        assertEquals("{\"path\":\"a.txt\"}", calls.get(0).arguments());
        assertEquals("{\"path\":\"src\"}", calls.get(1).arguments());
    }
}
