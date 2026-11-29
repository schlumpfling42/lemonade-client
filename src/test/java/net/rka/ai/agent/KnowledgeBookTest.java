package net.rka.ai.agent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What the client knows that the model does not: recipes selected by the goal, lessons from failures, and the checks for a new project. */
class KnowledgeBookTest {

    @TempDir
    Path dir;

    private KnowledgeBook book() {
        return KnowledgeBook.load(dir.resolve("recipes"), dir.resolve("lessons.json"));
    }

    @Test
    void theSpringBootRecipeComesWithAGoalAboutASpringBootProjectAndNotWithOthers() {
        String text = book().forGoal("Create a new Spring Boot project called spring-boot-test in C:\\Data\\Projects with a GET /hello endpoint", 2_500);

        assertTrue(text.startsWith("### spring-boot-new"), text);
        assertTrue(text.contains("start.spring.io") && text.contains("gradlew.bat") && text.contains("type=gradle-project"), text);
        assertEquals("", book().forGoal("Fix the bug in Counter.increment", 2_500));
        assertEquals("", book().forGoal("", 2_500));
    }

    @Test
    void aKeywordMatchesWholeWordsAndIgnoresCaseAndSeparators() {
        assertFalse(book().forGoal("create a SPRING-BOOT app", 2_500).isEmpty());
        assertFalse(book().forGoal("please create Spring.Boot service", 2_500).isEmpty());
        assertEquals("", book().forGoal("create a springbooting thing", 2_500));
    }

    @Test
    void theRecipeIsCutToTheBudget() {
        String text = book().forGoal("a new spring boot project with JPA", 300);

        assertTrue(text.length() < 340, text.length() + "");
        assertTrue(text.endsWith("[... cut ...]"), text);
    }

    @Test
    void aRecipeOfTheUserIsAddedAndOneWithTheSameNameReplacesTheBuiltIn() throws Exception {
        Files.createDirectories(dir.resolve("recipes"));
        Files.writeString(dir.resolve("recipes").resolve("react-new.md"), "---\nkeywords: new react app, vite\n---\nUse npm create vite@latest NAME -- --template react-ts.");
        Files.writeString(dir.resolve("recipes").resolve("spring-boot-new.md"), "---\nkeywords: spring boot\n---\nMine.");

        assertTrue(book().forGoal("create a new React app", 2_500).contains("npm create vite"));
        Files.writeString(dir.resolve("recipes").resolve("spring-boot-new.md"), "---\nkeywords: spring boot service\n---\nMine.");
        String spring = book().forGoal("a spring boot service", 2_500);
        assertTrue(spring.contains("Mine.") && !spring.contains("start.spring.io"), spring);
    }

    @Test
    void everyWordingOfTheCreateAProjectGoalSeenInTheRunsStillGetsTheNewProjectRecipe() {
        // The goals the analysis wrote from "Create a new Spring Boot project called spring-boot-test ..." in the runs that built the project
        for (String goal : List.of(
                "Create a new Spring Boot project called spring-boot-test in C:\\Data\\Projects\\spring-boot-test. Use Maven and Java, with Spring Web, a GET /hello endpoint that returns the text Hello, and one JUnit test for that endpoint. Make sure it builds and the test passes.",
                "Create a new Spring Boot Maven project named spring-boot-test at C:\\Data\\Projects\\spring-boot-test with Java, Spring Web, a GET /hello endpoint returning \"Hello\", and one JUnit test for that endpoint; ensure it builds and the test passes",
                "Create a new Spring Boot project called spring-boot-test in C:\\Data\\Projects\\spring-boot-test using Gradle and Java, with Spring Web, a GET /hello endpoint that returns the text Hello, and one JUnit test",
                "Create a new Spring Boot project called spring-boot-test in the folder spring-boot-test. Use Gradle and Java, with Spring Web, a GET /hello endpoint that returns the text Hello, and one JUnit test for that endpoint.")) {
            String text = book().forGoal(goal, 7_500);
            assertTrue(text.contains("### spring-boot-new") && text.contains("start.spring.io"), goal + " -> " + text);
            assertFalse(text.contains("### spring-boot-jpa"), "no JPA was asked for: " + goal);
        }
    }

