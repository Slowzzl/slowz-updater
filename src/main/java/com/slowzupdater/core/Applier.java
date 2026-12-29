package com.slowzupdater.core;

import com.slowzupdater.core.Data.Hashes;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.Net;
import com.slowzupdater.core.Data.Plan;
import com.slowzupdater.core.Data.State;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Downloads updates into slowzupdater/staging and puts them in place, keeping every replaced file in slowzupdater/backup. */
public final class Applier {
    private static final int KEEP_BACKUPS = 3;

    private Applier() {}

    public static Path staging(Path game) {
        return game.resolve("slowzupdater").resolve("staging");
    }

    /** Downloads (or extracts from the modpack) one file and checks its hash. Removals and site-only files are skipped. */
    public static void stage(Path game, Item it, LongConsumer progress) throws IOException {
        if (it.remove || it.manual()) return;
        if (it.staged != null && Files.isRegularFile(Path.of(it.staged)) && matches(Path.of(it.staged), it)) return;
        Path dir = staging(game);
        Files.createDirectories(dir);
        Path out = dir.resolve(Integer.toHexString(it.id.hashCode()) + "-" + it.fileName);
        Path tmp = dir.resolve(out.getFileName() + ".part");
        if (it.url.startsWith("zip:")) {
            int bang = it.url.lastIndexOf('!');
            try (ZipFile z = new ZipFile(it.url.substring(4, bang))) {
                ZipEntry e = z.getEntry(it.url.substring(bang + 1));
                if (e == null) throw new NoSuchFileException(it.url.substring(bang + 1));
                try (InputStream in = z.getInputStream(e)) {
                    Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } else {
            Net.download(it.url, tmp, progress);
        }
        if (!matches(tmp, it)) {
            Files.deleteIfExists(tmp);
            throw new IOException(L.t("err_hash", it.name));
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
        it.staged = out.toString();
    }

    static boolean matches(Path f, Item it) throws IOException {
        if (it.sha512 != null && !it.sha512.isEmpty()) return Hashes.of(f, "SHA-512").equalsIgnoreCase(it.sha512);
        if (it.sha1 != null && !it.sha1.isEmpty()) return Hashes.of(f, "SHA-1").equalsIgnoreCase(it.sha1);
        if (it.sha256 != null && !it.sha256.isEmpty()) return Hashes.of(f, "SHA-256").equalsIgnoreCase(it.sha256);
        return Files.size(f) > 0;
    }

    public interface Log {
        void line(String s);
    }

    /**
     * Puts every item in place. Files the game still holds (Windows) are retried for retrySeconds.
     * @return the errors, one line per failed item
     */
    public static List<String> apply(Plan plan, int retrySeconds, Log log) {
        Path game = Path.of(plan.gameDir);
        Path backup = game.resolve("slowzupdater").resolve("backup").resolve(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")));
        List<String> errors = new ArrayList<>();
        int i = 0, n = plan.items.size();
        // a file put in place by this plan is never moved away again by a later item of the same plan (two sources
        // offering the same mod, or a modpack listing a removal of what another item just installed)
        Set<String> placed = new HashSet<>();
        for (Item it : plan.items) {
            i++;
            if (it.remove && it.oldFile != null && placed.contains(it.oldFile)) continue;
            if (!it.remove && it.dest != null && placed.contains(it.dest)) continue;
            try {
                if (!it.remove && !it.manual() && (it.staged == null || !Files.isRegularFile(Path.of(it.staged)))) {
                    log.line(L.t("prog_dl", it.name, i, n));
                    stage(game, it, null);
                }
                if (it.manual()) continue;
                if (it.oldFile != null && !placed.contains(it.oldFile) && (it.remove || !it.oldFile.equals(it.dest)))
                    move(game.resolve(it.oldFile), backup.resolve(it.oldFile), retrySeconds);
                if (!it.remove) {
                    Path d = game.resolve(it.dest);
                    if (Files.exists(d)) move(d, backup.resolve(it.dest), retrySeconds);
                    Files.createDirectories(d.getParent());
                    move(Path.of(it.staged), d, retrySeconds);
                    placed.add(it.dest);
                }
            } catch (Exception e) {
                errors.add(it.name + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            }
        }
        rememberPacks(game, plan);
        pruneBackups(game);
        return errors;
    }

    private static void move(Path src, Path dst, int retrySeconds) throws IOException {
        if (!Files.exists(src)) return;
        Files.createDirectories(dst.getParent());
        long until = System.currentTimeMillis() + retrySeconds * 1000L;
        while (true) {
            try {
                Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (FileSystemException e) {
                if (System.currentTimeMillis() > until) throw e;
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    /** Remembers which files each modpack owns now: its new list plus older files that are still there. */
    private static void rememberPacks(Path game, Plan plan) {
        if (plan.packIndex.isEmpty()) return;
        State st = State.load(game);
        for (Map.Entry<String, Map<String, String>> e : plan.packIndex.entrySet()) {
            Map<String, String> now = new HashMap<>(e.getValue());
            Map<String, String> prev = st.packs.getOrDefault(e.getKey(), Map.of());
            // a pack that changed kind (big zip -> .mrpack) starts a fresh list: the old one is not carried over
            if (!java.util.Objects.equals(prev.get("#kind"), now.get("#kind"))) prev = Map.of();
            for (Map.Entry<String, String> old : prev.entrySet())
                if (!now.containsKey(old.getKey()) && Files.exists(game.resolve(old.getKey()))) now.put(old.getKey(), old.getValue());
            st.packs.put(e.getKey(), now);
        }
        st.save(game);
    }

    private static void pruneBackups(Path game) {
        Path root = game.resolve("slowzupdater").resolve("backup");
        if (!Files.isDirectory(root)) return;
        List<Path> dirs = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) if (Files.isDirectory(p)) dirs.add(p);
        } catch (IOException ignored) {
            return;
        }
        dirs.sort(Comparator.comparing(p -> p.getFileName().toString()));
        for (int k = 0; k < dirs.size() - KEEP_BACKUPS; k++) deleteTree(dirs.get(k));
    }

    static void deleteTree(Path p) {
        try (Stream<Path> s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(x -> {
                try {
                    Files.deleteIfExists(x);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
