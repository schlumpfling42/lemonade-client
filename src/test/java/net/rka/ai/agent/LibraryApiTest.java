package net.rka.ai.agent;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a library class has, read from a jar of the build tool's cache, for a repair the build told "cannot find symbol: method". */
class LibraryApiTest {

    @TempDir
    Path cache;

    /** Like WebTestClient.BodySpec: what a chain step can be followed by. */
    public interface BaseSpec {
        BaseSpec isEqualTo(Object expected);
    }

    /** Like WebTestClient.BodyContentSpec, nested, with a supertype in the same jar. */
    public interface BodyContentSpec extends BaseSpec {
        List<String> jsonPath(String expression, Object... arguments);

        boolean isEmpty();

        static BodyContentSpec none() {
            return null;
        }
    }

    @AfterEach
    void forget() {
        LibraryApi.useRoots(null);
    }

    private void jar(String... classes) throws Exception {
        Path jar = cache.resolve("org.example/sample/1.0/abc/sample-1.0.jar");
        Files.createDirectories(jar.getParent());
        try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file)) {
            for (String name : classes) {
                String entry = "net/rka/ai/agent/" + name + ".class";
                out.putNextEntry(new JarEntry(entry));
                try (InputStream in = LibraryApiTest.class.getResourceAsStream("/" + entry)) {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
        LibraryApi.useRoots(List.of(cache));
    }

    @Test
    void theMethodsOfANestedLibraryTypeAndItsSupertypesAreListedWithWhatTheyReturn() throws Exception {
        jar("LibraryApiTest$BodyContentSpec", "LibraryApiTest$BaseSpec");

        Optional<String> api = LibraryApi.describe("BodyContentSpec", List.of("net.rka.ai.agent"));

        assertTrue(api.isPresent());
        String text = api.get();
        assertTrue(text.startsWith("net.rka.ai.agent.LibraryApiTest.BodyContentSpec (sample-1.0.jar)"), text);
        assertTrue(text.contains("- jsonPath(String, Object...) → List"), text);
        assertTrue(text.contains("- isEmpty() → boolean"), text);
        assertTrue(text.contains("- static none() → BodyContentSpec"), text);
        assertTrue(text.contains("- isEqualTo(Object) → BaseSpec"), "the supertype's methods too: " + text);
    }

    @Test
    void aNameNoCachedJarHasGivesNothing() throws Exception {
        jar("LibraryApiTest$BaseSpec");

        assertEquals(Optional.empty(), LibraryApi.describe("ListBodySpec", List.of()));
    }

    @Test
    void aDescriptorIsReadAsJavaWouldWriteIt() {
        assertEquals("jsonPath(String, Object...) → JsonPathAssertions",
                LibraryApi.signature("jsonPath", "(Ljava/lang/String;[Ljava/lang/Object;)Lorg/x/JsonPathAssertions;", true, false));
        assertEquals("hasSize(int) → ListBodySpec", LibraryApi.signature("hasSize", "(I)Lorg/x/WebTestClient$ListBodySpec;", false, false));
        assertFalse(LibraryApi.signature("a", "([[J)V", false, false).contains("..."));
        assertEquals("a(long[][]) → void", LibraryApi.signature("a", "([[J)V", false, false));
    }
}
