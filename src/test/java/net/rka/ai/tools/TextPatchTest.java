package net.rka.ai.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A patch's added lines are indented like the lines they sit between, in the file's own indentation. */
class TextPatchTest {

    @Test
    void theAddedLinesOfAFileThatIndentsWithTabsGetTabs() {
        // The author search in a Spring Initializr project: the controller got four-space lines between its tab-indented ones
        List<String> file = List.of("public class BookController {", "", "\t@GetMapping", "\tpublic Flux<Book> list() {",
                "\t\treturn bookService.findAll();", "\t}", "}");
        String patch = "@@\n \t@GetMapping\n-\tpublic Flux<Book> list() {\n-\t\treturn bookService.findAll();\n"
                + "+    public Flux<Book> list(@RequestParam(required = false) String author) {\n+        if (author == null) {\n"
                + "+            return bookService.findAll();\n+        }\n+        return bookService.findByAuthor(author);\n \t}";

        List<String> patched = TextPatch.apply(file, 1, patch).lines();

        assertEquals(List.of("public class BookController {", "", "\t@GetMapping",
                "\tpublic Flux<Book> list(@RequestParam(required = false) String author) {", "\t\tif (author == null) {",
                "\t\t\treturn bookService.findAll();", "\t\t}", "\t\treturn bookService.findByAuthor(author);", "\t}", "}"), patched);
    }

    @Test
    void aFileThatIndentsWithSpacesKeepsSpaces() {
        List<String> file = List.of("class A {", "    void a() {", "        one();", "    }", "}");

        List<String> patched = TextPatch.apply(file, 1, "@@\n         one();\n+\t\ttwo();\n     }").lines();

        assertEquals("        two();", patched.get(3));
    }
}
