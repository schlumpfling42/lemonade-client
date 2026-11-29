package net.rka.ai.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import net.rka.ai.config.Settings;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What the client knows that a small local model does not, kept apart from the conversation and given to a job only when the goal is
 * about it. Two kinds:
 * <ul>
 *   <li><b>Recipes</b>: curated know-how for a kind of work, as Markdown with a header
 *       {@code ---\nkeywords: new spring boot project, spring initializr\n---}. The built-in ones are in
 *       {@code net/rka/ai/agent/recipes}, yours in {@code ~/chat/recipes} (the same name replaces a built-in). A recipe matches a goal when
 *       one of its keyword phrases is in it, word for word.</li>
 *   <li><b>Lessons</b>: what failed before, written by the client when something fails ("the setup command
 *       {@code Invoke-WebRequest ...dlcdn.apache.org...} failed: ..."), in {@code ~/chat/lessons.json}. A lesson matches a goal that shares
 *       at least two of its significant words (one when it has only one), so the same mistake is not planned again.</li>
 * </ul>
 * Why: the model once planned to install Maven by downloading it from a mirror that failed, because the environment note said "mvn: not
 * installed"; a person knows that Spring Initializr's project carries the Maven wrapper. Every token sent is read at about 90 a second,
 * so only the matching entries go in, at most {@code maxChars}.
 */
public final class KnowledgeBook {

    /** The built-in recipes, by file name in {@code net/rka/ai/agent/recipes}. */
    static final List<String> BUILT_IN = List.of("spring-boot-new", "spring-mvc", "spring-webflux", "spring-boot-jpa", "spring-boot-r2dbc");
    static final int MAX_LESSONS = 100;
    private static final int MAX_RECIPES = 3;
    private static final int MAX_LESSONS_SHOWN = 3;
    private static final Set<String> STOP = Set.of("with", "that", "this", "from", "into", "have", "will", "make", "sure", "then", "also",
            "should", "would", "could", "there", "their", "them", "than", "when", "what", "which", "where", "your", "about", "using", "used",
            "uses", "please", "create", "build", "project", "test", "tests", "and", "the", "for", "new");
    private static final ObjectMapper JSON = new ObjectMapper().enable(com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT);
    private static volatile KnowledgeBook shared;

    /**
     * A recipe: its name, the keyword phrases of a goal that select it, the text of a project's build file that selects it ({@code build:},
     * "spring-boot-starter-webflux": a feature in a reactive project gets the reactive know-how without the goal saying "reactive"), the
     * classes of its framework by qualified name ({@code imports:}, for the imports a change needs: the project's libraries are not on
     * this program's class path), whether only the plan needs it ({@code steps: plan}: how a project is made, which the edits and the
     * repairs, after the setup, have no use for) and its text.
     */
    record Recipe(String id, List<String> keywords, List<String> build, List<String> unless, List<String> imports, boolean planOnly, String text) {
        Recipe(String id, List<String> keywords, String text) {
            this(id, keywords, List.of(), List.of(), List.of(), false, text);
        }
    }

    /** Which steps of a job the know-how is for: the plan (and its revision) gets all of it, the work (edits and repairs) what writes code. */
    public enum Steps { PLAN, WORK }

    /** The build files a project is told by, in the folder itself. */
    static final List<String> BUILD_FILES = List.of("build.gradle", "build.gradle.kts", "pom.xml", "package.json", "pyproject.toml",
            "requirements.txt", "Cargo.toml", "go.mod", "composer.json", "Gemfile");

    /** A lesson: the significant words of the goal it came from, what was learned, and when. */
    record Lesson(List<String> keywords, String text, String at) {
    }

    private final List<Recipe> recipes;
    private final Path lessonsFile;

    KnowledgeBook(List<Recipe> recipes, Path lessonsFile) {
        this.recipes = List.copyOf(recipes);
        this.lessonsFile = lessonsFile;
    }

    /** The book of the application: the built-in recipes, {@code ~/chat/recipes} and {@code ~/chat/lessons.json}. */
    public static KnowledgeBook shared() {
        KnowledgeBook book = shared;
        if (book == null) {
            Path chat = Settings.globalFile().resolveSibling("recipes");
            String lessons = System.getProperty("lemonade.lessons"); // set by the tests: they must not write into the person's file
            book = load(chat, lessons == null ? chat.resolveSibling("lessons.json") : Path.of(lessons));
            shared = book;
        }
        return book;
    }

    /** For tests: the book {@link #shared()} returns (null: load it again from the files). */
    static void useForTests(KnowledgeBook book) {
        shared = book;
    }

    /** The built-in recipes with the ones in {@code userRecipes} (a missing folder is fine), and the lessons file. */
    static KnowledgeBook load(Path userRecipes, Path lessonsFile) {
        Map<String, Recipe> byId = new LinkedHashMap<>();
        for (String name : BUILT_IN) {
            try (InputStream in = KnowledgeBook.class.getResourceAsStream("recipes/" + name + ".md")) {
                if (in != null) parse(name, new String(in.readAllBytes(), StandardCharsets.UTF_8)).ifPresent(r -> byId.put(r.id(), r));
            } catch (IOException e) {
                // a built-in that cannot be read is left out: the job runs without it
            }
        }
        if (Files.isDirectory(userRecipes)) {
            try (Stream<Path> files = Files.list(userRecipes)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".md")).sorted().toList()) {
                    String id = file.getFileName().toString().replaceFirst("\\.md$", "");
                    parse(id, Files.readString(file, StandardCharsets.UTF_8)).ifPresent(r -> byId.put(r.id(), r));
                }
            } catch (IOException e) {
                // an unreadable folder: the built-ins stay
            }
        }
        return new KnowledgeBook(new ArrayList<>(byId.values()), lessonsFile);
    }

    /** A recipe file: a header with {@code keywords:} between two {@code ---} lines, then the text. Empty when it has no keywords. */
    static java.util.Optional<Recipe> parse(String id, String markdown) {
        String text = markdown.replace("\r\n", "\n").strip();
        if (!text.startsWith("---\n")) return java.util.Optional.empty();
        int end = text.indexOf("\n---", 4);
        if (end < 0) return java.util.Optional.empty();
        List<String> keywords = new ArrayList<>();
        List<String> build = new ArrayList<>();
        List<String> unless = new ArrayList<>();
        List<String> imports = new ArrayList<>();
        boolean planOnly = false;
        for (String line : text.substring(4, end).split("\n")) {
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("steps:")) {
                planOnly = lower.substring("steps:".length()).strip().equals("plan");
            } else if (lower.startsWith("keywords:")) {
                for (String phrase : line.substring("keywords:".length()).split(",")) {
                    String normal = normal(phrase);
                    if (!normal.isBlank()) keywords.add(normal);
                }
            } else if (lower.startsWith("build:")) {
                for (String marker : line.substring("build:".length()).split(",")) {
                    if (!marker.isBlank()) build.add(marker.strip().toLowerCase(Locale.ROOT));
                }
            } else if (lower.startsWith("unless:")) {
                for (String marker : line.substring("unless:".length()).split(",")) {
                    if (!marker.isBlank()) unless.add(marker.strip().toLowerCase(Locale.ROOT));
                }
            } else if (lower.startsWith("imports:")) {
                for (String type : line.substring("imports:".length()).split(",")) {
                    if (type.strip().matches("[\\w.]+\\.[A-Z]\\w*")) imports.add(type.strip());
                }
            }
        }
        String body = text.substring(end + 4).strip();
        return (keywords.isEmpty() && build.isEmpty()) || body.isEmpty() ? java.util.Optional.empty()
                : java.util.Optional.of(new Recipe(id, keywords, build, unless, imports, planOnly, body));
    }

    // ---- what a goal gets ----

    /**
     * The know-how for a goal: the recipes whose keywords it contains (best match first, at most two), then the lessons of earlier
     * failures about the same kind of work, cut to {@code maxChars}. "" when nothing matches.
     */
    public String forGoal(String goal, int maxChars) {
        return forJob(goal, null, maxChars);
    }

    /**
     * The know-how for a job: the recipes its goal names or its project's build file shows (see {@link #matching}), then the lessons, cut
     * to {@code maxChars}. "" when nothing matches.
     *
     * @param folder the job's folder (null: the goal alone decides)
     */
    public String forJob(String goal, Path folder, int maxChars) {
        return forJob(goal, folder, maxChars, Steps.PLAN);
    }

    /**
     * The same for some steps of the job: {@link Steps#WORK} (an edit, a repair) gets neither the lessons, which are about the plan's
     * setup commands, nor the recipes marked {@code steps: plan}. An edit of a new WebFlux project once carried both: the creation recipe
     * and three old setup failures, 4,000 characters it had no use for.
     */
    public String forJob(String goal, Path folder, int maxChars, Steps steps) {
        List<Recipe> matching = matching(goal, folder).stream().filter(r -> steps == Steps.PLAN || !r.planOnly()).toList();
        List<Lesson> lessons = steps == Steps.PLAN ? lessonsFor(goal) : List.of();
        if (matching.isEmpty() && lessons.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        // What failed before comes first: it is short and decides things, and a cut at the budget takes the end of a recipe, not a lesson
        if (!lessons.isEmpty()) {
            out.append("### What failed before on this kind of work (do not do it again)\n");
            lessons.forEach(l -> out.append("- ").append(l.text()).append('\n'));
            out.append('\n');
        }
        for (Recipe recipe : matching) out.append("### ").append(recipe.id()).append('\n').append(recipe.text()).append("\n\n");
        String text = out.toString().stripTrailing();
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "\n[... cut ...]";
    }

    /**
     * The classes the matching recipes name ({@code imports:}), by simple name: what a change may use of the job's frameworks. A name two
     * recipes give different classes for is left out (it cannot be told).
     */
    public Map<String, String> knownTypes(String goal, Path folder) {
        Map<String, String> byName = new LinkedHashMap<>();
        Set<String> ambiguous = new LinkedHashSet<>();
        for (Recipe recipe : matching(goal, folder)) {
            for (String qualified : recipe.imports()) {
                String name = qualified.substring(qualified.lastIndexOf('.') + 1);
                String before = byName.putIfAbsent(name, qualified);
                if (before != null && !before.equals(qualified)) ambiguous.add(name);
            }
        }
        ambiguous.forEach(byName::remove);
        return byName;
    }

    /** The recipes for a job, best first, at most {@link #MAX_RECIPES}: by the goal's words, and by the text of the project's build file. */
    List<Recipe> matching(String goal, Path folder) {
        String normal = " " + normal(goal) + " ";
        String build = buildText(folder, goal);
        return recipes.stream()
                .filter(r -> score(r, normal, build) > 0)
                .sorted(Comparator.comparingInt((Recipe r) -> score(r, normal, build)).reversed())
                .limit(MAX_RECIPES).toList();
    }

    private static int score(Recipe recipe, String normalGoal, String buildText) {
        // A recipe for one of two alternatives (Spring MVC or WebFlux, JPA or R2DBC) is ruled out by a sign of the other, in the goal or the build
        for (String veto : recipe.unless()) {
            String phrase = normal(veto);
            if ((!phrase.isBlank() && normalGoal.contains(" " + phrase + " ")) || (!buildText.isEmpty() && buildText.contains(veto))) return 0;
        }
        int score = 0;
        for (String keyword : recipe.keywords()) {
            if (normalGoal.contains(" " + keyword + " ")) score += keyword.split(" ").length; // a longer phrase is a better match
        }
        for (String marker : recipe.build()) {
            if (buildText.contains(marker)) score += 2; // what the project is made of is as good a sign as a two-word phrase
        }
        return score;
    }

    /**
     * The build files of the job's project, lower case: those of the folder, and those of a folder in it that the goal names (a folder of
     * projects: only the one the job is about). "" without a folder or a build file.
     */
    static String buildText(Path folder, String goal) {
        if (folder == null || !Files.isDirectory(folder)) return "";
        StringBuilder text = new StringBuilder();
        List<Path> dirs = new ArrayList<>(List.of(folder));
        String normalGoal = " " + normal(goal) + " ";
        try (Stream<Path> children = Files.list(folder)) {
            children.filter(Files::isDirectory)
                    .filter(d -> { String n = normal(d.getFileName().toString()); return !n.isBlank() && normalGoal.contains(" " + n + " "); })
                    .limit(3).forEach(dirs::add);
        } catch (IOException e) {
            // the folder itself is enough
        }
        for (Path dir : dirs) {
            for (String name : BUILD_FILES) {
                Path file = dir.resolve(name);
                try {
                    if (Files.isRegularFile(file) && Files.size(file) < 200_000) text.append(Files.readString(file, StandardCharsets.UTF_8)).append('\n');
                } catch (IOException | RuntimeException e) {
                    // an unreadable build file tells nothing
                }
            }
        }
        return text.toString().toLowerCase(Locale.ROOT);
    }

    /** Lowercase, punctuation and separators as single spaces: "Spring-Boot, new" is "spring boot new". */
    static String normal(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").strip();
    }

    // ---- lessons ----

    /** The significant words of a goal: four letters or more, no filler, in order, at most ten. */
    static List<String> words(String goal) {
        Set<String> words = new LinkedHashSet<>();
        for (String word : normal(goal).split(" ")) {
            if (word.length() >= 4 && !STOP.contains(word)) words.add(word);
            if (words.size() >= 10) break;
        }
        return new ArrayList<>(words);
    }

    private List<Lesson> lessonsFor(String goal) {
        List<String> words = words(goal);
        return readLessons().stream()
                .filter(l -> l.keywords().stream().filter(words::contains).count() >= Math.min(2, l.keywords().size()))
                .sorted(Comparator.comparing(Lesson::at).reversed())
                .limit(MAX_LESSONS_SHOWN).toList();
    }

    /** The start of the lesson of a failed setup command (the command follows, in backticks). */
    static final String SETUP_FAILED = "A setup command failed: ";

    /** The lesson of a setup command that failed when it ran (a command the client refused before running is not one: see {@link #refusedBeforeItRan}). */
    static String setupLesson(String command, String result) {
        return SETUP_FAILED + command + " -> " + result + ". Plan another way to get the same result.";
    }

    /**
     * A lesson about a command that never ran: the client's own check refused it ({@code -> Error: ...}, no exit code). That says
     * something about the client, which changes, not about the command: two such lessons ("writes bytes to tar.exe, a binary file") stayed
     * in every plan's know-how after the check was fixed, and the model doubted the recipe's command because of them.
     */
    static boolean refusedBeforeItRan(String lesson) {
        return lesson.startsWith(SETUP_FAILED) && lesson.contains(" -> Error: ");
    }

    /** Forgets the lessons about this very command: it has just worked, so its failure was not the command's (a flaky download, a fixed check). */
    public synchronized void worked(String command) {
        String start = SETUP_FAILED + command.replaceAll("\\s+", " ").strip() + " -> ";
        List<Lesson> all = readLessons();
        List<Lesson> kept = all.stream().filter(l -> !l.text().startsWith(start)).toList();
        if (kept.size() < all.size()) write(kept);
    }

    /** Remembers what failed, for goals that share words with {@code goal}; the same lesson twice is kept once. Best effort. */
    public synchronized void learn(String goal, String lesson) {
        String text = lesson.replaceAll("\\s+", " ").strip();
        List<String> words = words(goal);
        if (text.isEmpty() || words.isEmpty() || lessonsFile == null || refusedBeforeItRan(text)) return;
        List<Lesson> all = new ArrayList<>(readLessons());
        if (all.stream().anyMatch(l -> l.text().equals(text))) return;
        all.add(new Lesson(words, text, Instant.now().toString()));
        if (all.size() > MAX_LESSONS) all = new ArrayList<>(all.subList(all.size() - MAX_LESSONS, all.size()));
        write(all);
    }

    private void write(List<Lesson> all) {
        if (lessonsFile == null) return;
        try {
            Files.createDirectories(lessonsFile.toAbsolutePath().getParent());
            ArrayNode array = JSON.createArrayNode();
            for (Lesson l : all) {
                ObjectNode node = array.addObject();
                node.set("keywords", JSON.valueToTree(l.keywords()));
                node.put("text", l.text());
                node.put("at", l.at());
            }
            Files.writeString(lessonsFile, JSON.writeValueAsString(array), StandardCharsets.UTF_8);
        } catch (IOException e) {
            // a lesson that cannot be kept is lost, the job is not
        }
    }

    synchronized List<Lesson> readLessons() {
        if (lessonsFile == null || !Files.isRegularFile(lessonsFile)) return List.of();
        try {
            JsonNode root = JSON.readTree(Files.readString(lessonsFile, StandardCharsets.UTF_8));
            List<Lesson> lessons = new ArrayList<>();
            for (JsonNode node : root) {
                List<String> keywords = new ArrayList<>();
                node.path("keywords").forEach(k -> keywords.add(k.asText()));
                Lesson lesson = new Lesson(keywords, node.path("text").asText(""), node.path("at").asText(""));
                if (!refusedBeforeItRan(lesson.text())) lessons.add(lesson);
            }
            return lessons;
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }
}
