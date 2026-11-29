package net.rka.ai.agent;

import net.rka.ai.agent.CodingPlan.Action;

/**
 * The output limit of a call that writes code, set before the call from the code it will write: a repair of a three-line method
 * gets a small limit, a test class of 120 lines a large one. A fixed limit was wrong both ways: 1,500 tokens cut a repair of a
 * 40-line test, and 2,500 let a repair that wrote its call again and again run 167 s for a fix that was whole after a third of
 * them (that runaway is now ended by the server, {@link SingleCall}; the limit only bounds a model that keeps thinking).
 * <p>
 * The limit is the thinking (at the low effort these steps run at) plus the code: the section that is replaced, which may grow by
 * half, or a typical size for a new file or a new part. When an answer is still cut off with no whole call, it is sent once more
 * with twice the limit ({@link ContextFittingChatModel}): the estimate was short, and the half call it wrote shows that.
 */
final class OutputBudget {

    /** What a low-effort edit or repair thinks before it writes (a repair's whole answer was 1,272 tokens in the median). */
    static final int THINKING_TOKENS = 1_000;
    /** Code in the JSON arguments of a call (escaped quotes, tabs and line ends): about three characters a token. */
    static final double CHARS_PER_TOKEN = 3.0;
    /** A replaced section may come back longer. */
    static final double GROWTH = 1.5;
    /** A new file, when nothing tells its size: a controller, a service or a test class of about 150 lines. */
    static final int NEW_FILE_CHARS = 6_000;
    /** A new part of a class (a method, a field with its comment) or statements put into a method. */
    static final int NEW_PART_CHARS = 2_500;
    /** No call that writes code gets less. */
    static final int MIN_TOKENS = 1_500;

    private OutputBudget() {
    }

    /** The characters a change is expected to write, given the length of the section it replaces (0 when it has none or it is not read). */
    static int expectedChars(Action action, int sectionChars) {
        return switch (action) {
            case DELETE, PATCH -> 0;
            case CREATE -> NEW_FILE_CHARS;
            case REPLACE -> sectionChars > 0 ? sectionChars : NEW_PART_CHARS;
            case ADD, BEFORE, AFTER, START, END -> NEW_PART_CHARS;
        };
    }

    /** The limit for a call that writes about this many characters, at most {@code ceiling} (the model's own limit). */
    static int tokens(int expectedChars, int ceiling) {
        int code = (int) Math.ceil(expectedChars * GROWTH / CHARS_PER_TOKEN);
        return Math.min(ceiling, Math.max(MIN_TOKENS, THINKING_TOKENS + code));
    }
}
