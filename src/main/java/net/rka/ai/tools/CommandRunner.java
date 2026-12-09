package net.rka.ai.tools;

import dev.langchain4j.invocation.InvocationParameters;
import net.rka.ai.config.Env;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs an external process with a timeout and returns its exit code and (truncated) output.
 * Shared by {@link TerminalTools} (local shell) and {@link SshTools} (the {@code ssh} client).
 *
 * <h2>How it works</h2>
 * <ul>
 *   <li>stdout and stderr go to temporary <em>files</em>, not pipes. With pipes, a process that writes
 *       a lot would block once the pipe buffer is full unless another thread keeps reading; files
 *       avoid that without extra threads.</li>
 *   <li>stdin is closed right away, so a command that waits for input (a password prompt, {@code more})
 *       gets end-of-file and fails instead of hanging until the timeout.</li>
 *   <li>On timeout the whole process tree is killed ({@code descendants()}), because the shell's
 *       children would otherwise keep running.</li>
 *   <li>While the process runs, the files are polled every {@value #POLL_MILLIS} ms and anything new is
 *       passed to the caller's output consumer ({@link TerminalTools#OUTPUT_PARAMETER}), so the window
 *       shows the output live; the returned result is still built from the whole files at the end.</li>
 *   <li>Only the <em>end</em> of long output is kept ({@code COMMAND_MAX_OUTPUT_CHARS}), since errors
 *       and summaries usually come last, and the model's context window is limited.</li>
 * </ul>
 *
 * <h2>Not implemented yet</h2>
 * <ul>
 *   <li>A cancel button wired to {@code destroyForcibly}.</li>
 *   <li>Sandboxing (a container, a restricted user, or Windows job objects limiting CPU/memory/network).</li>
 *   <li>Output encoding: it's read with the platform charset; PowerShell may emit UTF-16 or the
 *       console code page, so non-ASCII text can come out garbled. Forcing
 *       {@code [Console]::OutputEncoding = UTF8} in the PowerShell command line would fix it.</li>
 *   <li>Keeping head <em>and</em> tail of long output instead of only the tail.</li>
 * </ul>
 */
final class CommandRunner {

    // Read once when the class loads; changing them in .env needs a restart
    private static final Duration TIMEOUT = Duration.ofSeconds(
            Long.parseLong(Env.get("COMMAND_TIMEOUT_SECONDS", "60")));
    private static final int MAX_OUTPUT_CHARS = Integer.parseInt(Env.get("COMMAND_MAX_OUTPUT_CHARS", "8000"));

    private CommandRunner() {
    }

    static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    /** The command line wrapped in the platform's shell. */
    static List<String> shell(String command) {
        // The whole command is ONE argument to the shell, so pipes, quotes etc. are interpreted by the shell.
        return isWindows() ? windowsShell(command) : List.of("/bin/bash", "-c", command);
    }

    /** What every Windows command starts with: PowerShell writes its output in UTF-8, as it is read ({@link #read}), not in the console's code page. */
    static final String UTF8_OUTPUT = "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8";

    /** What every script of a command ends with: the exit code of the command's last statement ({@code -File} always exits 0 otherwise). */
    static final String EXIT_CODE_OF_THE_LAST_STATEMENT =
            "if (-not $?) { if ($LASTEXITCODE -is [int] -and $LASTEXITCODE -ne 0) { exit $LASTEXITCODE } else { exit 1 } }";
    /** The last element of a command line whose rest goes to the process's standard input, not to its arguments ({@link #run}). */
    static final String STDIN = "\u0000stdin:";

    /**
     * On Windows the command goes to {@code powershell.exe -Command -} on its standard input, which keeps the text exactly as the model
     * wrote it. The other ways failed here: {@code -Command} with the text as an argument loses the double quotes (Java does not escape them
     * the way PowerShell reads them: Select-String -Pattern "a b" arrived as two words); {@code -EncodedCommand} is blocked by this kind of
     * machine's endpoint protection as soon as the command downloads something ("Cannot run program powershell.exe: Access is denied", for
     * curl.exe ... -o x.zip); a temporary script file ({@code -File}) is scanned before it runs, 11 to 22 seconds for every new one in the temp
     * folder, which made each of the four setup commands of a new project take 12 s instead of half a second.
     */
    static List<String> windowsShell(String command) {
        if (!command.chars().allMatch(c -> c < 128)) return scriptShell(command);
        // A blank line ends a block the command leaves open, as at a prompt; the last line exits with the command's own code
        return List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", "-",
                STDIN + UTF8_OUTPUT + "\n" + command + "\n\n" + EXIT_CODE_OF_THE_LAST_STATEMENT + "\n");
    }

    /** The scripts of commands with non-ASCII text: they are deleted when the command is done ({@link #run}). */
    static final String SCRIPT_PREFIX = "lc-cmd-";

    /**
     * A command with non-ASCII text (a path with an umlaut) runs from a temporary script file: Windows PowerShell 5.1 reads its standard
     * input in the console's code page, which is not UTF-8 on every machine, and a file in UTF-8 with a byte order mark is read right
     * everywhere. Slower (the file is scanned before it runs), but such commands are rare.
     */
    private static List<String> scriptShell(String command) {
        try {
            Path script = Files.createTempFile(SCRIPT_PREFIX, ".ps1");
            Files.writeString(script, "﻿" + UTF8_OUTPUT + "\n" + command + "\n" + EXIT_CODE_OF_THE_LAST_STATEMENT + "\n", java.nio.charset.StandardCharsets.UTF_8);
            return List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.toString());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("Could not write the script of the command", e);
        }
    }

    /** Deletes the script of a command line made by {@link #scriptShell} (nothing for any other command line). */
    private static void discardScript(List<String> commandLine) {
        if (commandLine.size() < 2 || !"-File".equals(commandLine.get(commandLine.size() - 2))) return;
        Path script = Path.of(commandLine.getLast());
        if (script.getFileName().toString().startsWith(SCRIPT_PREFIX)) discard(script);
    }

    /**
     * Runs the process and returns "exit code: N" plus stdout and stderr. Throws on a timeout,
     * so the tool result is flagged as an error.
     */
    static String run(List<String> commandLine, Path workingDirectory) throws IOException, InterruptedException {
        return run(commandLine, workingDirectory, TIMEOUT);
    }

    /** Like {@link #run(List, Path)} with an explicit timeout (coding jobs allow long builds; probes are short). */
    static String run(List<String> commandLine, Path workingDirectory, Duration timeout)
            throws IOException, InterruptedException {
        return run(commandLine, workingDirectory, timeout, chunk -> { });
    }

    /** The global command timeout ({@code COMMAND_TIMEOUT_SECONDS}). */
    static Duration defaultTimeout() {
        return TIMEOUT;
    }

    /** The live output consumer the graph put into the invocation parameters, or one that ignores everything. */
    @SuppressWarnings("unchecked")
    static Consumer<String> output(InvocationParameters parameters) {
        Object consumer = parameters == null ? null : parameters.asMap().get(TerminalTools.OUTPUT_PARAMETER);
        return consumer instanceof Consumer<?> c ? (Consumer<String>) c : chunk -> { };
    }

    private static final long POLL_MILLIS = 250; // how often running output is passed on

    /**
     * Like {@link #run(List, Path, Duration)}, and passes new output to {@code onOutput} while the
     * process runs (stdout and stderr as they arrive, in pieces of any size).
     */
    static String run(List<String> commandLine, Path workingDirectory, Duration timeout, Consumer<String> onOutput)
            throws IOException, InterruptedException {
        Path stdout = Files.createTempFile("tool-out", ".txt");
        Path stderr = Files.createTempFile("tool-err", ".txt");
        // A command line made by windowsShell ends with the text for the shell's standard input
        String input = !commandLine.isEmpty() && commandLine.getLast().startsWith(STDIN) ? commandLine.getLast().substring(STDIN.length()) : null;
        List<String> arguments = input == null ? commandLine : commandLine.subList(0, commandLine.size() - 1);
        try {
            Process process = new ProcessBuilder(arguments)
                    .directory(workingDirectory.toFile())
                    .redirectOutput(stdout.toFile())
                    .redirectError(stderr.toFile())
                    .start();
            try (var in = process.getOutputStream()) {
                // Then no more input: commands that prompt fail fast
                if (input != null) in.write(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            // Wait in short slices; after each, pass on what the process wrote since the last look
            long deadline = System.nanoTime() + timeout.toNanos();
            long[] seen = {0, 0}; // bytes of stdout / stderr already passed on
            boolean finished = false;
            while (!finished && System.nanoTime() < deadline) {
                long slice = Math.min(POLL_MILLIS, Math.max(1, (deadline - System.nanoTime()) / 1_000_000));
                finished = process.waitFor(slice, TimeUnit.MILLISECONDS);
                seen[0] = passOn(stdout, seen[0], onOutput);
                seen[1] = passOn(stderr, seen[1], onOutput);
            }
            if (!finished) {
                // Kill children first (e.g. what PowerShell started), then the shell itself
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                throw new IllegalStateException("Command timed out after " + timeout.toSeconds()
                        + "s and was stopped. It did not finish: anything it was still writing (a download, an archive, a build output) is incomplete"
                        + " and must not be used; to fetch a file call downloadFile, which checks that it arrived whole. Partial output:\n"
                        + tail(read(stdout)));
            }
            // A non-zero exit code is NOT an exception: the model gets the code and stderr and can react
            return "exit code: " + process.exitValue()
                    + "\n--- stdout ---\n" + tail(read(stdout))
                    + "\n--- stderr ---\n" + tail(read(stderr));
        } finally {
            discard(stdout);
            discard(stderr);
            discardScript(commandLine);
        }
    }

    /**
     * Deletes an output file without ever failing the command. A build tool can leave a background process (the Gradle
     * daemon) that inherited the redirected output and keeps the file open, which on Windows makes the delete throw
     * "being used by another process": the command's result was read already, and a failure here would replace it.
     * The file is then left for the JVM's exit.
     */
    static void discard(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            file.toFile().deleteOnExit();
        }
    }

    /**
     * Passes on the bytes of {@code file} after {@code from} and returns the new position. Decoding
     * pieces separately can split a multi-byte character at the edge; that only affects the live view,
     * not the result, which is read from the whole file.
     */
    private static long passOn(Path file, long from, Consumer<String> onOutput) {
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            long length = in.length();
            if (length <= from) return from;
            byte[] bytes = new byte[(int) Math.min(length - from, 1 << 20)]; // at most 1 MB per look
            in.seek(from);
            in.readFully(bytes);
            try {
                onOutput.accept(new String(bytes, Charset.defaultCharset()));
            } catch (RuntimeException ignored) {
                // the live view is only a display; it never fails the command
            }
            return from + bytes.length;
        } catch (IOException e) {
            return from; // try again on the next look
        }
    }

    /**
     * The output, decoded leniently: a byte that is not UTF-8 (a program writing in the console's code page) becomes a replacement
     * character. Read strictly, "Grüße" from Windows PowerShell threw MalformedInputException and the command's result was lost.
     */
    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), Charset.defaultCharset()).strip();
    }

    /** Keeps the end of long output, where errors and results usually are. */
    private static String tail(String text) {
        if (text.length() <= MAX_OUTPUT_CHARS) return text;
        return "[... " + (text.length() - MAX_OUTPUT_CHARS) + " earlier characters cut ...]\n"
                + text.substring(text.length() - MAX_OUTPUT_CHARS);
    }
}
