package net.rka.ai.agent;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;

/**
 * What a library class really has, read from its jar: when the build says {@code cannot find symbol: method expectBody(), location:
 * interface BodyContentSpec}, a repair that is told only that guesses again (a reactive test failed the same way in three runs). A person
 * would look at the library; this reads the class file in the build tool's cache ({@code ~/.gradle/caches/modules-2}, {@code ~/.m2/repository})
 * and lists its public methods with their parameters and what they return, so the next call of a chain can be seen.
 * <p>
 * The class names of the cached jars are indexed once (a few hundred jars); a class file is read only when a build message names it.
 * Any JVM library, any framework: nothing here knows Spring.
 */
final class LibraryApi {

    private static final int MAX_METHODS = 40;
    private static volatile Map<String, List<Located>> index;

    /** A class file: the jar and the entry. */
    record Located(Path jar, String entry) {
        String qualifiedName() {
            return entry.substring(0, entry.length() - ".class".length()).replace('/', '.');
        }
    }

    private LibraryApi() {
    }

    /**
     * The public methods of the library class with this simple name ({@code BodyContentSpec}, also a nested one), from the class whose package
     * one of {@code importedPackages} is (else the newest jar), with those of its supertypes in the same jar; empty when no cached jar has it.
     */
    static Optional<String> describe(String simpleName, List<String> importedPackages) {
        List<Located> candidates = index(cacheRoots()).getOrDefault(simpleName, List.of());
        if (candidates.isEmpty()) return Optional.empty();
        Located chosen = candidates.stream()
                .filter(c -> importedPackages.stream().anyMatch(p -> c.qualifiedName().startsWith(p + ".") && !c.qualifiedName().substring(p.length() + 1).contains(".")))
                .max(java.util.Comparator.comparing(c -> c.jar().toString()))
                .orElse(candidates.stream().max(java.util.Comparator.comparing(c -> c.jar().toString())).orElseThrow());
        try (JarFile jar = new JarFile(chosen.jar().toFile())) {
            Set<String> methods = new LinkedHashSet<>();
            read(jar, chosen.entry(), methods, new java.util.HashSet<>(), 0);
            if (methods.isEmpty()) return Optional.empty();
            List<String> listed = methods.stream().limit(MAX_METHODS).toList();
            return Optional.of(chosen.qualifiedName().replace('$', '.') + " (" + chosen.jar().getFileName() + ") has these public methods, name(parameters) → what it returns:\n- "
                    + String.join("\n- ", listed) + (methods.size() > MAX_METHODS ? "\n- (" + (methods.size() - MAX_METHODS) + " more)" : ""));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The build tools' caches of downloaded jars. */
    static List<Path> cacheRoots() {
        Path home = Path.of(System.getProperty("user.home"));
        return List.of(home.resolve(".gradle/caches/modules-2/files-2.1"), home.resolve(".m2/repository"));
    }

    static Map<String, List<Located>> index(List<Path> roots) {
        Map<String, List<Located>> built = index;
        if (built != null) return built;
        synchronized (LibraryApi.class) {
            if (index == null) index = build(roots);
            return index;
        }
    }

    /** For tests: index these folders instead of the caches (null: index the caches again on the next use). */
    static void useRoots(List<Path> roots) {
        synchronized (LibraryApi.class) {
            index = roots == null ? null : build(roots);
        }
    }

    private static Map<String, List<Located>> build(List<Path> roots) {
        Map<String, List<Located>> byName = new HashMap<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root, 8)) {
                for (Path jar : walk.filter(p -> p.toString().endsWith(".jar") && !p.toString().endsWith("-sources.jar") && !p.toString().endsWith("-javadoc.jar")).toList()) {
                    try (JarFile file = new JarFile(jar.toFile())) {
                        file.stream().map(ZipEntry::getName)
                                .filter(n -> n.endsWith(".class") && !n.endsWith("module-info.class") && !n.endsWith("package-info.class") && !n.startsWith("META-INF"))
                                .forEach(n -> {
                                    String simple = n.substring(Math.max(n.lastIndexOf('/'), n.lastIndexOf('$')) + 1, n.length() - ".class".length());
                                    if (!simple.isEmpty() && !Character.isDigit(simple.charAt(0))) byName.computeIfAbsent(simple, k -> new ArrayList<>()).add(new Located(jar, n));
                                });
                    } catch (IOException | RuntimeException e) {
                        // an unreadable jar is left out
                    }
                }
            } catch (IOException | RuntimeException e) {
                // an unreadable cache: what was found stays
            }
        }
        return byName;
    }

    // ---- the class file ----

    private static void read(JarFile jar, String entry, Set<String> methods, Set<String> seen, int depth) throws IOException {
        if (depth > 3 || !seen.add(entry)) return;
        ZipEntry zip = jar.getEntry(entry);
        if (zip == null) return; // a supertype in another jar (Object, a JDK interface): not listed
        ClassFile file;
        try (InputStream in = jar.getInputStream(zip)) {
            file = ClassFile.parse(new DataInputStream(in));
        }
        methods.addAll(file.publicMethods());
        for (String type : file.supertypes()) {
            if (!type.equals("java/lang/Object")) read(jar, type + ".class", methods, seen, depth + 1);
        }
    }

    /** The parts of a class file this needs: its public methods and its supertypes. */
    record ClassFile(List<String> publicMethods, List<String> supertypes) {

        static ClassFile parse(DataInputStream in) throws IOException {
            if (in.readInt() != 0xCAFEBABE) throw new IOException("not a class file");
            in.readUnsignedShort();
            in.readUnsignedShort();
            int count = in.readUnsignedShort();
            String[] utf8 = new String[count];
            int[] classNames = new int[count];
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf8[i] = in.readUTF();
                    case 7 -> classNames[i] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.readUnsignedShort();
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); }
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.readInt();
                    case 5, 6 -> { in.readLong(); i++; } // takes two slots
                    default -> throw new IOException("constant pool tag " + tag);
                }
            }
            in.readUnsignedShort(); // access
            in.readUnsignedShort(); // this class
            int superClass = in.readUnsignedShort();
            List<String> supertypes = new ArrayList<>();
            if (superClass != 0) supertypes.add(utf8[classNames[superClass]]);
            int interfaces = in.readUnsignedShort();
            for (int i = 0; i < interfaces; i++) supertypes.add(utf8[classNames[in.readUnsignedShort()]]);
            int fields = in.readUnsignedShort();
            for (int i = 0; i < fields; i++) {
                in.readUnsignedShort();
                in.readUnsignedShort();
                in.readUnsignedShort();
                skipAttributes(in);
            }
            List<String> methods = new ArrayList<>();
            int methodCount = in.readUnsignedShort();
            for (int i = 0; i < methodCount; i++) {
                int access = in.readUnsignedShort();
                String name = utf8[in.readUnsignedShort()];
                String descriptor = utf8[in.readUnsignedShort()];
                skipAttributes(in);
                boolean isPublic = (access & 0x0001) != 0;
                boolean synthetic = (access & 0x1000) != 0 || (access & 0x0040) != 0; // synthetic or bridge
                if (isPublic && !synthetic && !name.startsWith("<") && !name.contains("$")) {
                    methods.add(signature(name, descriptor, (access & 0x0080) != 0, (access & 0x0008) != 0));
                }
            }
            return new ClassFile(methods, supertypes);
        }

        private static void skipAttributes(DataInputStream in) throws IOException {
            int attributes = in.readUnsignedShort();
            for (int a = 0; a < attributes; a++) {
                in.readUnsignedShort();
                in.skipNBytes(Integer.toUnsignedLong(in.readInt()));
            }
        }
    }

    /** {@code jsonPath(String, Object...) → JsonPathAssertions} from {@code (Ljava/lang/String;[Ljava/lang/Object;)L.../JsonPathAssertions;}. */
    static String signature(String name, String descriptor, boolean varargs, boolean isStatic) {
        List<String> types = new ArrayList<>();
        int i = 1;
        while (descriptor.charAt(i) != ')') {
            int[] next = {i};
            types.add(type(descriptor, next));
            i = next[0];
        }
        if (varargs && !types.isEmpty() && types.getLast().endsWith("[]")) types.set(types.size() - 1, types.getLast().replaceFirst("\\[]$", "..."));
        int[] at = {i + 1};
        String returns = type(descriptor, at);
        return (isStatic ? "static " : "") + name + "(" + String.join(", ", types) + ") → " + returns;
    }

    private static String type(String descriptor, int[] at) {
        char c = descriptor.charAt(at[0]++);
        return switch (c) {
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'D' -> "double";
            case 'F' -> "float";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'S' -> "short";
            case 'Z' -> "boolean";
            case 'V' -> "void";
            case '[' -> type(descriptor, at) + "[]";
            case 'L' -> {
                int end = descriptor.indexOf(';', at[0]);
                String qualified = descriptor.substring(at[0], end);
                at[0] = end + 1;
                yield qualified.substring(Math.max(qualified.lastIndexOf('/'), qualified.lastIndexOf('$')) + 1);
            }
            default -> "?";
        };
    }
}
