package com.slowzupdater.fabric;

import com.slowzupdater.core.Applier;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Item;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Main menu panel: the updates found, tick what to update, apply when the game closes or restart now. */
public final class UpdaterScreen extends Screen {
    private static final int ROW = 20;
    private final Screen parent;
    private final List<Item> rows = new ArrayList<>();
    private Object shown;
    private boolean full;
    private Map<String, Map<String, String>> fullIndex = new HashMap<>();
    private int scroll, left, w, listTop, listBottom;
    private Component note = Component.empty();
    private volatile boolean busy;

    public UpdaterScreen(Screen parent) {
        super(Component.translatable("slowzupdater.title"));
        this.parent = parent;
        reload();
    }

    private void reload() {
        rows.clear();
        var r = Game.last;
        shown = r;
        full = false;
        if (r != null) for (Item i : r.items) if (!queued(i)) rows.add(i.copy());
    }

    private static boolean queued(Item i) {
        for (Item q : Game.pendingExit) if (q.key().equals(i.key())) return true;
        return false;
    }

    private int visible() {
        return Math.max(1, (listBottom - listTop) / ROW);
    }

    private Button add(String key, Button.OnPress p, int x, int y, int bw) {
        return addRenderableWidget(Button.builder(Component.translatable(key), p).bounds(x, y, bw, 20).build());
    }

