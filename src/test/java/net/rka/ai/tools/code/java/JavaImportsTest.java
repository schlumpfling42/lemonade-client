package net.rka.ai.tools.code.java;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JavaImportsTest {

    private static final String FILE = """
            package net.rka.ai.ui;

            import java.util.Map;
            import javafx.scene.paint.Color;

            class View {
            }
            """;

    @Test
    void importsOfJdkAndLibraryClassesAreAdded() {
        String written = "List<String> l = new ArrayList<>();\nImageView v = new ImageView();\nPath p = Path.of(\"a\");";
        String result = JavaImports.add(FILE, written, Set.of());

        assertTrue(result.contains("import java.util.List;"), result);
        assertTrue(result.contains("import java.util.ArrayList;"), result);
        assertTrue(result.contains("import java.nio.file.Path;"), result);
        assertTrue(result.contains("import javafx.scene.image.ImageView;"), result);
        // after the last import, before the class
        assertTrue(result.indexOf("import java.nio.file.Path;") < result.indexOf("class View"));
        assertTrue(result.indexOf("import javafx.scene.paint.Color;") < result.indexOf("import java.util.ArrayList;"));
    }

    @Test
    void anImportOfAProjectClassFromAPackageThatDoesNotExistIsTakenOut() {
        Set<String> project = Set.of("Renderer", "net.rka.ai.agent.Ledger");
        String text = "import renderer.Renderer;\nimport java.util.List;\nimport net.rka.ai.agent.Ledger;\nimport com.google.Unknown;\n\nclass R {}\n";

        assertEquals("import java.util.List;\nimport net.rka.ai.agent.Ledger;\nimport com.google.Unknown;\n\nclass R {}\n",
                JavaImports.dropInvented(text, project), "only the import of a project class under a wrong package goes");
        assertEquals("class R {}\n", JavaImports.dropInvented("class R {}\n", project));
    }

    @Test
    void aProjectClassOfAnotherPackageIsImportedAndOneOfTheSamePackageIsNot() {
        Set<String> project = Set.of("net.rka.ai.agent.Ledger", "net.rka.ai.ui.ChatWindow");
        String result = JavaImports.add(FILE, "Ledger a = null;\nChatWindow w = null;", project);

        assertTrue(result.contains("import net.rka.ai.agent.Ledger;"), result);
        assertFalse(result.contains("import net.rka.ai.ui.ChatWindow;"), result);
    }

    @Test
    void theClassesOfTheProjectsFrameworksGetTheirImportEvenThoughTheirJarsAreNotOnThisClassPath() {
        // The author-search run: a controller patch used @RequestParam and the build failed on the missing import
        java.util.Map<String, String> known = java.util.Map.of(
                "RequestParam", "org.springframework.web.bind.annotation.RequestParam",
                "GetMapping", "org.springframework.web.bind.annotation.GetMapping",
                "Flux", "reactor.core.publisher.Flux",
                "Component", "org.springframework.stereotype.Component");
        String result = JavaImports.add(FILE, "@GetMapping\npublic Flux<Book> list(@RequestParam(required = false) String author) { return null; }",
                Set.of("com.example.Book"), known);

        assertTrue(result.contains("import org.springframework.web.bind.annotation.RequestParam;"), result);
        assertTrue(result.contains("import org.springframework.web.bind.annotation.GetMapping;"), result);
        assertTrue(result.contains("import reactor.core.publisher.Flux;"), result);
        // the framework's class wins over a class of the same name on this program's class path (java.awt.Component)
        String component = JavaImports.add(FILE, "@Component\nclass Clock {}", Set.of(), known);
        assertTrue(component.contains("import org.springframework.stereotype.Component;") && !component.contains("java.awt"), component);
        // without the know-how nothing is guessed for a name this class path does not have
        assertFalse(JavaImports.add(FILE, "Flux<String> f = null;", Set.of()).contains("Flux;"));
    }

    @Test
    void anImportTheFileDoesNotUseIsTakenOutAndOneItUsesStays() {
        // The reactive creation run: the test imported lombok.AllArgsConstructor and lombok.Getter, used neither, and the build failed
        String test = "package com.example;\n\nimport org.junit.jupiter.api.Test;\nimport lombok.AllArgsConstructor;\nimport lombok.Getter;\n"
                + "import static org.x.Y.get;\nimport java.util.*;\nimport java.util.List; // a list\n\n"
                + "/** Uses {@link List}. */\nclass HelloTest {\n\t@Test\n\tvoid hello() { get(); }\n}\n";

        String result = JavaImports.dropUnused(test);

        assertFalse(result.contains("lombok"), result);
        assertTrue(result.contains("import org.junit.jupiter.api.Test;") && result.contains("import static org.x.Y.get;")
                && result.contains("import java.util.*;") && result.contains("import java.util.List;"), result);
        assertEquals(FILE, JavaImports.dropUnused(FILE.replace("class View {", "class View { Map<String, Color> m;")).replace(" Map<String, Color> m;", ""));
    }

    @Test
    void whatTheProjectsFilesImportIsKnownAndANameImportedFromTwoPlacesIsNot() {
        java.util.Map<String, String> imported = JavaImports.importedIn(List.of(
                "import reactor.core.publisher.Mono;\nimport static org.x.Y.z;\nimport com.a.Id;\nclass A {}",
                "import com.b.Id;\nimport reactor.core.publisher.Mono;\nimport java.util.*;\nclass B {}"));

        assertEquals(java.util.Map.of("Mono", "reactor.core.publisher.Mono"), imported);
    }

    @Test
    void importedAndUnknownNamesAreLeftAlone() {
        String written = "Map<String, String> m = null;\nColor c = Color.RED;\nTotallyInvented t = null;";
        assertEquals(FILE, JavaImports.add(FILE, written, Set.of()));
    }

    @Test
    void aFileWithoutImportsGetsThemAfterThePackageLine() {
        String result = JavaImports.add("package a;\n\nclass A {\n}\n", "List<String> l = null;", Set.of());
        assertEquals("package a;\n\nimport java.util.List;\n\nclass A {\n}\n", result);
    }
}
