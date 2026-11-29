package net.rka.ai.agent.skills;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The built-in {{goal}}: the call's arguments as text. */
class GoalVariableTest {

    private static final ToolExecutionRequest CALL = ToolExecutionRequest.builder().id("1").name("skill-coding").arguments("{}").build();

    @Test
    void oneTextArgumentIsTheGoalItselfAndSeveralAreOneLineEach() {
        // "Coding goal: goal: Add a Book feature" was what the roadmap read
        assertEquals("Add a Book feature", GenericKinds.goal(CALL, Map.of("goal", "Add a Book feature")));

        Map<String, Object> two = new LinkedHashMap<>();
        two.put("goal", "Add a Book feature");
        two.put("since", "yesterday");
        assertEquals("goal: Add a Book feature\nsince: yesterday", GenericKinds.goal(CALL, two));
        assertEquals("", GenericKinds.goal(CALL, Map.of()));
    }
}