    @Override
    protected void init() {
        w = Math.min(width - 16, 600);
        left = (width - w) / 2;
        var lr = Game.last;
        listTop = 38 + (lr == null || full ? 0 : Math.min(2, lr.packs.size()) * 11);
        listBottom = height - 62;
        scroll = Mth.clamp(scroll, 0, Math.max(0, rows.size() - visible()));
        int ya = height - 54, yb = height - 30, gap = 4;
        boolean packs = !Game.cfg.packs.isEmpty();
        int na = packs ? 5 : 4, bw = (w - gap * (na - 1)) / na, x = left;
        Button recheck = add("slowzupdater.btn.check", b -> recheck(), x, ya, bw);
        x += bw + gap;
        add("slowzupdater.btn.all", b -> setAll(true), x, ya, bw);
        x += bw + gap;
        add("slowzupdater.btn.none", b -> setAll(false), x, ya, bw);
        x += bw + gap;
        if (packs) {
            Button re = add("slowzupdater.btn.reinstall", b -> reinstall(), x, ya, bw);
            re.setTooltip(Tooltip.create(Component.translatable("slowzupdater.btn.reinstall.tip")));
            re.active = !busy;
            x += bw + gap;
        }
        add("slowzupdater.btn.sources", b -> minecraft.setScreen(new SourcesScreen(this)), x, ya, bw);
        int bw2 = (w - gap * 2) / 3;
        x = left;
        Button exit = add("slowzupdater.btn.on_exit", b -> applyOnExit(), x, yb, bw2);
        exit.setTooltip(Tooltip.create(Component.translatable("slowzupdater.btn.on_exit.tip")));
        x += bw2 + gap;
        Button now = add("slowzupdater.btn.restart", b -> restartNow(), x, yb, bw2);
        now.setTooltip(Tooltip.create(Component.translatable("slowzupdater.btn.restart.tip")));
        x += bw2 + gap;
        addRenderableWidget(Button.builder(CommonComponents.GUI_BACK, b -> onClose()).bounds(x, yb, bw2, 20).build());
        boolean any = rows.stream().anyMatch(i -> i.selected && !i.manual());
        exit.active = any && !busy;
        now.active = (any || !Game.pendingExit.isEmpty()) && !busy;
        recheck.active = !busy;
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible()); i++) {
            Item it = rows.get(i);
            int y = listTop + (i - scroll) * ROW;
            Button ig = addRenderableWidget(Button.builder(Component.literal("\u2715"), b -> ignore(it)).bounds(left + w - 20, y + 1, 18, 18).build());
            ig.setTooltip(Tooltip.create(Component.translatable("slowzupdater.ignore.tip")));
            String url = it.manual() && it.manualUrl != null ? it.manualUrl : it.page != null ? it.page : it.manualUrl;
            if (url != null && !url.isEmpty()) {
                Button pg = addRenderableWidget(Button.builder(Component.literal("\u2197"), b -> Util.getPlatform().openUri(url)).bounds(left + w - 40, y + 1, 18, 18).build());
                pg.setTooltip(Tooltip.create(Component.translatable(it.manual() ? "slowzupdater.manual.tip" : "slowzupdater.page.tip")));
            }
        }
    }

    @Override
    public void tick() {
        if (!full && !busy && Game.last != shown) {
            reload();
            rebuildWidgets();
        }
    }

    private Component statusLine() {
        if (!note.getString().isEmpty()) return note;
        var f = Game.check;
        if (f != null && !f.isDone()) return Component.literal(Game.status).withStyle(ChatFormatting.GRAY);
        var r = Game.last;
        if (r == null) return Component.empty();
        if (r.unconfigured) return Component.translatable("slowzupdater.unconfigured").withStyle(ChatFormatting.GOLD);
        if (!r.errors.isEmpty()) return Component.translatable("slowzupdater.problems", r.errors.get(0)).withStyle(ChatFormatting.RED);
        return r.items.isEmpty() ? Component.translatable("slowzupdater.none", r.scanned).withStyle(ChatFormatting.GREEN)
                : Component.translatable("slowzupdater.found", r.items.size(), r.scanned).withStyle(ChatFormatting.YELLOW);
    }

    private static String tags(Item it) {
        StringBuilder sb = new StringBuilder();
        if (it.oldFile == null && !it.remove) sb.append(" [").append(Component.translatable("slowzupdater.tag.new").getString()).append(']');
        if (it.reinstall) sb.append(" [").append(Component.translatable("slowzupdater.tag.same").getString()).append(']');
        if (it.channel != null && !it.channel.isEmpty() && !it.channel.equals("release")) sb.append(" [").append(it.channel).append(']');
        if (it.live) sb.append(" [").append(Component.translatable("slowzupdater.tag.live").getString()).append(']');
        return sb.toString();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFFFF);
        Component st = statusLine();
        g.drawCenteredString(font, font.substrByWidth(st, w).getString(), width / 2, 22, st.getStyle().getColor() == null ? 0xFFB0BEC5 : 0xFF000000 | st.getStyle().getColor().getValue());
        var lr = Game.last;
        if (lr != null && !full) {
            int py = 34;
            for (var p : lr.packs) {
                if (py > listTop - 10) break;
                String from = p.oldVersion == null || p.oldVersion.isEmpty() ? "?" : p.oldVersion;
                String to = p.newVersion == null || p.newVersion.isEmpty() ? "?" : p.newVersion;
                Component line = p.newer() ? Component.translatable("slowzupdater.pack_line", p.name, from, to, p.changes)
                        : Component.translatable("slowzupdater.pack_ok", p.name, from);
                g.drawString(font, font.substrByWidth(line, w).getString(), left, py, p.newer() ? 0xFFFFB74D : 0xFF81C784, false);
                py += 11;
            }
        }
        if (rows.isEmpty()) {
            var f = Game.check;
            var lr0 = Game.last;
            Component c = f != null && !f.isDone() ? Component.translatable("slowzupdater.checking")
                    : lr0 != null && lr0.unconfigured ? Component.translatable("slowzupdater.unconfigured.hint") : Component.translatable("slowzupdater.empty");
            g.drawCenteredString(font, c, width / 2, (listTop + listBottom) / 2 - 4, 0xFF9AA3B5);
        }
        int nameX = left + 20, verX = left + (int) (w * 0.40), srcX = left + w - 128;
        Item hovered = null;
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible()); i++) {
            Item it = rows.get(i);
            int y = listTop + (i - scroll) * ROW;
            g.fill(left, y, left + w, y + ROW - 1, (i % 2 == 0) ? 0x40000000 : 0x28000000);
            // tick box
            int bx = left + 5, by = y + 5;
            g.fill(bx, by, bx + 10, by + 10, 0xFF8A93A6);
            g.fill(bx + 1, by + 1, bx + 9, by + 9, it.manual() ? 0xFF3A3F4A : it.selected ? 0xFF3FA34D : 0xFF1E222A);
            if (it.selected && !it.manual()) g.drawString(font, "\u2714", bx + 2, by + 1, 0xFFFFFFFF, false);
            int nameColor = it.manual() ? 0xFFFFB74D : it.remove ? 0xFFEF9A9A : 0xFFFFFFFF;
            g.drawString(font, font.plainSubstrByWidth(it.name + tags(it), verX - nameX - 6), nameX, y + 6, nameColor, false);
            String from = it.oldVersion == null ? Component.translatable("slowzupdater.tag.new").getString() : it.oldVersion;
            String to = it.remove ? Component.translatable("slowzupdater.remove").getString()
                    : it.manual() ? Component.translatable("slowzupdater.manual").getString() : it.newVersion;
            String fromCut = font.plainSubstrByWidth(from, (srcX - verX) / 2 - 10);
            g.drawString(font, fromCut, verX, y + 6, 0xFF9AA3B5, false);
            int ax = verX + font.width(fromCut) + 4;
            g.drawString(font, "\u2192", ax, y + 6, 0xFF6C7488, false);
            g.drawString(font, font.plainSubstrByWidth(to, srcX - ax - 16), ax + 12, y + 6, it.remove ? 0xFFEF9A9A : it.manual() ? 0xFFFFB74D : 0xFF81C784, false);
            g.drawString(font, font.plainSubstrByWidth(it.source == null ? "" : it.source, 84), srcX, y + 6, 0xFF78909C, false);
            if (mx >= left && mx < left + w - 44 && my >= y && my < y + ROW - 1) hovered = it;
        }
        if (rows.size() > visible()) {
            String pg = (scroll + 1) + "-" + Math.min(rows.size(), scroll + visible()) + " / " + rows.size();
            g.drawString(font, pg, left + w - font.width(pg), listBottom + 1, 0xFF6C7488, false);
        }
        if (!Game.pendingExit.isEmpty())
            g.drawString(font, Component.translatable("slowzupdater.queue", Game.pendingExit.size()), left, listBottom + 1, 0xFF4FC3F7, false);
        if (hovered != null) {
            List<Component> tip = new ArrayList<>();
            tip.add(Component.literal(hovered.name).withStyle(ChatFormatting.WHITE));
            tip.add(Component.translatable("slowzupdater.tip.source", hovered.source).withStyle(ChatFormatting.GRAY));
            if (hovered.oldFile != null) tip.add(Component.translatable("slowzupdater.tip.old", hovered.oldFile).withStyle(ChatFormatting.GRAY));
            if (!hovered.remove) tip.add(Component.translatable("slowzupdater.tip.new", hovered.dest).withStyle(ChatFormatting.GRAY));
            if (hovered.size > 0) tip.add(Component.literal(String.format("%.1f MB", hovered.size / 1048576.0)).withStyle(ChatFormatting.DARK_GRAY));
            if (hovered.manual()) tip.add(Component.translatable("slowzupdater.manual.tip").withStyle(ChatFormatting.GOLD));
            g.renderComponentTooltip(font, tip, mx, my);
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (busy || mx < left || mx >= left + w - 44 || my < listTop || my >= listTop + visible() * ROW) return false;
        int i = scroll + (int) ((my - listTop) / ROW);
        if (i < 0 || i >= rows.size()) return false;
        Item it = rows.get(i);
        if (it.manual()) return true;
        it.selected = !it.selected;
        rebuildWidgets();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int ns = Mth.clamp(scroll - (int) Math.signum(sy), 0, Math.max(0, rows.size() - visible()));
        if (ns != scroll) {
            scroll = ns;
            rebuildWidgets();
        }
        return true;
    }

    private void setAll(boolean v) {
        for (Item it : rows) if (!it.manual()) it.selected = v;
        rebuildWidgets();
    }

    private List<Item> chosen() {
        List<Item> c = new ArrayList<>();
        for (Item it : rows) if (it.selected && !it.manual()) c.add(it);
        return c;
    }

    private Map<String, Map<String, String>> index() {
        if (full) return fullIndex;
        var r = Game.last;
        return r == null ? Map.of() : r.packIndex;
    }

    private void recheck() {
        note = Component.empty();
        Game.check(false);
    }

    private void ignore(Item it) {
        if (!Game.cfg.ignored.contains(it.key())) Game.cfg.ignored.add(it.key());
        Game.cfg.save(Game.dir());
        rows.remove(it);
        var r = Game.last;
        if (r != null) r.items.removeIf(x -> x.key().equals(it.key()));
        rebuildWidgets();
    }

    private void reinstall() {
        busy = true;
        note = Component.translatable("slowzupdater.reading_full").withStyle(ChatFormatting.GRAY);
        rebuildWidgets();
        Game.check(true).whenComplete((r, e) -> minecraft.execute(() -> {
            busy = false;
            if (r != null) {
                rows.clear();
                for (Item i : r.items) if (i.pack) rows.add(i.copy());
                full = true;
                fullIndex = r.packIndex;
                note = r.errors.isEmpty() ? Component.translatable("slowzupdater.full_note", rows.size()).withStyle(ChatFormatting.YELLOW)
                        : Component.translatable("slowzupdater.problems", r.errors.get(0)).withStyle(ChatFormatting.RED);
            }
            rebuildWidgets();
        }));
    }

    private void applyOnExit() {
        List<Item> c = chosen();
        if (c.isEmpty()) return;
        busy = true;
        Map<String, Map<String, String>> idx = index();
        List<Item> live = new ArrayList<>(), later = new ArrayList<>();
        for (Item i : c) (i.live ? live : later).add(i);
        for (Item i : later) {
            Game.pendingExit.removeIf(q -> Objects.equals(q.dest, i.dest));
            Game.pendingExit.add(i);
        }
        Game.pendingIndex.putAll(idx);
        Game.savePending();
        rows.removeAll(c);
        note = Component.translatable("slowzupdater.downloading").withStyle(ChatFormatting.GRAY);
        rebuildWidgets();
        CompletableFuture.runAsync(() -> {
            if (!live.isEmpty()) {
                // resource packs and shader packs: in place now, no restart
                Applier.apply(Game.plan(live, idx, false), 0, s -> {});
                minecraft.execute(() -> minecraft.reloadResourcePacks());
                for (Item i : live) if (i.staged != null && Files.exists(Path.of(i.staged))) Game.pendingExit.add(i);
            }
            // download the rest now, so closing the game is quick
            for (Item i : later) {
                try {
                    Applier.stage(Game.dir(), i, null);
                } catch (Exception e) {
                    Game.LOG.warn("SlowzUpdater: download failed for {} (it is retried when the game closes)", i.name, e);
                }
            }
            Game.savePending();
        }).whenComplete((v, e) -> minecraft.execute(() -> {
            busy = false;
            note = Component.translatable(later.isEmpty() ? "slowzupdater.applied_live" : "slowzupdater.queued_note", later.size(), live.size()).withStyle(ChatFormatting.AQUA);
            rebuildWidgets();
        }));
    }

    private void restartNow() {
        List<Item> all = new ArrayList<>(Game.pendingExit);
        for (Item i : chosen()) {
            all.removeIf(q -> Objects.equals(q.dest, i.dest));
            all.add(i);
        }
        if (all.isEmpty()) return;
        Map<String, Map<String, String>> idx = new HashMap<>(Game.pendingIndex);
        idx.putAll(index());
        try {
            Game.helper("apply", Game.plan(all, idx, true), true, false);
        } catch (IOException e) {
            note = Component.translatable("slowzupdater.problems", e.getMessage()).withStyle(ChatFormatting.RED);
            return;
        }
        Game.restarting = true;
        Game.pendingExit.clear();
        Game.savePending();
        minecraft.stop();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    // ------------------------------------------------------------------ sources
    static final class SourcesScreen extends Screen {
        private final UpdaterScreen parent;
        private String input = "", key;
        private Component msg = Component.empty();
        private int left, w;
        private boolean changed;

        SourcesScreen(UpdaterScreen parent) {
            super(Component.translatable("slowzupdater.sources"));
            this.parent = parent;
            this.key = Game.cfg.curseforgeKey;
        }

        private Button toggle(String k, boolean on, Consumer<Boolean> set, int x, int y, int bw) {
            Component label = Component.translatable(k).append(": ").append(on ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF);
            Button b = addRenderableWidget(Button.builder(label, btn -> {
                set.accept(!on);
                changed = true;
                rebuildWidgets();
            }).bounds(x, y, bw, 20).build());
            b.setTooltip(Tooltip.create(Component.translatable(k + ".tip")));
            return b;
        }

        private int listRows() {
            return Math.max(1, (height - 62 - 86) / 20);
        }

        @Override
        protected void init() {
            Config c = Game.cfg;
            w = Math.min(width - 16, 560);
            left = (width - w) / 2;
            int bw = (w - 8) / 3;
            String ds = c.defaultSource.isEmpty() ? "none" : c.defaultSource;
            Button def = addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.default",
                    Component.translatable("slowzupdater.src.kind." + ds)), b -> {
                c.defaultSource = switch (c.defaultSource) {
                    case "" -> "modrinth";
                    case "modrinth" -> "curseforge";
                    default -> "";
                };
                changed = true;
                rebuildWidgets();
            }).bounds(left, 30, bw, 20).build());
            def.setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.default.tip")));
            toggle("slowzupdater.src.ask", c.askOnLaunch, v -> c.askOnLaunch = v, left + bw + 4, 30, bw);
            toggle("slowzupdater.src.launch", c.checkOnLaunch, v -> c.checkOnLaunch = v, left + 2 * (bw + 4), 30, bw);
            Button mode = addRenderableWidget(Button.builder(Component.translatable("mods".equals(c.packMode) ? "slowzupdater.src.mode.mods" : "slowzupdater.src.mode.pack"), b -> {
                c.packMode = "mods".equals(c.packMode) ? "pack" : "mods";
                changed = true;
                rebuildWidgets();
            }).bounds(left + w - 170, 55, 170, 20).build());
            mode.setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.mode.tip")));
            EditBox keyBox = new EditBox(font, left + 150, 57, w - 150 - 176, 16, Component.translatable("slowzupdater.src.cf"));
            keyBox.setMaxLength(128);
            keyBox.setValue(key);
            keyBox.setHint(Component.translatable("slowzupdater.src.cf.hint"));
            keyBox.setResponder(s -> {
                key = s;
                changed = true;
            });
            addRenderableWidget(keyBox);
            List<String[]> list = sources();
            int y = 86;
            for (int i = 0; i < Math.min(list.size(), listRows()); i++) {
                String[] s = list.get(i);
                addRenderableWidget(Button.builder(Component.literal("\u2715"), b -> remove(s)).bounds(left + w - 20, y + i * 20 + 1, 18, 18).build())
                        .setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.remove")));
            }
            EditBox in = new EditBox(font, left, height - 53, w - 2 * 88, 18, Component.translatable("slowzupdater.src.input"));
            in.setMaxLength(400);
            in.setValue(input);
            in.setHint(Component.translatable("slowzupdater.src.input.hint"));
            in.setResponder(s -> input = s);
            addRenderableWidget(in);
            addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.add_github"), b -> addGithub()).bounds(left + w - 172, height - 54, 84, 20).build())
                    .setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.add_github.tip")));
            addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.add_pack"), b -> addPack()).bounds(left + w - 84, height - 54, 84, 20).build())
                    .setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.add_pack.tip")));
            int bw2 = (w - 8) / 3;
            addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.per_mod"), b -> {
                save();
                minecraft.setScreen(new ModSourcesScreen(this));
            }).bounds(left, height - 30, bw2, 20).build()).setTooltip(Tooltip.create(Component.translatable("slowzupdater.src.per_mod.tip")));
            Button clear = addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.clear_ignored", c.ignored.size()), b -> {
                c.ignored.clear();
                changed = true;
                rebuildWidgets();
            }).bounds(left + bw2 + 4, height - 30, bw2, 20).build());
            clear.active = !c.ignored.isEmpty();
            addRenderableWidget(Button.builder(Component.translatable("slowzupdater.src.save"), b -> onClose()).bounds(left + 2 * (bw2 + 4), height - 30, bw2, 20).build());
        }

        /** {kind, value, extra}: kind is "github" or "pack". */
        private List<String[]> sources() {
            List<String[]> out = new ArrayList<>();
            for (Config.GitHub g : Game.cfg.github) out.add(new String[]{"github", g.repo, g.pattern});
            for (String p : Game.cfg.packs) out.add(new String[]{"pack", p, ""});
            return out;
        }

        private void remove(String[] s) {
            if (s[0].equals("github")) Game.cfg.github.removeIf(g -> g.repo.equals(s[1]) && g.pattern.equals(s[2]));
            else Game.cfg.packs.remove(s[1]);
            changed = true;
            rebuildWidgets();
        }

        private void addGithub() {
            String t = input.trim().replaceFirst("^https?://(www\\.)?github\\.com/", "");
            String[] parts = t.split("\\s+");
            String repo = parts[0].replaceAll("\\.git$", "");
            String[] seg = repo.split("/");
            if (seg.length < 2 || !seg[0].matches("[A-Za-z0-9_.-]+") || !seg[1].matches("[A-Za-z0-9_.-]+")) {
                msg = Component.translatable("slowzupdater.src.bad_github").withStyle(ChatFormatting.RED);
                return;
            }
            repo = seg[0] + "/" + seg[1];
            String pattern = parts.length > 1 ? parts[1] : "";
            for (Config.GitHub g : Game.cfg.github) if (g.repo.equalsIgnoreCase(repo) && g.pattern.equals(pattern)) return;
            Game.cfg.github.add(new Config.GitHub(repo, pattern));
            input = "";
            changed = true;
            msg = Component.translatable("slowzupdater.src.added", repo).withStyle(ChatFormatting.GREEN);
            rebuildWidgets();
        }

        private void addPack() {
            String t = input.trim();
            if (!t.startsWith("https://") && !t.startsWith("http://") && !t.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                msg = Component.translatable("slowzupdater.src.bad_pack").withStyle(ChatFormatting.RED);
                return;
            }
            if (!Game.cfg.packs.contains(t)) Game.cfg.packs.add(t);
            input = "";
            changed = true;
            msg = Component.translatable("slowzupdater.src.added", t).withStyle(ChatFormatting.GREEN);
            rebuildWidgets();
        }

        @Override
        public void render(GuiGraphics g, int mx, int my, float pt) {
            super.render(g, mx, my, pt);
            g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFFFF);
            g.drawString(font, Component.translatable("slowzupdater.src.cf"), left, 61, 0xFFB0BEC5, false);
            List<String[]> list = sources();
            int y = 86;
            if (list.isEmpty()) g.drawString(font, Component.translatable("slowzupdater.src.empty"), left, y + 6, 0xFF9AA3B5, false);
            for (int i = 0; i < Math.min(list.size(), listRows()); i++) {
                String[] s = list.get(i);
                int ry = y + i * 20;
                g.fill(left, ry, left + w, ry + 19, (i % 2 == 0) ? 0x40000000 : 0x28000000);
                boolean gh = s[0].equals("github");
                g.drawString(font, gh ? "GitHub" : "Modpack", left + 6, ry + 6, gh ? 0xFFB39DDB : 0xFFFFB74D, false);
                String v = gh ? s[1] + (s[2].isEmpty() ? "" : "   " + s[2]) : s[1];
                g.drawString(font, font.plainSubstrByWidth(v, w - 90), left + 62, ry + 6, 0xFFFFFFFF, false);
            }
            if (list.size() > listRows())
                g.drawString(font, "+" + (list.size() - listRows()), left, y + listRows() * 20 + 2, 0xFF6C7488, false);
            g.drawString(font, msg, left, height - 64, 0xFFFFFFFF, false);
        }

        void save() {
            if (!key.equals(Game.cfg.curseforgeKey)) {
                Game.cfg.curseforgeKey = key.trim();
                changed = true;
            }
            Game.cfg.save(Game.dir());
        }

        void touched() {
            changed = true;
        }

        @Override
        public void onClose() {
            save();
            if (changed) Game.check(false);
            minecraft.setScreen(parent);
        }
    }
}
