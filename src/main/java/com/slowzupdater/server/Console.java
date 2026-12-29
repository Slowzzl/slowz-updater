package com.slowzupdater.server;

import com.slowzupdater.core.Applier;
import com.slowzupdater.core.Checker;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.ModJar;
import com.slowzupdater.core.Data.Plan;
import com.slowzupdater.core.Data.State;
import com.slowzupdater.core.Data.Version;
import com.slowzupdater.core.L;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The server's console before it loads: lists the updates with numbers and reads the answer typed in the panel's
 * console. Nobody answering in time never blocks the server: it goes on with the configured default.
 */
public final class Console {
    private static final PrintStream OUT = System.out;

    private Console() {}

    private static void say(String s) {
        for (String line : s.split("\n")) OUT.println("[SlowzUpdater] " + line);
        OUT.flush();
    }

    private static Config setup(Path game) {
        Config cfg = Config.load(game);
        L.setLang(cfg.language.isBlank() ? "pt_br" : cfg.language);
        Checker.side = "server";
        return cfg;
    }

    /**
     * Called by {@link Launcher} (slowzupdater-server.jar as the start file): updates are put in place right away,
     * because nothing is loaded yet.
     * @return {server jar to start, launch mode}; a null jar when none was found
     */
    public static String[] launcher(Path game, Path self, String[] args) {
        Config cfg = setup(game);
        Path pending = Plan.pending(game);
        if (Files.exists(pending)) {
            try {
                say(L.t("c_pending"));
                Plan p = Plan.read(pending);
                report(Applier.apply(p, 5, Console::say), p.items.size());
                Files.deleteIfExists(pending);
            } catch (Exception e) {
                say(L.t("c_fail", e.getMessage()));
            }
        }
        try {
            List<Item> chosen = interact(cfg, game, mcVersion(game));
            if (!chosen.isEmpty()) {
                say(L.t("c_apply", chosen.size()));
                report(Applier.apply(plan(game, chosen), 5, Console::say), chosen.size());
            }
        } catch (Exception e) {
            say(L.t("c_fail", e.getMessage()));
        }
        selfUpdate(game, self);
        Path jar = serverJar(game, self, cfg.serverJar);
        if (jar == null) say(L.t("c_nojar"));
        return new String[]{jar == null ? null : jar.toString(), cfg.serverLaunch};
    }

