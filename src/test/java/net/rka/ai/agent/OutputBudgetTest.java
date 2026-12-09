package net.rka.ai.agent;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import net.rka.ai.agent.CodingPlan.Action;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The limit of a call that writes code follows the code it writes; such a call, and only it, asks for one call. */
class OutputBudgetTest {

    @Test
    void theLimitGrowsWithTheSectionThatIsReplacedBetweenAFloorAndTheModelsLimit() {
        int small = OutputBudget.tokens(OutputBudget.expectedChars(Action.REPLACE, 120), 8_192);
        int testMethod = OutputBudget.tokens(OutputBudget.expectedChars(Action.REPLACE, 1_800), 8_192); // 40 lines
        int huge = OutputBudget.tokens(OutputBudget.expectedChars(Action.REPLACE, 40_000), 8_192);

        assertEquals(OutputBudget.MIN_TOKENS, small);
        assertTrue(testMethod > 1_500 && testMethod < 2_500, "a 40-line test fits, which 1,500 tokens did not: " + testMethod);
        assertEquals(8_192, huge, "never above the model's own limit");
    }

    @Test
    void aNewFileGetsMoreRoomThanANewPartAndADeleteNeedsNoCode() {
        assertTrue(OutputBudget.tokens(OutputBudget.expectedChars(Action.CREATE, 0), 8_192)
                > OutputBudget.tokens(OutputBudget.expectedChars(Action.ADD, 0), 8_192));
        assertEquals(0, OutputBudget.expectedChars(Action.DELETE, 500));
        assertEquals(OutputBudget.NEW_PART_CHARS, OutputBudget.expectedChars(Action.REPLACE, 0), "a section that was not read counts as a part");
    }

    @Test
    void aSingleCallTurnsParallelCallsOffAndKeepsTheEffort() {
        OpenAiChatRequestParameters one = SingleCall.parameters(Effort.parameters("low", true));

        assertEquals(Boolean.FALSE, one.parallelToolCalls());
        assertEquals(Map.of("reasoning_effort", "low"), one.customParameters().get("chat_template_kwargs"));
        assertEquals("low", SingleCall.parameters(Effort.parameters("low", false)).reasoningEffort(), "the OpenAI field is kept too");
        assertEquals(Boolean.FALSE, SingleCall.parameters(null).parallelToolCalls());

        // the request keeps it when its own fields (tools, limit) are set as well
        ChatRequest request = ChatRequest.builder().messages(UserMessage.from("x")).parameters(one)
                .toolSpecifications(EditFunction.spec()).maxOutputTokens(2_000).build();
        assertEquals(Boolean.FALSE, assertInstanceOf(OpenAiChatRequestParameters.class, request.parameters()).parallelToolCalls());
        assertEquals(2_000, request.maxOutputTokens());
    }
}
