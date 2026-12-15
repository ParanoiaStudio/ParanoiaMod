package gg.aurora;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Separate process started by {@link ModManager} while the game closes. Plain JDK only: it runs outside
 * Minecraft and Fabric. It waits for the game to exit, moves the queued jars, then optionally starts the game again.
 * <p>
 * Plan file: line 1 = game pid, then {@code MOVE\tfrom\tto}, {@code CWD\tdir} and {@code ARG\t<base64>} lines.
 * The plan holds the game's launch arguments, so it is deleted as soon as it is read.
 */
public final class ModSwap {
    private ModSwap() {}

    public static void main(String[] args) throws Exception {
        Path plan = Path.of(args[0]);
        Path log = plan.resolveSibling("swap.log");
        List<String> lines = Files.readAllLines(plan, StandardCharsets.UTF_8);
        Files.deleteIfExists(plan);
        Files.writeString(log, LocalDateTime.now() + " started\n", StandardCharsets.UTF_8);
        StringBuilder out = new StringBuilder(LocalDateTime.now() + "\n");
        try {
            run(lines, plan, out);
        } catch (Throwable t) {
            out.append("FAILED: ").append(t).append('\n');
            for (StackTraceElement e : t.getStackTrace()) out.append("  at ").append(e).append('\n');
        }
        Files.writeString(log, out.toString(), StandardCharsets.UTF_8);
    }

    private static void run(List<String> lines, Path plan, StringBuilder out) throws Exception {
        long pid = Long.parseLong(lines.get(0).trim());
        ProcessHandle.of(pid).ifPresent(p -> {
            try {
                p.onExit().get(2, TimeUnit.MINUTES);
            } catch (Exception ignored) {
            }
        });
        Thread.sleep(700);

        List<String> cmd = new ArrayList<>();
        Path cwd = null;
        for (String line : lines.subList(1, lines.size())) {
            String[] p = line.split("\t", -1);
            switch (p[0]) {
                case "MOVE" -> out.append(move(Path.of(p[1]), Path.of(p[2]))).append('\n');
                case "CWD" -> cwd = Path.of(p[1]);
                case "ARG" -> cmd.add(new String(Base64.getDecoder().decode(p.length > 1 ? p[1] : ""), StandardCharsets.UTF_8));
                default -> { }
            }
        }
        if (!cmd.isEmpty()) {
            try {
                out.append(relaunch(cmd, cwd, plan.resolveSibling("relaunch.args"))).append('\n');
            } catch (Exception e) {
                out.append("Relaunch FAILED: ").append(e).append('\n');
            }
        }
    }

    /**
     * Starts the game again with its own command line. Only a line too long for Windows (32767 characters) goes
     * through a Java argument file ({@code java @file}), deleted right after start since it holds the session token.
     */
    private static String relaunch(List<String> cmd, Path cwd, Path argFile) throws Exception {
        int length = 0;
        for (String arg : cmd) length += arg.length() + 3;
        boolean viaFile = length > 30000;
        List<String> line = cmd;
        if (viaFile) {
            StringBuilder b = new StringBuilder();
            for (String arg : cmd.subList(1, cmd.size())) {
                b.append('"').append(arg.replace("\\", "\\\\").replace("\"", "\\\"")).append("\"\n");
            }
            Files.writeString(argFile, b.toString(), StandardCharsets.UTF_8);
            line = List.of(cmd.get(0), "@" + argFile.toAbsolutePath());
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(line).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            if (cwd != null) pb.directory(cwd.toFile());
            Process game = pb.start();
            if (game.waitFor(8, TimeUnit.SECONDS)) return "Game exited right away, code " + game.exitValue();
            return "Game started again" + (viaFile ? " (argument file)" : "");
        } finally {
            if (viaFile) Files.deleteIfExists(argFile);
        }
    }

    private static String move(Path from, Path to) throws InterruptedException {
        for (int attempt = 0; attempt < 40; attempt++) {
            try {
                if (!Files.exists(from)) return "missing " + from;
                Files.createDirectories(to.getParent());
                Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
                return "moved " + from.getFileName() + " -> " + to;
            } catch (Exception e) {
                Thread.sleep(250);
            }
        }
        return "FAILED " + from;
    }
}