    /**
     * Called from inside Fabric when the server was started the usual way (the jar only in mods/): the mods are
     * already loaded, so the chosen files are downloaded now and put in place when the server shuts down.
     */
    public static void inMods(Path game, String mc) {
        Config cfg = setup(game);
        try {
            List<Item> chosen = interact(cfg, game, mc);
            if (chosen.isEmpty()) return;
            for (Item it : chosen) {
                try {
                    Applier.stage(game, it, null);
                } catch (Exception e) {
                    say(L.t("c_fail", it.name + ": " + e.getMessage()));
                }
            }
            Plan p = plan(game, chosen);
            p.write(Plan.pending(game));
            say(L.t("c_later"));
            say(L.t("c_tip"));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    Plan q = Plan.read(Plan.pending(game));
                    List<String> errors = Applier.apply(q, 0, s -> {});
                    // what is left (files Windows still holds) stays queued for the next start
                    if (errors.isEmpty()) Files.deleteIfExists(Plan.pending(game));
                    else q.write(Plan.pending(game));
                    report(errors, q.items.size());
                } catch (Exception ignored) {
                }
            }, "slowzupdater-exit"));
        } catch (Exception e) {
            say(L.t("c_fail", e.getMessage()));
        }
    }

    private static Plan plan(Path game, List<Item> items) {
        Plan p = new Plan();
        p.pid = ProcessHandle.current().pid();
        p.gameDir = game.toString();
        p.workDir = game.toString();
        p.lang = L.lang();
        p.items = new ArrayList<>(items);
        p.packIndex = lastIndex;
        return p;
    }

    private static void report(List<String> errors, int total) {
        for (String e : errors) say(L.t("c_fail", e));
        say(L.t("c_done", total - errors.size()));
    }

    private static java.util.Map<String, java.util.Map<String, String>> lastIndex = new java.util.HashMap<>();

    // ------------------------------------------------------------------ the conversation
    static List<Item> interact(Config cfg, Path game, String mc) throws IOException {
        say(L.t("c_head", Version.V));
        State st = State.load(game);
        Checker.Result r = Checker.check(cfg, st, game, mc, ModJar.scan(game), false, s -> {});
        for (String e : r.errors) say(L.t("c_fail", e));
        if (r.items.isEmpty()) {
            say(L.t("c_none", r.scanned));
            return List.of();
        }
        List<Item> items = new ArrayList<>(r.items);
        lastIndex = r.packIndex;
        boolean first = true;
        print(items, r.scanned);
        say(L.t("c_help"));
        while (true) {
            int wait = first ? cfg.serverWaitSeconds : 600;
            boolean all = cfg.serverDefault.equalsIgnoreCase("all");
            say(L.t("c_wait", wait, L.t(all ? "c_def_all" : "c_def_skip")));
            String line = readLine(wait);
            if (line == null) {
                say(L.t("c_timeout", L.t(all ? "c_def_all" : "c_def_skip")));
                return all ? defaults(items) : List.of();
            }
            first = false;
            String l = line.trim().toLowerCase(Locale.ROOT);
            String cmd = l.split("\\s+")[0];
            switch (cmd) {
                case "", "pular", "skip", "n", "nao", "não", "no" -> {
                    return List.of();
                }
                case "tudo", "todos", "all", "s", "sim", "y", "yes" -> {
                    return defaults(items);
                }
                case "lista", "list", "l" -> print(items, r.scanned);
                case "ajuda", "help", "?" -> say(L.t("c_help"));
                case "ignorar", "ignore" -> {
                    List<Item> picked = numbers(l.substring(cmd.length()), items);
                    for (Item it : picked) {
                        if (!cfg.ignored.contains(it.key())) cfg.ignored.add(it.key());
                        say(L.t("c_ignored", it.name + " " + it.newVersion));
                    }
                    items.removeAll(picked);
                    cfg.save(game);
                    if (items.isEmpty()) return List.of();
                    print(items, r.scanned);
                }
                case "reinstalar", "reinstall" -> {
                    if (cfg.packs.isEmpty()) {
                        say(L.t("err_no_packs"));
                        continue;
                    }
                    say(L.t("loading_full"));
                    Checker.Result full = Checker.check(cfg, st, game, mc, ModJar.scan(game), true, s -> {});
                    for (String e : full.errors) say(L.t("c_fail", e));
                    items = new ArrayList<>();
                    for (Item it : full.items) if (it.pack) items.add(it);
                    lastIndex = full.packIndex;
                    print(items, r.scanned);
                }
                default -> {
                    List<Item> picked = numbers(l, items);
                    if (!picked.isEmpty()) return picked;
                    if (!l.matches("[0-9 ,\\-]+")) say(L.t("c_unknown", line.trim()));
                }
            }
        }
    }

    private static List<Item> defaults(List<Item> items) {
        List<Item> out = new ArrayList<>();
        for (Item it : items) if (it.selected && !it.manual()) out.add(it);
        return out;
    }

    /** "1 3 5-8", "2,4" -> those items (site-only ones are left out with a note) */
    private static List<Item> numbers(String s, List<Item> items) {
        Set<Integer> idx = new LinkedHashSet<>();
        Matcher m = Pattern.compile("(\\d+)(?:\\s*-\\s*(\\d+))?").matcher(s);
        while (m.find()) {
            int a = Integer.parseInt(m.group(1)), b = m.group(2) == null ? a : Integer.parseInt(m.group(2));
            for (int i = Math.min(a, b); i <= Math.max(a, b) && i - Math.min(a, b) < 1000; i++) {
                if (i < 1 || i > items.size()) say(L.t("c_bad_num", i));
                else idx.add(i - 1);
            }
        }
        List<Item> out = new ArrayList<>();
        for (int i : idx) {
            Item it = items.get(i);
            if (it.manual()) say((i + 1) + ") " + it.name + ": " + L.t("c_manual") + " " + (it.manualUrl == null ? "" : it.manualUrl));
            else out.add(it);
        }
        return out;
    }

    private static String cut(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, n - 1) + "~";
    }

    private static void print(List<Item> items, int scanned) {
        say(L.t("c_found", items.size(), scanned));
        int w = String.valueOf(items.size()).length();
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            String from = it.oldVersion == null ? L.t("c_new") : it.oldVersion;
            String to = it.remove ? L.t("c_remove") : it.manual() ? L.t("c_manual") : it.newVersion;
            String mark = it.manual() ? " " : it.selected ? "*" : " ";
            String extra = it.channel != null && !it.channel.isEmpty() && !it.channel.equals("release") ? " [" + it.channel + "]" : "";
            say(String.format("%" + w + "d) %s %-34s %s -> %s  (%s)%s", i + 1, mark, cut(it.name, 34), cut(from, 28), cut(to, 34), it.source, extra));
        }
    }

    /**
     * One line from the console, waiting at most seconds. Reads only bytes that are already there, one at a time, so
     * nothing typed after the answer is taken from the server's own console.
     */
    static String readLine(int seconds) {
        if (seconds <= 0) return null;
        long end = System.currentTimeMillis() + seconds * 1000L;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try {
            while (System.currentTimeMillis() < end) {
                while (System.in.available() > 0) {
                    int c = System.in.read();
                    if (c < 0) return null;
                    if (c == '\n') return b.toString(StandardCharsets.UTF_8).replace("\r", "");
                    b.write(c);
                    end = Math.max(end, System.currentTimeMillis() + 60_000);
                }
                Thread.sleep(100);
            }
        } catch (IOException | InterruptedException e) {
            return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ files
    /** The Minecraft version, from the files the vanilla server and Fabric's launcher leave in the folder. */
    static String mcVersion(Path game) {
        Pattern v = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)");
        String best = null;
        for (Path dir : List.of(game.resolve("versions"), game.resolve(".fabric").resolve("server"))) {
            if (!Files.isDirectory(dir)) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) {
                    Matcher m = v.matcher(p.getFileName().toString());
                    if (m.lookingAt() && (best == null || Version.compare(m.group(1), best) > 0)) best = m.group(1);
                }
            } catch (IOException ignored) {
            }
        }
        return best == null ? "1.21.1" : best;
    }

    static Path serverJar(Path game, Path self, String configured) {
        if (configured != null && !configured.isBlank()) {
            Path p = game.resolve(configured);
            if (Files.isRegularFile(p)) return p;
        }
        return Launcher.findServerJar(game, self);
    }

    /** Keeps the start file (slowzupdater-server.jar) on the same version as the mod in mods/. */
    private static void selfUpdate(Path game, Path self) {
        try {
            if (self == null || !Files.isRegularFile(self) || self.getParent().equals(game.resolve("mods"))) return;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(game.resolve("mods"), "slowzupdater-*.jar")) {
                for (Path p : ds) {
                    ModJar m = ModJar.read(p);
                    if (m == null || !"slowzupdater".equals(m.id) || Version.compare(m.version, Version.V) <= 0) continue;
                    Path tmp = self.resolveSibling(self.getFileName() + ".new");
                    Files.copy(p, tmp, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(tmp, self, StandardCopyOption.REPLACE_EXISTING);
                    say(L.t("c_self"));
                    return;
                }
            }
        } catch (Exception ignored) {
            // Windows keeps the running jar locked: it is replaced next time
        }
    }
}
