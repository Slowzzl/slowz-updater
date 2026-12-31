package com.slowzupdater.server;

import com.slowzupdater.core.Applier;
import com.slowzupdater.core.Checker;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.ModJar;
import com.slowzupdater.core.Data.Plan;
import com.slowzupdater.core.Data.State;
import com.slowzupdater.core.Data.Version;
import com.slowzupdater.core.HelperLaunch;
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
        } catch (Stop stop) {
            System.exit(0);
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
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path pend = Plan.pending(game);
        if (!windows && Files.exists(pend)) {
            // left from a start where the server was killed before it could put them in place
            try {
                say(L.t("c_pending"));
                Plan p = Plan.read(pend);
                report(Applier.apply(p, 0, Console::say), p.items.size());
                Files.deleteIfExists(pend);
                say(L.t("c_next"));
            } catch (Exception e) {
                say(L.t("c_fail", e.getMessage()));
            }
        }
        try {
            List<Item> chosen;
            try {
                chosen = interact(cfg, game, mc);
            } catch (Stop stop) {
                System.exit(0);
                return;
            }
            if (chosen.isEmpty()) return;
            if (!windows) {
                // Linux / macOS let files of a running server be swapped: in place now, so a killed server loses nothing
                say(L.t("c_apply", chosen.size()));
                report(Applier.apply(plan(game, chosen), 0, Console::say), chosen.size());
                say(L.t("c_next"));
                return;
            }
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
            // Windows keeps every jar of a running server locked (this updater's own too): a helper process,
            // started from a copy of this jar, waits for the server to end and then puts the files in place
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    Path planFile = game.resolve("slowzupdater").resolve("apply-plan.json");
                    Plan q = Plan.read(Plan.pending(game));
                    q.pid = ProcessHandle.current().pid();
                    q.relaunch = new ArrayList<>();
                    q.write(planFile);
                    Path self = Path.of(Console.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                    Path gson = Path.of(com.google.gson.Gson.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                    ProcessBuilder pb = new ProcessBuilder(HelperLaunch.command(game, self, gson, "apply", planFile, false)).directory(game.toFile());
                    java.io.File log = game.resolve("slowzupdater").resolve("helper.log").toFile();
                    pb.redirectErrorStream(true);
                    pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log));
                    pb.start();
                } catch (Exception e) {
                    say(L.t("c_fail", e.getMessage()));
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

    /** The player typed "parar": the server must not start at all. */
    static final class Stop extends RuntimeException {
        Stop() {
            super("stop", null, false, false);
        }
    }

    private static List<Checker.ModInfo> modList = List.of();
    private static boolean noTimer;

    static List<Item> interact(Config cfg, Path game, String mc) throws IOException {
        say(L.t("c_head", Version.V));
        State st = State.load(game);
        Checker.Result r = Checker.check(cfg, st, game, mc, ModJar.scan(game), false, s -> {});
        List<Item> items = show(r);
        boolean first = true;
        if (r.unconfigured) say(L.t("c_setup"));
        else if (items.isEmpty()) return List.of();
        say(L.t("c_help"));
        while (true) {
            // the countdown only runs until someone types something; after that it waits for as long as it takes
            int wait = first && !noTimer ? cfg.serverWaitSeconds : -1;
            boolean all = cfg.serverDefault.equalsIgnoreCase("all") && !items.isEmpty();
            if (wait < 0) say(L.t("c_wait_free"));
            else say(L.t("c_wait", wait, L.t(all ? "c_def_all" : "c_def_skip")));
            String line = readLine(wait);
            if (line == null) {
                say(L.t("c_timeout", L.t(all ? "c_def_all" : "c_def_skip")));
                return all ? defaults(items) : List.of();
            }
            first = false;
            String raw = line.trim(), l = raw.toLowerCase(Locale.ROOT);
            // a link pasted alone is a modpack to add
            if (l.startsWith("http://") || l.startsWith("https://") || l.startsWith("github.com/")) {
                raw = "modpack " + raw;
                l = raw.toLowerCase(Locale.ROOT);
            }
            String cmd = l.split("\\s+")[0], rest = raw.length() > cmd.length() ? raw.substring(cmd.length()).trim() : "";
            switch (cmd) {
                case "esperar", "wait", "pausar", "pause" -> {
                    noTimer = true;
                    say(L.t("c_timer_off"));
                }
                case "", "pular", "skip", "n", "nao", "não", "no" -> {
                    return List.of();
                }
                case "parar", "stop", "sair", "quit" -> {
                    say(L.t("c_stopped"));
                    throw new Stop();
                }
                case "tudo", "todos", "all", "s", "sim", "y", "yes" -> {
                    return defaults(items);
                }
                case "lista", "list", "l" -> print(items, r.scanned);
                case "ajuda", "help", "?" -> say(L.t("c_help"));
                case "conferir", "check", "procurar" -> {
                    r = Checker.check(cfg, st, game, mc, ModJar.scan(game), false, s -> {});
                    items = show(r);
                    if (r.unconfigured) say(L.t("c_setup"));
                }
                case "modpack" -> {
                    if (rest.isEmpty()) {
                        List<Item> pk = new ArrayList<>();
                        for (Item it : items) if (it.pack && !it.manual()) pk.add(it);
                        if (pk.isEmpty()) say(L.t(cfg.packs.isEmpty() ? "c_no_pack" : "c_pack_same"));
                        else return pk;
                    } else {
                        String link = normPack(rest);
                        if (!cfg.packs.contains(link)) cfg.packs.add(link);
                        cfg.save(game);
                        say(L.t("c_pack_added", link));
                        say(L.t("c_looking"));
                        r = Checker.check(cfg, st, game, mc, ModJar.scan(game), false, s -> {});
                        items = show(r);
                    }
                }
                case "modpacks" -> {
                    for (int i = 0; i < cfg.packs.size(); i++) say((i + 1) + ") " + cfg.packs.get(i));
                    if (cfg.packs.isEmpty()) say(L.t("c_no_pack"));
                }
                case "remover", "remove" -> {
                    // remover modpack N
                    Matcher m = Pattern.compile("(\\d+)").matcher(rest);
                    if (m.find() && Integer.parseInt(m.group(1)) >= 1 && Integer.parseInt(m.group(1)) <= cfg.packs.size()) {
                        say(L.t("c_pack_removed", cfg.packs.remove(Integer.parseInt(m.group(1)) - 1)));
                        cfg.save(game);
                    } else say(L.t("c_unknown", raw));
                }
                case "modo", "mode" -> {
                    String v = rest.toLowerCase(Locale.ROOT);
                    if (v.startsWith("mod") || v.startsWith("jar") || v.startsWith("indiv")) cfg.packMode = "mods";
                    else if (v.startsWith("pack") || v.startsWith("inteiro") || v.startsWith("whole")) cfg.packMode = "pack";
                    if (!v.isEmpty()) {
                        cfg.save(game);
                        r = Checker.check(cfg, st, game, mc, ModJar.scan(game), false, s -> {});
                        items = show(r);
                    }
                    say(L.t("mods".equals(cfg.packMode) ? "c_mode_mods" : "c_mode_pack"));
                }
                case "chave", "key" -> {
                    cfg.curseforgeKey = rest;
                    cfg.save(game);
                    say(L.t(rest.isEmpty() ? "c_key_cleared" : "c_key_set"));
                }
                case "fontes", "sources" -> {
                    say(L.t("c_discover"));
                    modList = Checker.discover(cfg, st, game, ModJar.scan(game), s -> {});
                    printMods(cfg);
                }
                case "fonte", "source" -> {
                    if (rest.isEmpty() || rest.matches("\\d+(-\\d+)?") || modList.isEmpty()) {
                        if (modList.isEmpty()) {
                            say(L.t("c_discover"));
                            modList = Checker.discover(cfg, st, game, ModJar.scan(game), s -> {});
                        }
                        if (rest.isEmpty() || rest.matches("\\d+(-\\d+)?")) {
                            printMods(cfg);
                            continue;
                        }
                    }
                    setSource(cfg, game, rest);
                }
                case "ignorar", "ignore" -> {
                    List<Item> picked = numbers(l.substring(cmd.length()), items);
                    for (Item it : picked) {
                        if (!cfg.ignored.contains(it.key())) cfg.ignored.add(it.key());
                        say(L.t("c_ignored", it.name + " " + it.newVersion));
                    }
                    items.removeAll(picked);
                    cfg.save(game);
                    print(items, r.scanned);
                }
                case "reinstalar", "reinstall" -> {
                    if (cfg.packs.isEmpty()) {
                        say(L.t("c_no_pack"));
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
                    if (!l.matches("[0-9 ,\\-]+")) say(L.t("c_unknown", raw));
                }
            }
        }
    }

    /** GitHub links become owner/repo, so the same modpack is not added twice. */
    private static String normPack(String link) {
        Matcher m = Pattern.compile("^(?i)(?:https?://)?(?:www\\.)?github\\.com/([^/\\s]+)/([^/\\s#?]+?)(?:\\.git)?(?:/.*)?$").matcher(link.trim());
        return m.matches() ? m.group(1) + "/" + m.group(2) : link.trim();
    }

    /** Prints a check: errors, the modpacks with their versions, and the numbered list. */
    private static List<Item> show(Checker.Result r) {
        for (String e : r.errors) say(L.t("c_fail", e));
        lastIndex = r.packIndex;
        for (Checker.PackInfo p : r.packs) {
            String from = p.oldVersion == null || p.oldVersion.isEmpty() ? "?" : p.oldVersion;
            String to = p.newVersion == null || p.newVersion.isEmpty() ? "?" : p.newVersion;
            say(p.newer() ? L.t("c_pack_line", p.name, from, to, p.changes) : L.t("c_pack_ok", p.name, from));
        }
        List<Item> items = new ArrayList<>(r.items);
        if (r.unconfigured) return items;
        if (items.isEmpty()) say(L.t("c_none", r.scanned));
        else print(items, r.scanned);
        return items;
    }

    private static void printMods(Config cfg) {
        int w = String.valueOf(modList.size()).length();
        for (int i = 0; i < modList.size(); i++) {
            Checker.ModInfo m = modList.get(i);
            String src = m.source.isEmpty() ? L.t("c_src_none") : m.source;
            String has = (m.modrinth ? " Modrinth" : "") + (m.curseforge ? " CurseForge" : "");
            say(String.format("%" + w + "d) %-34s %-18s %s: %s%s", i + 1, cut(m.name, 34), cut(m.version, 18), L.t("c_src"), src,
                    has.isEmpty() ? "" : "   (" + L.t("c_found_on") + has + ")"));
        }
        say(L.t("c_src_help"));
    }

    /** "fonte 3 modrinth", "fonte 2-5 curseforge", "fonte 7 github:dono/repo", "fonte 9 url:https://...", "fonte todos modrinth", "fonte 4 nenhuma" */
    private static void setSource(Config cfg, Path game, String rest) {
        String[] parts = rest.split("\\s+", 2);
        if (parts.length < 2) {
            say(L.t("c_src_help"));
            return;
        }
        String target = parts[0].toLowerCase(Locale.ROOT), src = parts[1].trim();
        String low = src.toLowerCase(Locale.ROOT);
        if (low.equals("nenhuma") || low.equals("none") || low.equals("off") || low.equals("desligar")) src = "off";
        else if (low.equals("modrinth") || low.equals("mr")) src = "modrinth";
        else if (low.equals("curseforge") || low.equals("cf")) src = "curseforge";
        else if (low.matches("(https?://)?(www\\.)?github\\.com/.*") || src.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\\s+\\S+)?")) {
            String[] rp = src.replaceFirst("^(?i)(https?://)?(www\\.)?github\\.com/", "").split("\\s+", 2);
            String[] seg = rp[0].split("/");
            if (seg.length < 2) {
                say(L.t("c_src_help"));
                return;
            }
            src = "github:" + seg[0] + "/" + seg[1].replaceAll("\\.git$", "") + (rp.length > 1 ? "#" + rp[1].trim() : "");
        }
        else if (low.startsWith("http://") || low.startsWith("https://")) src = "url:" + src;
        else if (!low.startsWith("github:") && !low.startsWith("url:")) {
            say(L.t("c_src_help"));
            return;
        }
        if (target.equals("todos") || target.equals("all")) {
            if (!src.equals("modrinth") && !src.equals("curseforge") && !src.equals("off")) {
                say(L.t("c_src_all_only"));
                return;
            }
            cfg.defaultSource = src.equals("off") ? "" : src;
            cfg.save(game);
            say(L.t("c_src_all", cfg.defaultSource.isEmpty() ? L.t("c_src_none") : cfg.defaultSource));
            return;
        }
        if (modList.isEmpty()) {
            say(L.t("c_src_list_first"));
            return;
        }
        Matcher m = Pattern.compile("(\\d+)(?:-(\\d+))?").matcher(target);
        if (!m.matches()) {
            say(L.t("c_src_help"));
            return;
        }
        int a = Integer.parseInt(m.group(1)), b = m.group(2) == null ? a : Integer.parseInt(m.group(2));
        for (int i = Math.min(a, b); i <= Math.max(a, b); i++) {
            if (i < 1 || i > modList.size()) {
                say(L.t("c_bad_num", i));
                continue;
            }
            Checker.ModInfo mi = modList.get(i - 1);
            cfg.modSources.put(mi.key, src);
            mi.source = src;
            say(L.t("c_src_set", mi.name, src));
        }
        cfg.save(game);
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
            String to = it.remove ? L.t("client-only".equals(it.channel) ? "c_remove_side" : "c_remove") : it.manual() ? L.t("c_manual") : it.newVersion;
            String mark = it.manual() ? " " : it.selected ? "*" : " ";
            String extra = it.channel != null && !it.channel.isEmpty() && !it.channel.equals("release") && !it.remove ? " [" + it.channel + "]" : "";
            say(String.format("%" + w + "d) %s %-34s %s -> %s  (%s)%s", i + 1, mark, cut(it.name, 34), cut(from, 28), cut(to, 34), it.source, extra));
        }
    }

    /**
     * One line from the console, waiting at most seconds. Reads only bytes that are already there, one at a time, so
     * nothing typed after the answer is taken from the server's own console.
     */
    static String readLine(int seconds) {
        if (seconds == 0) return null;
        long end = seconds < 0 ? Long.MAX_VALUE : System.currentTimeMillis() + seconds * 1000L;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try {
            while (System.currentTimeMillis() < end) {
                while (System.in.available() > 0) {
                    int c = System.in.read();
                    if (c < 0) return null;
                    if (c == '\n') return b.toString(StandardCharsets.UTF_8).replace("\r", "");
                    b.write(c);
                    if (end != Long.MAX_VALUE) end = Math.max(end, System.currentTimeMillis() + 60_000);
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
                    if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
                        selfUpdateAtExit(game, self, p);
                        return;
                    }
                    // Linux / macOS: a new file moved over the old one; this Java keeps reading the old (unlinked) one
                    Path tmp = self.resolveSibling(self.getFileName() + ".new");
                    Files.copy(p, tmp, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(tmp, self, StandardCopyOption.REPLACE_EXISTING);
                    say(L.t("c_self"));
                    return;
                }
            }
        } catch (Exception e) {
            say(L.t("c_fail", e.getMessage()));
        }
    }

    /**
     * Windows keeps the start jar locked while the server runs from it: a copy of the new jar is staged now, and when
     * the server ends a helper (run from another copy) waits for this Java to exit and swaps the start jar.
     */
    private static void selfUpdateAtExit(Path game, Path self, Path newer) throws IOException {
        Path staged = com.slowzupdater.core.Applier.staging(game).resolve("start-" + newer.getFileName());
        Files.createDirectories(staged.getParent());
        Files.copy(newer, staged, StandardCopyOption.REPLACE_EXISTING);
        say(L.t("c_self_later"));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Item it = new Item();
                it.id = "self:start-jar";
                it.name = "SlowzUpdater (" + self.getFileName() + ")";
                String rel = game.relativize(self).toString().replace('\\', '/');
                it.oldFile = rel;
                it.dest = rel;
                it.fileName = self.getFileName().toString();
                it.staged = staged.toString();
                it.url = "file:" + staged;
                Plan p = plan(game, List.of(it));
                p.relaunch = new ArrayList<>();
                Path planFile = game.resolve("slowzupdater").resolve("self-plan.json");
                p.write(planFile);
                Path gson = Path.of(com.google.gson.Gson.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                ProcessBuilder pb = new ProcessBuilder(HelperLaunch.command(game, self, gson, "apply", planFile, false)).directory(game.toFile());
                pb.redirectErrorStream(true);
                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(game.resolve("slowzupdater").resolve("helper.log").toFile()));
                pb.start();
            } catch (Exception ignored) {
            }
        }, "slowzupdater-self"));
    }
}