    @Test
    void aFeatureInAnExistingProjectGetsTheJpaRecipeAndNotTheNewProjectOne() {
        String feature = book().forGoal("Add a Book feature to this Spring Boot 4.2.0 Gradle project: a Book entity, a JPA repository, a service and a REST controller", 7_500);

        assertTrue(feature.startsWith("### spring-boot-jpa"), feature);
        assertTrue(feature.contains("spring-boot-starter-data-jpa") && feature.contains("do NOT use ObjectMapper"), feature);
        assertFalse(feature.contains("start.spring.io"), "adding to a project is not creating one");
        assertFalse(feature.contains("[... cut ...]"), "the recipe fits its budget (" + feature.length() + " characters)");
        // a new project with JPA gets both, in front of the budget
        String both = book().forGoal("Create a new Spring Boot project with JPA and a Book entity", 7_500);
        assertTrue(both.contains("### spring-boot-new") && both.contains("### spring-boot-jpa") && !both.contains("[... cut ...]"), both.length() + " characters");
    }

    private Path project(String name, String buildGradle) throws Exception {
        Path folder = dir.resolve(name);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("build.gradle"), buildGradle);
        return folder;
    }

    private static List<String> ids(List<KnowledgeBook.Recipe> recipes) {
        return recipes.stream().map(KnowledgeBook.Recipe::id).toList();
    }

    @Test
    void aFeatureInAReactiveProjectGetsTheReactiveKnowHowWithoutTheGoalSayingReactive() throws Exception {
        Path reactive = project("rx", "dependencies {\n implementation 'org.springframework.boot:spring-boot-starter-data-r2dbc'\n"
                + " implementation 'org.springframework.boot:spring-boot-starter-webflux'\n runtimeOnly 'io.r2dbc:r2dbc-h2'\n}\n");
        String goal = "Add a search by author: GET /books?author=NAME, with a repository query, a service method and a test";

        List<String> chosen = ids(book().matching(goal, reactive));
        assertTrue(chosen.containsAll(List.of("spring-webflux", "spring-boot-r2dbc")), chosen.toString());
        assertFalse(chosen.contains("spring-mvc") || chosen.contains("spring-boot-jpa"), "the servlet and JPA know-how is ruled out: " + chosen);
        assertEquals("reactor.core.publisher.Mono", book().knownTypes(goal, reactive).get("Mono"));
        assertEquals("org.springframework.data.annotation.Id", book().knownTypes(goal, reactive).get("Id"));
        // even when the goal says "JPA repository" out of habit, a WebFlux project does not get the servlet test know-how
        assertFalse(ids(book().matching("Add a JPA repository for books", reactive)).contains("spring-mvc"));
    }

    @Test
    void aFeatureInAServletProjectGetsTheMvcAndJpaKnowHowAndNotTheReactiveOne() throws Exception {
        Path mvc = project("mvc", "dependencies {\n implementation 'org.springframework.boot:spring-boot-starter-data-jpa'\n"
                + " implementation 'org.springframework.boot:spring-boot-starter-webmvc'\n runtimeOnly 'com.h2database:h2'\n}\n");
        List<String> chosen = ids(book().matching("Add a search by author to the books", mvc));

        assertTrue(chosen.containsAll(List.of("spring-mvc", "spring-boot-jpa")), chosen.toString());
        assertFalse(chosen.contains("spring-webflux") || chosen.contains("spring-boot-r2dbc"), chosen.toString());
        assertEquals("jakarta.persistence.Id", book().knownTypes("Add a search", mvc).get("Id"));
        // a project of another kind gets none of it
        Path node = dir.resolve("web");
        Files.createDirectories(node);
        Files.writeString(node.resolve("package.json"), "{\"dependencies\":{\"express\":\"4\"}}");
        assertEquals(List.of(), ids(book().matching("Add a search by author endpoint", node)));
    }

    @Test
    void aNewReactiveProjectGetsTheCreationAndTheWebFluxKnowHowAndAServletOneGetsMvc() {
        String reactive = "Create a new Spring Boot project called rx-test in C:\\Data\\Projects\\rx-test. Use Gradle and Java, with Spring WebFlux (reactive),"
                + " a GET /hello endpoint that returns the text Hello as a Mono, and one JUnit test for that endpoint.";
        List<String> chosen = ids(book().matching(reactive, null));
        assertEquals(List.of("spring-boot-new", "spring-webflux"), chosen.stream().sorted().toList());
        String text = book().forGoal(reactive, 7_500);
        assertTrue(text.contains("WebFluxTest") && !text.contains("MockMvc mockMvc") && !text.contains("[... cut ...]"), text);

        List<String> servlet = ids(book().matching("Create a new Spring Boot project called a in b. Use Gradle and Java, with Spring Web, a GET /hello endpoint", null));
        assertEquals(List.of("spring-boot-new", "spring-mvc"), servlet.stream().sorted().toList());
    }

    @Test
    void theBuildFileOfAFolderOfProjectsIsReadOnlyForTheProjectTheGoalNames() throws Exception {
        project("rx-test", "implementation 'org.springframework.boot:spring-boot-starter-webflux'");
        project("other", "implementation 'org.springframework.boot:spring-boot-starter-data-jpa'");

        String text = KnowledgeBook.buildText(dir, "Add a search to the rx-test project");
        assertTrue(text.contains("webflux") && !text.contains("data-jpa"), text);
        assertEquals("", KnowledgeBook.buildText(dir, "Add a search"));
    }

    @Test
    void aFileWithoutAHeaderOrKeywordsIsNotARecipe() {
        assertTrue(KnowledgeBook.parse("x", "just text").isEmpty());
        assertTrue(KnowledgeBook.parse("x", "---\ntitle: a\n---\nbody").isEmpty());
        assertTrue(KnowledgeBook.parse("x", "---\nkeywords: a\n---\n").isEmpty());
        assertEquals(List.of("a b", "c"), KnowledgeBook.parse("x", "---\nkeywords: A-B, C\n---\nbody").orElseThrow().keywords());
    }

    @Test
    void aLessonIsKeptOnceAndComesBackForAGoalThatSharesItsWords() {
        KnowledgeBook book = book();
        book.learn("Create a Spring Boot project with Maven", "A setup command failed: Invoke-WebRequest dlcdn.apache.org -> exit code 1.");
        book.learn("Create a Spring Boot project with Maven", "A setup command failed: Invoke-WebRequest dlcdn.apache.org -> exit code 1.");

        assertEquals(1, book().readLessons().size());
        String again = book().forGoal("Set up a Spring Boot project using Maven and Java", 2_500);
        assertTrue(again.contains("What failed before") && again.contains("dlcdn.apache.org"), again);
        assertFalse(book().forGoal("Change the colour of the title in style.css", 2_500).contains("dlcdn"));
    }

    @Test
    void aCommandTheClientRefusedIsNoLessonAndACommandThatWorkedLaterForgetsItsFailure() throws Exception {
        String goal = "Create a new Spring Boot project called spring-boot-test with WebFlux";
        String refused = KnowledgeBook.setupLesson("`tar.exe -xf a.zip -C a`", "Error: The command writes text or bytes to tar.exe, a binary file");
        String failed = KnowledgeBook.setupLesson("`Expand-Archive -Path a.zip -DestinationPath a`", "exit code: 0 --- stderr --- Cannot find an overload");
        String flaky = KnowledgeBook.setupLesson("`curl.exe -sSL https://start.spring.io/starter.zip -o a.zip`", "exit code: 56");
        KnowledgeBook book = book();
        book.learn(goal, refused);
        book.learn(goal, failed);
        book.learn(goal, flaky);
        assertEquals(List.of(failed, flaky), book.readLessons().stream().map(KnowledgeBook.Lesson::text).toList(), "the refusal is about the client");

        book.worked("`curl.exe -sSL https://start.spring.io/starter.zip -o a.zip`");
        assertEquals(List.of(failed), book().readLessons().stream().map(KnowledgeBook.Lesson::text).toList());

        // a refusal learned by an older version is not shown either
        java.nio.file.Files.writeString(dir.resolve("lessons.json"), "[{\"keywords\":[\"spring\",\"boot\"],\"text\":" + new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(refused) + ",\"at\":\"2026-11-28\"}]");
        assertTrue(book().readLessons().isEmpty());
    }

    @Test
    void theEditsGetNeitherTheLessonsNorHowAProjectIsMade() {
        String goal = "Create a new Spring Boot project called spring-boot-test in C:\\Data\\Projects\\spring-boot-test with Spring WebFlux (reactive) and a GET /hello endpoint";
        KnowledgeBook book = book();
        book.learn(goal, KnowledgeBook.setupLesson("`Expand-Archive -Path a.zip -DestinationPath a`", "exit code: 0 --- stderr --- Cannot find an overload"));

        String plan = book.forJob(goal, null, 7_500, KnowledgeBook.Steps.PLAN);
        String work = book.forJob(goal, null, 7_500, KnowledgeBook.Steps.WORK);

        assertTrue(plan.contains("What failed before") && plan.contains("### spring-boot-new") && plan.contains("### spring-webflux"), plan);
        assertFalse(work.contains("What failed before") || work.contains("### spring-boot-new"), work);
        assertTrue(work.contains("### spring-webflux"), work);
    }

    @Test
    void aGoalWithTooFewWordsLearnsNothingAndOnlyTheLatestLessonsAreKept() {
        KnowledgeBook book = book();
        book.learn("ok", "x");
        book.learn("the and for", "nothing significant");
        assertEquals(0, book.readLessons().size());

        for (int i = 0; i < KnowledgeBook.MAX_LESSONS + 5; i++) book.learn("Deploy the gateway service", "lesson " + i);
        assertEquals(KnowledgeBook.MAX_LESSONS, book.readLessons().size());
        assertEquals("lesson " + (KnowledgeBook.MAX_LESSONS + 4), book.readLessons().getLast().text());
    }

    @Test
    void thePlanInstructionsAboutExistingCodeAreLeftOutForNewFilesAndTheMarkersNeverReachTheModel() throws Exception {
        String prompt = "Plan.\n- keep this\n[[existing]]- patch: a few lines\n- replace: a section[[/existing]]\n- and this\n[[existing]]- imports[[/existing]]\n- last\n";

        assertEquals("Plan.\n- keep this\n- and this\n- last\n", CodingGraph.planInstructions(prompt, false));
        String withCode = CodingGraph.planInstructions(prompt, true);
        assertTrue(withCode.contains("- patch: a few lines") && withCode.contains("- imports") && !withCode.contains("[["), withCode);
        // the real plan prompt: much shorter without them, and the same text with them
        String plan = new String(KnowledgeBookTest.class.getResourceAsStream("/net/rka/ai/agent/skills/coding.json").readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(plan.contains("[[existing]]") && plan.contains("[[/existing]]"));
    }

    @Test
    void aNewProjectIsToldFromAGoalThatNamesAnExistingOne() {
        assertTrue(CodingGraph.looksLikeNewProject("Create a new Spring Boot project called demo in C:\\Data\\Projects\\demo."));
        assertTrue(CodingGraph.looksLikeNewProject("Set up a fresh Node app for the dashboard"));
        assertTrue(CodingGraph.looksLikeNewProject("I need a new project for the API"));
        assertFalse(CodingGraph.looksLikeNewProject("Add a new method to the existing project"));
        assertFalse(CodingGraph.looksLikeNewProject("Add a button to the dialog"));
        assertFalse(CodingGraph.looksLikeNewProject("Fix the project's build"));
        assertFalse(CodingGraph.looksLikeNewProject(null));
    }

    @Test
    void theSkillsBranchThatSkipsTheRoadmapForANewProjectAgreesWithTheJobsOwnRule() throws Exception {
        // The reactive creation run: the roadmap split "create a WebFlux project with /hello and a test" into steps, and the first step,
        // done without a plan, downloaded the project its own way. A new project is one plan: the branch "fresh" goes past the roadmap.
        com.fasterxml.jackson.databind.JsonNode skill = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                KnowledgeBookTest.class.getResourceAsStream("/net/rka/ai/agent/skills/coding.json"));
        String pattern = null;
        for (com.fasterxml.jackson.databind.JsonNode node : skill.path("nodes")) {
            if (node.path("id").asText().equals("fresh")) pattern = node.path("cases").get(0).path("when").path("matches").asText();
        }
        java.util.regex.Pattern fresh = java.util.regex.Pattern.compile(pattern);
        for (String goal : List.of(
                "Create a new Spring Boot project called demo in C:\\Data\\Projects\\demo.",
                "Create a new Spring Boot project called spring-boot-test in C:\\Data\\Projects\\spring-boot-test using Gradle and Java with Spring WebFlux (reactive),"
                        + " a GET /hello endpoint returning the text Hello as a Mono, and one JUnit test for that endpoint; make sure it builds and the test passes.",
                "Set up a fresh Node app for the dashboard", "I need a new project for the API",
                "Add a new method to the existing project", "Add a button to the dialog", "Fix the project's build",
                "Add a Book feature to this Spring Boot project: a Book entity, a reactive repository, a service and a REST controller")) {
            assertEquals(CodingGraph.looksLikeNewProject(goal), fresh.matcher(goal).find(), goal);
        }
    }
}
