package com.slowzupdater.fabric;

import com.google.gson.Gson;
import com.slowzupdater.core.Checker;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.LocalMod;
import com.slowzupdater.core.Data.Plan;
import com.slowzupdater.core.Data.State;
import com.slowzupdater.core.Helper;
import com.slowzupdater.core.L;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared state of the running game (no Minecraft classes: also used before Minecraft loads). */
public final class Game {
    public static final Logger LOG = LoggerFactory.getLogger("SlowzUpdater");
    static Config cfg;
    static State st;
    static volatile CompletableFuture<Checker.Result> check;
    static volatile Checker.Result last;
    static volatile String status = "";
    /** chosen in the menu panel, put in place when the game closes */
    static final List<Item> pendingExit = new CopyOnWriteArrayList<>();
    static final Map<String, Map<String, String>> pendingIndex = new HashMap<>();
    static volatile boolean restarting;
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "slowzupdater");
        t.setDaemon(true);
        return t;
    });

    private Game() {}

    static synchronized void init() {
        if (cfg != null) return;
        Path d = dir();
        cfg = Config.load(d);
        st = State.load(d);
        L.setLang(lang());
    }

    static Path dir() {
        return FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
    }

    static String mc() {
        return FabricLoader.getInstance().getModContainer("minecraft").map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("1.21.1");
    }

    /** The game's language, from options.txt (Minecraft has not loaded yet when this is first needed). */
    static String lang() {
        try {
            for (String line : Files.readAllLines(dir().resolve("options.txt"), StandardCharsets.UTF_8))
                if (line.startsWith("lang:")) return line.substring(5).trim();
        } catch (Exception ignored) {
        }
        return Locale.getDefault().getLanguage().equals("pt") ? "pt_br" : "en_us";
    }

    static List<LocalMod> mods() {
        List<LocalMod> out = new ArrayList<>();
        Path mods = dir().resolve("mods");
        for (ModContainer c : FabricLoader.getInstance().getAllMods()) {
            try {
                if (c.getOrigin().getKind() != ModOrigin.Kind.PATH) continue;
                for (Path p : c.getOrigin().getPaths()) {
                    Path a = p.toAbsolutePath().normalize();
                    if (a.getParent() != null && a.getParent().equals(mods))
                        out.add(new LocalMod("mods/" + a.getFileName(), c.getMetadata().getName(), c.getMetadata().getVersion().getFriendlyString(), c.getMetadata().getId()));
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    static synchronized CompletableFuture<Checker.Result> check(boolean full) {
        if (!full && check != null && !check.isDone()) return check;
        CompletableFuture<Checker.Result> f = CompletableFuture.supplyAsync(() -> {
            Checker.Result r = Checker.check(cfg, st, dir(), mc(), mods(), full, s -> status = s);
            if (!full) last = r;
            if (!r.errors.isEmpty()) LOG.warn("SlowzUpdater: {}", String.join(" | ", r.errors));
            return r;
        }, POOL);
        if (!full) check = f;
        return f;
    }

    /** Every mod and where it can update from, for the per-mod sources screen. */
    static CompletableFuture<List<Checker.ModInfo>> discover() {
        return CompletableFuture.supplyAsync(() -> Checker.discover(cfg, st, dir(), mods(), s -> status = s), POOL);
    }

    /** The command that opened this game, to open it again after updating (works without the launcher). */
    static List<String> relaunchCommand() {
        List<String> cmd = new ArrayList<>();
        boolean win = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        cmd.add(ProcessHandle.current().info().command().orElse(Path.of(System.getProperty("java.home"), "bin", win ? "javaw.exe" : "java").toString()));
        cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        String cp = System.getProperty("java.class.path", "");
        if (!cp.isEmpty()) {
            cmd.add("-cp");
            cmd.add(cp);
        }
        String main = System.getProperty("sun.java.command", "").split(" ")[0];
        // launchers that start through their own wrapper (Prism, MultiMC) hand the arguments over stdin: start Fabric directly
        if (main.isEmpty() || main.endsWith(".jar") || main.startsWith("org.prismlauncher") || main.startsWith("org.multimc") || main.startsWith("org.polymc"))
            main = "net.fabricmc.loader.impl.launch.knot.KnotClient";
        cmd.add(main);
        cmd.addAll(Arrays.asList(FabricLoader.getInstance().getLaunchArguments(false)));
        return cmd;
    }

    static Plan plan(List<Item> items, Map<String, Map<String, String>> packIndex, boolean reopen) {
        Plan p = new Plan();
        p.pid = ProcessHandle.current().pid();
        p.gameDir = dir().toString();
        p.workDir = System.getProperty("user.dir", p.gameDir);
        p.lang = L.lang();
        p.mc = mc();
        p.mods = mods();
        p.items = new ArrayList<>(items);
        if (packIndex != null) p.packIndex = new HashMap<>(packIndex);
        if (reopen) p.relaunch = relaunchCommand();
        return p;
    }

    private static String javaForHelper() {
        String java = ProcessHandle.current().info().command().orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        if (java.toLowerCase(Locale.ROOT).endsWith("java.exe")) {
            Path w = Path.of(java).resolveSibling("javaw.exe");
            if (Files.exists(w)) return w.toString();
        }
        return java;
    }

    private static Path codeSource(Class<?> c) throws Exception {
        return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /** Starts the helper process (see {@link Helper}). With pipe, its stdout stays readable for the answer. */
    static Process helper(String mode, Plan plan, boolean window, boolean pipe) throws IOException {
        Path base = dir().resolve("slowzupdater");
        Path f = base.resolve(mode + "-plan.json");
        plan.write(f);
        Path self;
        try {
            self = FabricLoader.getInstance().getModContainer("slowzupdater").orElseThrow().getOrigin().getPaths().get(0);
        } catch (Exception e) {
            try {
                self = codeSource(Helper.class);
            } catch (Exception e2) {
                throw new IOException("slowzupdater jar not found", e2);
            }
        }
        Path gson;
        try {
            gson = codeSource(Gson.class);
        } catch (Exception e) {
            throw new IOException("gson not found", e);
        }
        List<String> cmd = List.of(javaForHelper(), "-Xmx256m", "-Djava.awt.headless=false", "-cp",
                self.toAbsolutePath() + File.pathSeparator + gson.toAbsolutePath(), "com.slowzupdater.core.Helper", mode, f.toString(), window ? "window" : "-");
        Files.createDirectories(base);
        File log = base.resolve("helper.log").toFile();
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir().toFile());
        pb.redirectError(ProcessBuilder.Redirect.appendTo(log));
        if (!pipe) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(log));
        LOG.info("SlowzUpdater: starting helper ({})", mode);
        return pb.start();
    }

    /** Remembers the queue on disk too, so a crash or a killed game still applies it on the next launch. */
    static void savePending() {
        try {
            Path f = Plan.pending(dir());
            if (pendingExit.isEmpty()) Files.deleteIfExists(f);
            else plan(pendingExit, pendingIndex, false).write(f);
        } catch (Exception e) {
            LOG.warn("SlowzUpdater: could not save the queue", e);
        }
    }

    /** Shutdown hook: hands the queue to the helper, which waits for this process to end and then puts the files in place. */
    static void onExit() {
        if (restarting || pendingExit.isEmpty()) return;
        try {
            helper("apply", plan(pendingExit, pendingIndex, false), false, false);
        } catch (Exception e) {
            LOG.warn("SlowzUpdater: could not start the helper; the updates are applied on the next launch", e);
        }
    }
}
