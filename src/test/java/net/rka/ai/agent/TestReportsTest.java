package net.rka.ai.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Why tests failed, read from the JUnit XML reports, for a repair that the build's console tells only "AssertionError at X.java:29". */
class TestReportsTest {

    @TempDir
    Path folder;

    // As Gradle wrote it for the reactive Book test whose table name was quoted (shortened)
    private static final String REPORT = """
            <?xml version="1.0" encoding="UTF-8"?>
            <testsuite name="com.example.rx.BookControllerIntegrationTest" tests="2" failures="1" errors="0">
              <testcase name="createThenListAndSearch()" classname="com.example.rx.BookControllerIntegrationTest" time="3.7">
                <failure message="java.lang.AssertionError: Status expected:&lt;200 OK&gt; but was:&lt;500 INTERNAL_SERVER_ERROR&gt;" type="java.lang.AssertionError">java.lang.AssertionError: Status expected:&lt;200 OK&gt; but was:&lt;500 INTERNAL_SERVER_ERROR&gt;
            	at org.springframework.test.util.AssertionErrors.fail(AssertionErrors.java:62)
            	at org.springframework.test.web.support.AbstractStatusAssertions.isOk(AbstractStatusAssertions.java:91)
            	at com.example.rx.BookControllerIntegrationTest.createThenListAndSearch(BookControllerIntegrationTest.java:21)
            </failure>
              </testcase>
              <testcase name="contextLoads()" classname="com.example.rx.BookControllerIntegrationTest" time="0.1"/>
              <system-out><![CDATA[2026-11-28T13:48:24.655-08:00  INFO 33328 --- [rx] [    Test worker] c.e.rx.BookControllerIntegrationTest     : Starting
            2026-11-28T13:48:27.646-08:00 ERROR 33328 --- [rx] [     parallel-2] b.w.a.e.AbstractErrorWebExceptionHandler : [399c7c1d]  500 Server Error for HTTP POST "/books"
            org.springframework.r2dbc.BadSqlGrammarException: executeMany; bad SQL grammar [INSERT INTO "book" ("TITLE", "AUTHOR") VALUES ($1, $2)]
            Caused by: io.r2dbc.spi.R2dbcBadGrammarException: [42103] [42S03] Table "book" not found (candidates are: "BOOK"); SQL statement:
            	at io.r2dbc.h2.H2Statement.execute(H2Statement.java:10)
            ]]></system-out>
            </testsuite>
            """;

    private Path project() throws Exception {
        Path project = folder.resolve("rx");
        Path source = project.resolve("src/test/java/com/example/rx/BookControllerIntegrationTest.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "class BookControllerIntegrationTest {}\n");
        Path report = project.resolve("build/test-results/test/TEST-com.example.rx.BookControllerIntegrationTest.xml");
        Files.createDirectories(report.getParent());
        Files.writeString(report, REPORT);
        return project;
    }

    @Test
    void aFailedTestIsGivenWithItsMessageTheLogsCauseAndTheLineOfTheTestFile() throws Exception {
        Path project = project();

        String text = TestReports.failures(project, folder, System.currentTimeMillis() - 60_000);

        assertTrue(text.startsWith(TestReports.HEADING), text);
        assertTrue(text.contains("rx/src/test/java/com/example/rx/BookControllerIntegrationTest.java:21:"), text);
        assertTrue(text.contains("Status expected:<200 OK> but was:<500 INTERNAL_SERVER_ERROR>"), text);
        assertTrue(text.contains("Table \"book\" not found") && text.contains("BadSqlGrammarException"), text);
        assertEquals(1, text.lines().filter(l -> l.startsWith("- ")).count(), "the passing test is not listed: " + text);
        // the build-error parser ties it to the test method, so the repair gets the message with the section
        List<BuildErrors.Position> positions = BuildErrors.parse(text, folder);
        assertEquals(1, positions.size(), positions.toString());
        assertEquals("rx/src/test/java/com/example/rx/BookControllerIntegrationTest.java", positions.getFirst().file());
        assertEquals(21, positions.getFirst().line());
    }

    @Test
    void aReportOfAnEarlierRunAndAMissingFolderGiveNothing() throws Exception {
        Path project = project();
        Path report = project.resolve("build/test-results/test/TEST-com.example.rx.BookControllerIntegrationTest.xml");
        Files.setLastModifiedTime(report, FileTime.fromMillis(System.currentTimeMillis() - 600_000));

        assertEquals("", TestReports.failures(project, folder, System.currentTimeMillis()));
        assertEquals("", TestReports.failures(folder.resolve("nowhere"), folder, 0));
    }

    @Test
    void theLogLinesThatNameTheCauseAreKeptAndStackFramesAreNot() {
        List<String> causes = TestReports.causes("""
                INFO starting
                java.lang.IllegalStateException: no bean of type BookService
                \tat org.x.Y.z(Y.java:1)
                Caused by: java.lang.ClassNotFoundException: com.example.Missing
                java.lang.AssertionError: expected 1
                """);

        assertEquals(List.of("java.lang.IllegalStateException: no bean of type BookService", "Caused by: java.lang.ClassNotFoundException: com.example.Missing"), causes);
    }
}
