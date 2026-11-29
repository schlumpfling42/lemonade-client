package net.rka.ai.agent;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Why tests failed, from the JUnit XML reports a JVM build writes ({@code build/test-results} for Gradle, {@code target/surefire-reports}
 * and {@code failsafe-reports} for Maven): the build's console says only {@code java.lang.AssertionError at BookControllerTest.java:29},
 * and a repair that sees no more guesses. The reports have the message ({@code Status expected:<200 OK> but was:<500>}) and the
 * application's log of that test, which names the cause ({@code Table "book" not found}).
 * <p>
 * Each failure becomes one line {@code path:line: message; the log says: ...} with the test file's path, so the build-error parser
 * ({@link BuildErrors}) ties it to the test method like a compile error. Any framework whose build writes JUnit XML is read the same way.
 */
final class TestReports {

    static final String HEADING = "Test failures (from the test reports):";
    private static final List<String> REPORT_DIRS = List.of("build/test-results", "target/surefire-reports", "target/failsafe-reports");
    private static final int MAX_FAILURES = 4;
    private static final int MAX_MESSAGE = 400;
    private static final int MAX_LOG_LINES = 3;
    private static final Pattern FRAME = Pattern.compile("at [\\w.$]+\\((\\w+\\.\\w+):(\\d+)\\)");
    private static final Pattern LOG_CAUSE = Pattern.compile("(?:Caused by: |ERROR |Exception: |\\w+(?:Exception|Error): )");

    private TestReports() {
    }

    /**
     * The failures of the reports written since {@code sinceMillis} below {@code dir}, as lines for the repair; "" when there is none
     * (no report, a build that failed before the tests ran, or every test passed).
     */
    static String failures(Path dir, Path folder, long sinceMillis) {
        List<String> lines = new ArrayList<>();
        for (Path report : reports(dir, sinceMillis)) {
            if (lines.size() >= MAX_FAILURES) break;
            lines.addAll(read(report, dir, folder, MAX_FAILURES - lines.size()));
        }
        return lines.isEmpty() ? "" : HEADING + "\n" + String.join("\n", lines);
    }

    private static List<Path> reports(Path dir, long sinceMillis) {
        List<Path> found = new ArrayList<>();
        for (String name : REPORT_DIRS) {
            Path reports = dir.resolve(name);
            if (!Files.isDirectory(reports)) continue;
            try (Stream<Path> walk = Files.walk(reports, 4)) {
                walk.filter(p -> p.getFileName().toString().startsWith("TEST-") && p.toString().endsWith(".xml"))
                        .filter(p -> modified(p) >= sinceMillis - 2_000) // a report of an earlier run is not about these changes
                        .sorted().forEach(found::add);
            } catch (IOException | RuntimeException e) {
                // an unreadable folder of reports: the console is all there is
            }
        }
        return found;
    }

    private static long modified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }

    private static List<String> read(Path report, Path dir, Path folder, int max) {
        List<String> lines = new ArrayList<>();
        try {
            Document xml = parser().parse(report.toFile());
            String log = text(xml.getDocumentElement(), "system-out") + "\n" + text(xml.getDocumentElement(), "system-err");
            NodeList cases = xml.getElementsByTagName("testcase");
            for (int i = 0; i < cases.getLength() && lines.size() < max; i++) {
                Element testcase = (Element) cases.item(i);
                Optional<Element> problem = child(testcase, "failure").or(() -> child(testcase, "error"));
                if (problem.isEmpty()) continue;
                lines.add(line(testcase, problem.get(), log, dir, folder));
            }
        } catch (Exception e) {
            // a report that is not XML (a build that died while writing it): left out
        }
        return lines;
    }

    private static String line(Element testcase, Element problem, String log, Path dir, Path folder) {
        String className = testcase.getAttribute("classname");
        String simple = className.substring(className.lastIndexOf('.') + 1);
        String message = problem.getAttribute("message");
        if (message.isBlank()) message = problem.getAttribute("type");
        message = oneLine(message, MAX_MESSAGE);
        // The place: the frame of the test class in the stack trace, as a path the build-error parser can tie to the test method
        String where = simple + "." + testcase.getAttribute("name");
        Matcher frame = FRAME.matcher(problem.getTextContent());
        while (frame.find()) {
            if (frame.group(1).equals(simple + ".java")) {
                where = sourcePath(dir, folder, className).map(p -> p + ":" + frame.group(2)).orElse(frame.group(1) + ":" + frame.group(2));
                break;
            }
        }
        StringBuilder out = new StringBuilder("- " + where + ": " + simple + "." + testcase.getAttribute("name") + " failed: " + message);
        List<String> causes = causes(log + "\n" + problem.getTextContent());
        if (!causes.isEmpty()) out.append("; the log says: ").append(String.join(" | ", causes));
        return out.toString();
    }

    /** The test class's source file relative to the trusted folder (src/test/java/com/example/AppTest.java), when it is there. */
    private static Optional<String> sourcePath(Path dir, Path folder, String className) {
        String relative = className.replace('.', '/') + ".java";
        for (String root : List.of("src/test/java", "src/test/kotlin", "src/integrationTest/java", "src/it/java")) {
            Path file = dir.resolve(root).resolve(relative);
            if (Files.isRegularFile(file)) {
                try {
                    return Optional.of(folder.toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize()).toString().replace('\\', '/'));
                } catch (IllegalArgumentException e) {
                    return Optional.of(file.toString());
                }
            }
        }
        return Optional.empty();
    }

    /** The lines of the log that say what went wrong: an error logged, an exception, its cause; at most three, each once. */
    static List<String> causes(String log) {
        Set<String> found = new LinkedHashSet<>();
        for (String raw : log.split("\\R")) {
            String line = raw.strip();
            if (line.startsWith("at ") || !LOG_CAUSE.matcher(line).find()) continue;
            if (line.contains("AssertionError") || line.contains("AssertionFailedError")) continue; // the message says that already
            found.add(oneLine(line.replaceFirst("^\\S+\\s+ERROR\\s+\\d+\\s+---\\s+\\[[^]]*]\\s+\\[[^]]*]\\s+", "ERROR "), 300));
            if (found.size() >= MAX_LOG_LINES) break;
        }
        return new ArrayList<>(found);
    }

    private static DocumentBuilder parser() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); // a report is data: no DTD, no entities
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setExpandEntityReferences(false);
        return factory.newDocumentBuilder();
    }

    private static Optional<Element> child(Element parent, String name) {
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element element && element.getTagName().equals(name)) return Optional.of(element);
        }
        return Optional.empty();
    }

    private static String text(Element root, String name) {
        NodeList nodes = root.getElementsByTagName(name);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nodes.getLength(); i++) out.append(nodes.item(i).getTextContent()).append('\n');
        return out.toString();
    }

    private static String oneLine(String text, int max) {
        String line = text.replaceAll("\\s+", " ").strip();
        return line.length() <= max ? line : line.substring(0, max) + "…";
    }
}
