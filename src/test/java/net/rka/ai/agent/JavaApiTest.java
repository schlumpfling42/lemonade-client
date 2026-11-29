package net.rka.ai.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The API of a source file as a few lines: what a file written later may call. */
class JavaApiTest {

    @Test
    void aServiceIsItsClassItsConstructorAndItsMethodsWithTheirReturnTypes() {
        String source = """
                package com.example;

                import java.util.List;
                import java.util.Optional;

                @Service
                public class BookService {

                    private final BookRepository repository;

                    public BookService(BookRepository repository) {
                        this.repository = repository;
                    }

                    public List<Book> findAll() {
                        return repository.findAll();
                    }

                    public Optional<Book> findById(Long id) {
                        return repository.findById(id);
                    }

                    @Transactional
                    public Book create(Book book) throws IllegalArgumentException {
                        return repository.save(book);
                    }

                    private void audit(Book book) {
                        log(book);
                    }
                }
                """;

        assertEquals(List.of("public class BookService", "BookService(BookRepository repository)", "List<Book> findAll()", "Optional<Book> findById(Long id)",
                "Book create(Book book) throws IllegalArgumentException"), JavaApi.of(source));
    }

    @Test
    void anInterfaceWithDerivedQueriesAndARecordAndAnEnum() {
        assertEquals(List.of("public interface BookRepository extends JpaRepository<Book, Long>", "List<Book> findByAuthor(String author)", "Optional<Book> findByTitle(String title)"),
                JavaApi.of("public interface BookRepository extends JpaRepository<Book, Long> {\n    List<Book> findByAuthor(String author);\n\n    Optional<Book> findByTitle(String title);\n}\n"));
        assertEquals(List.of("public record Point(int x, int y)"), JavaApi.of("public record Point(int x, int y) {\n}\n"));
        assertEquals(List.of("enum Color"), JavaApi.of("enum Color {\n    RED, GREEN;\n}\n"));
    }

    @Test
    void statementsInsideMethodsAndTabsAreHandled() {
        String source = "class Counter {\n\tint count;\n\n\tvoid increment() {\n\t\tcount++;\n\t\tif (count > 3) {\n\t\t\treset();\n\t\t}\n\t}\n\n\tint value() {\n\t\treturn compute(count);\n\t}\n}\n";

        assertEquals(List.of("class Counter", "void increment()", "int value()"), JavaApi.of(source));
    }

    @Test
    void aFileThatIsNotJavaOrHasNoTypeHasNoApiAndALongFileIsCut() {
        assertEquals(List.of(), JavaApi.of("plugins {\n    id 'java'\n}\n"));
        assertEquals(List.of(), JavaApi.of(""));
        StringBuilder many = new StringBuilder("public class Big {\n");
        for (int i = 0; i < 100; i++) many.append("    public void m").append(i).append("() {\n    }\n");
        List<String> api = JavaApi.of(many.toString());
        assertEquals(JavaApi.MAX_LINES, api.size());
        assertTrue(api.getFirst().startsWith("public class Big"));
    }
}
