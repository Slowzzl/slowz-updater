package com.slowzupdater.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Starts the helper process from a copy of the updater's jar in slowzupdater/run, never from the jar in mods/.
 * Windows keeps a jar locked while a process runs from it, so a helper running from mods/slowzupdater-*.jar could
 * never replace that jar (the updater could not update itself). On Linux the copy also keeps the helper's classes
 * whole when the jar in mods/ is swapped under it. Copies left by earlier helpers are removed at every start
 * (a copy still in use is skipped and goes the next time).
 */
public final class HelperLaunch {
    private HelperLaunch() {}

    public static Path runDir(Path game) {
        return game.resolve("slowzupdater").resolve("run");
    }

    /** Deletes the copies of earlier helpers (those still running are locked on Windows and stay). */
    public static void cleanup(Path game, Path keep) {
        Path dir = runDir(game);
        if (!Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "helper-*.jar")) {
            for (Path p : ds) {
                if (keep != null && p.toAbsolutePath().equals(keep.toAbsolutePath())) continue;
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // in use by a helper that is still running
                }
            }
        } catch (IOException ignored) {
        }
    }

    /** The java to start the helper with: the same as this process, without a console window on Windows. */
    public static String java() {
        String java = ProcessHandle.current().info().command().orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (java.toLowerCase(Locale.ROOT).endsWith("java.exe")) {
            Path w = Path.of(java).resolveSibling("javaw.exe");
            if (Files.exists(w)) return w.toString();
        }
        return java;
    }

    /** Command line of a helper run from a fresh copy of {@code self}. */
    public static List<String> command(Path game, Path self, Path gson, String mode, Path planFile, boolean window) throws IOException {
        cleanup(game, null);
        Path dir = runDir(game);
        Files.createDirectories(dir);
        Path copy = dir.resolve("helper-" + ProcessHandle.current().pid() + "-" + Long.toHexString(System.nanoTime()) + ".jar");
        Files.copy(self, copy, StandardCopyOption.REPLACE_EXISTING);
        List<String> cmd = new ArrayList<>(List.of(java(), "-Xmx256m", "-Djava.awt.headless=false", "-cp",
                copy.toAbsolutePath() + (gson == null || gson.equals(self) ? "" : File.pathSeparator + gson.toAbsolutePath()),
                "com.slowzupdater.core.Helper", mode, planFile.toString(), window ? "window" : "-"));
        return cmd;
    }
}
