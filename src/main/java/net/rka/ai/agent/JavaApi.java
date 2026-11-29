package net.rka.ai.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The API of a Java source file in a few lines: its type declaration, its constructors and its methods that are not private, as one line each
 * without annotations and bodies ({@code Optional<Book> findById(Long id)}). Why: a job writes the files of a feature one call at a time, and the
 * controller, written after the service, called {@code service.list()} and {@code service.save(book)} on a service that had {@code findAll()} and
 * {@code create(book)}: the build failed three times and the job rolled everything back. The plan's intents said what a file is for, not what it
 * is called; with these lines in front of the next edit, it uses the names that exist.
 * <p>
 * Line based and meant for ordinary formatting (members one level in, one declaration per line): a declaration spread over several lines is left
 * out, which loses a hint, never produces a wrong one.
 */
final class JavaApi {

    /** The most lines of one file. */
    static final int MAX_LINES = 30;

    private static final Pattern TYPE = Pattern.compile(
            "^(?:public\\s+|protected\\s+)?(?:(?:static|final|abstract|sealed|non-sealed)\\s+)*(class|interface|record|enum)\\s+(\\w+)([^{]*)\\{?\\s*$");
    private static final Pattern METHOD = Pattern.compile(
            "^(?:(?:public|protected|static|final|abstract|default|synchronized)\\s+)*(?:<[^>]+>\\s+)?([\\w.<>\\[\\],?]+(?:\\s+[\\w.<>\\[\\],?]+)*?)\\s+(\\w+)\\s*\\(([^)]*)\\)\\s*(?:throws\\s+[\\w., ]+)?\\s*[{;]\\s*$");
    private static final java.util.Set<String> NOT_A_TYPE = java.util.Set.of("return", "new", "throw", "else", "case", "assert", "yield");

    private JavaApi() {
    }

    /** The API lines of {@code source}, at most {@link #MAX_LINES}; empty for a file with no type or one that is not Java. */
    static List<String> of(String source) {
        List<String> lines = new ArrayList<>();
        String typeName = null;
        for (String raw : source.replace("\r\n", "\n").split("\n")) {
            if (lines.size() >= MAX_LINES) break;
            String line = raw.stripTrailing();
            if (line.isBlank() || line.stripLeading().startsWith("@") || line.stripLeading().startsWith("//") || line.stripLeading().startsWith("*")) continue;
            boolean topLevel = !line.startsWith(" ") && !line.startsWith("\t");
            if (topLevel) {
                Matcher type = TYPE.matcher(line);
                if (type.matches() && typeName == null) {
                    typeName = type.group(2);
                    lines.add((line.replaceAll("\\s*\\{\\s*$", "")).strip());
                }
                continue;
            }
            if (typeName == null || !oneLevelIn(line)) continue;
            String member = line.strip();
            if (member.startsWith("private ")) continue;
            Matcher constructor = Pattern.compile("^(?:(?:public|protected)\\s+)?" + Pattern.quote(typeName) + "\\s*\\(([^)]*)\\)\\s*(?:throws\\s+[\\w., ]+)?\\s*\\{\\s*$").matcher(member);
            if (constructor.matches()) {
                lines.add(typeName + "(" + constructor.group(1).strip() + ")");
                continue;
            }
            Matcher method = METHOD.matcher(member);
            if (method.matches() && !NOT_A_TYPE.contains(method.group(1).split("\\s+")[0])) {
                lines.add(member.replaceAll("\\s*[{;]\\s*$", "").replaceFirst("^(?:(?:public|protected|final|abstract|default|synchronized)\\s+)+", ""));
            }
        }
        return lines;
    }

    /** Members are indented by one level (four spaces or a tab), their bodies by more. */
    private static boolean oneLevelIn(String line) {
        if (line.startsWith("\t")) return !line.startsWith("\t\t") && !line.startsWith("\t ");
        return line.startsWith("    ") && !line.startsWith("     ") && !line.startsWith("   \t");
    }
}
