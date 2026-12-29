package com.slowzupdater.fabric;

import com.slowzupdater.core.Checker;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.Plan;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs in the first seconds of the launch, before Minecraft loads anything heavy. If something new turned up it opens
 * the choice window; when the player picks updates, this process closes at once and the helper updates and reopens
 * the game, so a slow PC never loads the whole game twice.
 */
public final class PreLaunch implements PreLaunchEntrypoint {
    @Override
    public void onPreLaunch() {
        try {
            run();
        } catch (Throwable t) {
            Game.LOG.warn("SlowzUpdater: the check before the game failed, opening normally", t);
        }
    }

    private static void run() throws Exception {
        if (net.fabricmc.loader.api.FabricLoader.getInstance().getEnvironmentType() == net.fabricmc.api.EnvType.SERVER) {
            // started by slowzupdater-server.jar: the console already ran before anything loaded
            if (System.getProperty("slowzupdater.launched") == null) com.slowzupdater.server.Console.inMods(Game.dir(), Game.mc());
            return;
        }
        Game.init();
        Path game = Game.dir();
        // a queue from last time that was never applied (game killed or crashed)
        Path pending = Plan.pending(game);
        if (Files.exists(pending)) {
            Plan p = Plan.read(pending);
            Files.move(pending, pending.resolveSibling("pending-old.json"), StandardCopyOption.REPLACE_EXISTING);
            if (!p.items.isEmpty()) {
                p.pid = ProcessHandle.current().pid();
                p.relaunch = Game.relaunchCommand();
                Game.helper("apply", p, true, false);
                Runtime.getRuntime().halt(0);
            }
        }
        if (!Game.cfg.checkOnLaunch) return;
        CompletableFuture<Checker.Result> f = Game.check(false);
        Checker.Result r;
        try {
            r = f.get(Math.max(1, Game.cfg.launchTimeoutSeconds), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            Game.LOG.info("SlowzUpdater: still checking, the result will be in the main menu");
            return;
        }
        if (!Game.cfg.askOnLaunch) return;
        // with no source chosen yet the window opens anyway: it is where sources are added
        if (!r.unconfigured) {
            if (r.items.isEmpty()) return;
            // the window opens again only when something it has not shown yet turns up
            boolean fresh = false;
            for (Item i : r.items) if (!Game.st.prompted.contains(i.key())) fresh = true;
            if (!fresh) return;
        }
        for (Item i : r.items) Game.st.prompted.add(i.key());
        Game.st.save(game);
        List<Item> copies = new ArrayList<>();
        for (Item i : r.items) copies.add(i.copy());
        Process h = Game.helper("choose", Game.plan(copies, r.packIndex, true), false, true);
        String line;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
            line = br.readLine();
        }
        // the window may have changed the sources: take them, and look again in the background
        Game.cfg = com.slowzupdater.core.Data.Config.load(game);
        if (!"UPDATE".equals(line) && !"QUIT".equals(line)) Game.check(false);
        if ("QUIT".equals(line)) {
            Game.LOG.info("SlowzUpdater: the player chose not to open the game");
            Runtime.getRuntime().halt(0);
        }
        if ("UPDATE".equals(line)) {
            Game.LOG.info("SlowzUpdater: closing so the updates can be put in place; the game opens again by itself");
            Runtime.getRuntime().halt(0);
        }
    }
}
