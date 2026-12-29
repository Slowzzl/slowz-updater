package com.slowzupdater.fabric;

import com.slowzupdater.core.Checker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where each mod updates from: the default source, Modrinth, CurseForge, a GitHub repository, a direct link, or never.
 * Shows which of Modrinth / CurseForge know that exact file, so the player can pick with no guessing.
 */
final class ModSourcesScreen extends Screen {
    private static final int ROW = 20;
    private final UpdaterScreen.SourcesScreen parent;
    private List<Checker.ModInfo> mods;
    private final List<Checker.ModInfo> shown = new ArrayList<>();
    private String filter = "", input = "";
    private Checker.ModInfo picked;
    private int scroll, left, w, listTop, listBottom;
    private Component msg = Component.empty();

    ModSourcesScreen(UpdaterScreen.SourcesScreen parent) {
        super(Component.translatable("slowzupdater.mods.title"));
        this.parent = parent;
        Game.discover().whenComplete((list, e) -> {
            if (minecraft == null) return;
            minecraft.execute(() -> {
                mods = list == null ? List.of() : list;
                if (e != null) msg = Component.literal(String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED);
                rebuildWidgets();
            });
        });
    }

    private int visible() {
        return Math.max(1, (listBottom - listTop) / ROW);
    }

    private void refilter() {
        shown.clear();
        if (mods == null) return;
        String f = filter.toLowerCase(Locale.ROOT).trim();
        for (Checker.ModInfo m : mods)
            if (f.isEmpty() || m.name.toLowerCase(Locale.ROOT).contains(f) || m.file.toLowerCase(Locale.ROOT).contains(f)) shown.add(m);
    }

    /** The source a mod has of its own ("" when it follows the default). */
    private static String own(Checker.ModInfo m) {
        String s = Game.cfg.modSources.get(m.key);
        return s == null ? "" : s;
    }

    private static void set(Checker.ModInfo m, String src) {
        if (src.isEmpty()) Game.cfg.modSources.remove(m.key);
        else Game.cfg.modSources.put(m.key, src);
        m.source = src.isEmpty() ? Game.cfg.defaultSource : src;
    }

    private Component label(Checker.ModInfo m) {
        String s = own(m);
        if (s.isEmpty()) {
            String d = Game.cfg.defaultSource.isEmpty() ? "none" : Game.cfg.defaultSource;
            return Component.translatable("slowzupdater.mods.follow", Component.translatable("slowzupdater.src.kind." + d));
        }
        if (s.startsWith("github:")) return Component.literal("GitHub");
        if (s.startsWith("url:")) return Component.translatable("slowzupdater.src.kind.url");
        return Component.translatable("slowzupdater.src.kind." + s);
    }

    @Override
    protected void init() {
        w = Math.min(width - 16, 620);
        left = (width - w) / 2;
        listTop = 52;
        listBottom = height - 84;
        refilter();
        scroll = Mth.clamp(scroll, 0, Math.max(0, shown.size() - visible()));
        EditBox search = new EditBox(font, left, 30, w / 2 - 4, 16, Component.translatable("slowzupdater.mods.search"));
        search.setValue(filter);
        search.setHint(Component.translatable("slowzupdater.mods.search"));
        search.setResponder(s -> {
            if (s.equals(filter)) return;
            filter = s;
            scroll = 0;
            rebuildWidgets();
            for (var c : children())
                if (c instanceof EditBox e && e.getMessage().getString().equals(Component.translatable("slowzupdater.mods.search").getString())) {
                    setFocused(e);
                    e.setFocused(true);
                }
        });
        addRenderableWidget(search);
        int cw = 112;
        for (int i = scroll; i < Math.min(shown.size(), scroll + visible()); i++) {
            Checker.ModInfo m = shown.get(i);
            int y = listTop + (i - scroll) * ROW;
            Button b = addRenderableWidget(Button.builder(label(m), btn -> {
                // the quick choices cycle; GitHub and links are typed below
                String next = switch (own(m)) {
                    case "" -> "modrinth";
                    case "modrinth" -> "curseforge";
                    case "curseforge" -> "off";
                    default -> "";
                };
                set(m, next);
                parent.touched();
                rebuildWidgets();
            }).bounds(left + w - cw, y + 1, cw, 18).build());
            String s = own(m);
            b.setTooltip(Tooltip.create(s.startsWith("github:") || s.startsWith("url:") ? Component.literal(s.substring(s.indexOf(':') + 1))
                    : Component.translatable("slowzupdater.mods.cycle.tip")));
        }
        int bw = (w - 12) / 4, y1 = height - 78;
        addRenderableWidget(Button.builder(Component.translatable("slowzupdater.mods.all_mr"), b -> bulk("modrinth")).bounds(left, y1, bw, 20).build())
                .setTooltip(Tooltip.create(Component.translatable("slowzupdater.mods.all_mr.tip")));
        addRenderableWidget(Button.builder(Component.translatable("slowzupdater.mods.all_cf"), b -> bulk("curseforge")).bounds(left + bw + 4, y1, bw, 20).build())
                .setTooltip(Tooltip.create(Component.translatable("slowzupdater.mods.all_cf.tip")));
        addRenderableWidget(Button.builder(Component.translatable("slowzupdater.mods.all_off"), b -> bulk("off")).bounds(left + 2 * (bw + 4), y1, bw, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("slowzupdater.mods.all_reset"), b -> bulk("")).bounds(left + 3 * (bw + 4), y1, bw, 20).build())
                .setTooltip(Tooltip.create(Component.translatable("slowzupdater.mods.all_reset.tip")));
        EditBox in = new EditBox(font, left, height - 53, w - 132, 18, Component.translatable("slowzupdater.mods.input"));
        in.setMaxLength(400);
        in.setValue(input);
        in.setHint(picked == null ? Component.translatable("slowzupdater.mods.pick_first")
                : Component.translatable("slowzupdater.mods.input.hint", picked.name));
        in.setResponder(s -> input = s);
        in.active = picked != null;
        in.setEditable(picked != null);
        addRenderableWidget(in);
        Button use = addRenderableWidget(Button.builder(Component.translatable("slowzupdater.mods.use"), b -> useInput()).bounds(left + w - 128, height - 54, 128, 20).build());
        use.setTooltip(Tooltip.create(Component.translatable("slowzupdater.mods.use.tip")));
        use.active = picked != null;
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(width / 2 - 75, height - 28, 150, 20).build());
    }

    /** Every mod shown (the search applies) gets that source; Modrinth / CurseForge only where that site knows the file. */
    private void bulk(String src) {
        if (mods == null) return;
        int n = 0;
        for (Checker.ModInfo m : shown) {
            if (src.equals("modrinth") && !m.modrinth) continue;
            if (src.equals("curseforge") && !m.curseforge) continue;
            set(m, src);
            n++;
        }
        parent.touched();
        msg = Component.translatable("slowzupdater.mods.bulk_done", n).withStyle(ChatFormatting.GREEN);
        if (src.equals("curseforge") && Game.cfg.curseforgeKey.isBlank())
            msg = Component.translatable("slowzupdater.mods.cf_key").withStyle(ChatFormatting.GOLD);
        rebuildWidgets();
    }

    private void useInput() {
        if (picked == null) return;
        String t = input.trim();
        String low = t.toLowerCase(Locale.ROOT);
        String src;
        if (low.matches("(https?://)?(www\\.)?github\\.com/[^/]+/[^/\\s]+.*")) {
            String[] parts = t.replaceFirst("^(?i)(https?://)?(www\\.)?github\\.com/", "").split("\\s+", 2);
            String[] seg = parts[0].split("/");
            src = "github:" + seg[0] + "/" + seg[1].replaceAll("\\.git$", "") + (parts.length > 1 ? "#" + parts[1].trim() : "");
        } else if (t.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\\s+\\S+)?")) {
            String[] parts = t.split("\\s+", 2);
            src = "github:" + parts[0] + (parts.length > 1 ? "#" + parts[1] : "");
        } else if (low.startsWith("https://") || low.startsWith("http://")) {
            src = "url:" + t;
        } else {
            msg = Component.translatable("slowzupdater.mods.bad_input").withStyle(ChatFormatting.RED);
            return;
        }
        set(picked, src);
        parent.touched();
        msg = Component.translatable("slowzupdater.src.added", picked.name).withStyle(ChatFormatting.GREEN);
        input = "";
        rebuildWidgets();
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFFFF);
        g.drawString(font, Component.translatable("slowzupdater.mods.legend"), left + w / 2 + 4, 34, 0xFF78909C, false);
        if (mods == null) {
            g.drawCenteredString(font, Component.translatable("slowzupdater.mods.loading").append(" " + Game.status), width / 2, (listTop + listBottom) / 2, 0xFF9AA3B5);
            return;
        }
        if (shown.isEmpty()) g.drawCenteredString(font, Component.translatable("slowzupdater.mods.none"), width / 2, (listTop + listBottom) / 2, 0xFF9AA3B5);
        int cw = 112;
        for (int i = scroll; i < Math.min(shown.size(), scroll + visible()); i++) {
            Checker.ModInfo m = shown.get(i);
            int y = listTop + (i - scroll) * ROW;
            g.fill(left, y, left + w - cw - 4, y + ROW - 1, m == picked ? 0x60406090 : (i % 2 == 0) ? 0x40000000 : 0x28000000);
            int tagX = left + w - cw - 50;
            int verX = left + (int) (w * 0.42);
            g.drawString(font, font.plainSubstrByWidth(m.name, verX - left - 10), left + 5, y + 6, 0xFFFFFFFF, false);
            g.drawString(font, font.plainSubstrByWidth(m.version, tagX - verX - 6), verX, y + 6, 0xFF9AA3B5, false);
            if (m.modrinth) g.drawString(font, "MR", tagX, y + 6, 0xFF1BD96A, false);
            if (m.curseforge) g.drawString(font, "CF", tagX + 20, y + 6, 0xFFF16436, false);
        }
        if (shown.size() > visible()) {
            String pg = (scroll + 1) + "-" + Math.min(shown.size(), scroll + visible()) + " / " + shown.size();
            g.drawString(font, pg, left + w - font.width(pg), listBottom + 1, 0xFF6C7488, false);
        }
        g.drawString(font, msg, left, listBottom + 1, 0xFFFFFFFF, false);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (mods == null || mx < left || mx >= left + w - 116 || my < listTop || my >= listTop + visible() * ROW) return false;
        int i = scroll + (int) ((my - listTop) / ROW);
        if (i < 0 || i >= shown.size()) return false;
        picked = shown.get(i);
        String s = own(picked);
        input = s.startsWith("github:") ? s.substring(7).replace('#', ' ') : s.startsWith("url:") ? s.substring(4) : "";
        rebuildWidgets();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        int ns = Mth.clamp(scroll - (int) Math.signum(sy), 0, Math.max(0, shown.size() - visible()));
        if (ns != scroll) {
            scroll = ns;
            rebuildWidgets();
        }
        return true;
    }

    @Override
    public void onClose() {
        Game.cfg.save(Game.dir());
        minecraft.setScreen(parent);
    }
}
