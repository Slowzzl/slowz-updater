package com.slowzupdater.fabric;

import com.slowzupdater.core.Applier;
import com.slowzupdater.core.Data;
import com.slowzupdater.core.Data.Hashes;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.LocalMod;
import com.slowzupdater.core.Data.Plan;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Shown while joining a server whose mods differ from the player's: tick what to take, download it (from the mod's
 * site, or from the server itself for mods that are on no site), and the game restarts and joins the server again.
 */
public final class SyncScreen extends Screen {
    private static final int ROW = 20;
    private static volatile SyncScreen active;
    private final List<Item> rows;
    private final PacketSender sender;
    private Screen prev;
    private int scroll, left, w, listTop, listBottom;
    private volatile boolean busy;
    private volatile Component note = Component.empty();
    // download from the server
    private final List<Item> queue = new ArrayList<>();
    private int qIndex;
    private FileChannel out;
    private Path part;
    private volatile long got, total;

    private SyncScreen(List<Item> rows, PacketSender sender) {
        super(Component.translatable("slowzupdater.sync.title"));
        this.rows = rows;
        this.sender = sender;
    }

    // ------------------------------------------------------------------ network
    static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(Sync.ModList.TYPE, (p, ctx) -> {
            PacketSender s = ctx.responseSender();
            ctx.client().execute(() -> onList(p.json(), s));
        });
        ClientConfigurationNetworking.registerGlobalReceiver(Sync.Part.TYPE, (p, ctx) -> {
            SyncScreen s = active;
            if (s != null) s.onPart(p);
        });
    }

    private static void onList(String json, PacketSender s) {
        List<Item> diff;
        try {
            diff = diff(Data.GSON.fromJson(json, Sync.Manifest.class));
        } catch (Exception e) {
            Game.LOG.warn("SlowzUpdater: bad mod list from the server", e);
            diff = List.of();
        }
        if (diff.isEmpty()) {
            s.sendPacket(new Sync.Done(0));
            return;
        }
        SyncScreen sc = new SyncScreen(diff, s);
        sc.prev = Minecraft.getInstance().screen;
        active = sc;
        Minecraft.getInstance().setScreen(sc);
    }

    /** What the player is missing or has in another version. Mods only the player has are left alone. */
    static List<Item> diff(Sync.Manifest m) {
        Map<String, LocalMod> mine = new HashMap<>();
        for (LocalMod l : Game.mods()) if (l.id != null) mine.put(l.id, l);
        List<Item> out = new ArrayList<>();
        for (Sync.Mod s : m.mods) {
            if (s.id == null || s.sha1 == null || "server".equals(s.env)) continue;
            LocalMod l = mine.get(s.id);
            if (l != null) {
                try {
                    long size = Files.size(Game.dir().resolve(l.file));
                    if (Objects.equals(l.version, s.version) && size == s.size) continue;
                    if (size == s.size && Hashes.of(Game.dir().resolve(l.file), "SHA-1").equalsIgnoreCase(s.sha1)) continue;
                } catch (IOException ignored) {
                }
            }
            Item it = new Item();
            it.id = "server:" + s.id;
            it.name = s.name == null ? s.id : s.name;
            it.oldVersion = l == null ? null : l.version;
            it.oldFile = l == null ? null : l.file;
            it.newVersion = s.version;
            it.fileName = s.file;
            it.dest = "mods/" + s.file;
            it.sha1 = s.sha1;
            it.size = s.size;
            it.page = s.page;
            it.url = !s.url.isEmpty() ? s.url : s.served ? "server:" + s.sha1 : "";
            it.source = Component.translatable(s.url.isEmpty() ? "slowzupdater.sync.from_server" : "slowzupdater.sync.from_site").getString();
            it.selected = !it.manual();
            out.add(it);
        }
        out.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        return out;
    }

    private boolean fromServer(Item it) {
        return it.url.startsWith("server:");
    }

    private void onPart(Sync.Part p) {
        try {
            if (qIndex >= queue.size() || !p.sha1().equals(queue.get(qIndex).sha1) || p.offset() != got) return;
            if (p.total() < 0) throw new IOException(Component.translatable("slowzupdater.sync.refused").getString());
            total = p.total();
            out.write(ByteBuffer.wrap(p.data()));
            got += p.data().length;
            if (got < total && p.data().length > 0) {
                sender.sendPacket(new Sync.Want(p.sha1(), got));
                return;
            }
            out.close();
            Item it = queue.get(qIndex);
            if (!Hashes.of(part, "SHA-1").equalsIgnoreCase(it.sha1)) throw new IOException(com.slowzupdater.core.L.t("err_hash", it.name));
            Path staged = part.resolveSibling(part.getFileName().toString().replace(".part", ""));
            Files.move(part, staged, StandardCopyOption.REPLACE_EXISTING);
            it.staged = staged.toString();
            qIndex++;
            nextFile();
        } catch (IOException e) {
            fail(e.getMessage());
        }
    }

    private void nextFile() throws IOException {
        if (qIndex >= queue.size()) {
            Minecraft.getInstance().execute(this::restart);
            return;
        }
        Item it = queue.get(qIndex);
        Path dir = Applier.staging(Game.dir());
        Files.createDirectories(dir);
        part = dir.resolve(Integer.toHexString(it.id.hashCode()) + "-" + it.fileName + ".part");
        out = FileChannel.open(part, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
        got = 0;
        total = it.size;
        sender.sendPacket(new Sync.Want(it.sha1, 0));
    }

    private void fail(String msg) {
        try {
            if (out != null) out.close();
        } catch (IOException ignored) {
        }
        busy = false;
        note = Component.translatable("slowzupdater.problems", msg).withStyle(ChatFormatting.RED);
        Minecraft.getInstance().execute(this::rebuildWidgets);
    }

    // ------------------------------------------------------------------ actions
    private List<Item> chosen() {
        List<Item> c = new ArrayList<>();
        for (Item it : rows) if (it.selected && !it.manual()) c.add(it);
        return c;
    }

    private void update() {
        if (chosen().isEmpty()) return;
        busy = true;
        note = Component.empty();
        queue.clear();
        for (Item it : chosen()) if (fromServer(it)) queue.add(it);
        qIndex = 0;
        rebuildWidgets();
        try {
            nextFile();
        } catch (IOException e) {
            fail(e.getMessage());
        }
    }

    /** Everything from the server is here: the helper downloads the rest, swaps the files and opens the game on this server. */
    private void restart() {
        List<String> cmd = new ArrayList<>(Game.relaunchCommand());
        for (int i = 0; i < cmd.size(); i++) {
            if (cmd.get(i).startsWith("--quickPlay")) {
                cmd.remove(i);
                if (i < cmd.size() && !cmd.get(i).startsWith("--")) cmd.remove(i);
                i--;
            }
        }
        ServerData sd = minecraft.getCurrentServer();
        if (sd != null && sd.ip != null && !sd.ip.isBlank()) {
            cmd.add("--quickPlayMultiplayer");
            cmd.add(sd.ip);
        }
        Plan p = Game.plan(chosen(), Map.of(), false);
        p.relaunch = cmd;
        try {
            Game.helper("apply", p, true, false);
        } catch (IOException e) {
            fail(e.getMessage());
            return;
        }
        Game.restarting = true;
        Game.pendingExit.clear();
        Game.savePending();
        minecraft.stop();
    }

    private void joinAnyway() {
        active = null;
        sender.sendPacket(new Sync.Done(0));
        minecraft.setScreen(prev);
    }

    private void cancel() {
        active = null;
        sender.disconnect(Component.translatable("slowzupdater.sync.cancelled"));
    }

    // ------------------------------------------------------------------ screen
    private int visible() {
        return Math.max(1, (listBottom - listTop) / ROW);
    }

    @Override
    protected void init() {
        w = Math.min(width - 16, 560);
        left = (width - w) / 2;
        listTop = 44;
        listBottom = height - 40;
        scroll = Mth.clamp(scroll, 0, Math.max(0, rows.size() - visible()));
        int bw = (w - 8) / 3, y = height - 30;
        Button up = addRenderableWidget(Button.builder(Component.translatable("slowzupdater.sync.update"), b -> update()).bounds(left, y, bw, 20).build());
        up.active = !busy && !chosen().isEmpty();
        Button join = addRenderableWidget(Button.builder(Component.translatable("slowzupdater.sync.join"), b -> joinAnyway()).bounds(left + bw + 4, y, bw, 20).build());
        join.active = !busy;
        addRenderableWidget(Button.builder(Component.translatable("slowzupdater.sync.cancel"), b -> cancel()).bounds(left + 2 * (bw + 4), y, bw, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFFFF);
        Component sub;
        if (busy && qIndex < queue.size()) {
            int pct = total > 0 ? (int) (got * 100 / total) : 0;
            sub = Component.translatable("slowzupdater.sync.downloading", queue.get(qIndex).name, qIndex + 1, queue.size(), pct).withStyle(ChatFormatting.AQUA);
        } else if (busy) {
            sub = Component.translatable("slowzupdater.sync.restarting").withStyle(ChatFormatting.AQUA);
        } else if (!note.getString().isEmpty()) {
            sub = note;
        } else {
            sub = Component.translatable("slowzupdater.sync.sub", rows.size()).withStyle(ChatFormatting.YELLOW);
        }
        g.drawCenteredString(font, font.substrByWidth(sub, w).getString(), width / 2, 26, sub.getStyle().getColor() == null ? 0xFFB0BEC5 : 0xFF000000 | sub.getStyle().getColor().getValue());
        int nameX = left + 20, verX = left + (int) (w * 0.42), srcX = left + w - 120;
        for (int i = scroll; i < Math.min(rows.size(), scroll + visible()); i++) {
            Item it = rows.get(i);
            int y = listTop + (i - scroll) * ROW;
            g.fill(left, y, left + w, y + ROW - 1, (i % 2 == 0) ? 0x40000000 : 0x28000000);
            int bx = left + 5, by = y + 5;
            g.fill(bx, by, bx + 10, by + 10, 0xFF8A93A6);
            g.fill(bx + 1, by + 1, bx + 9, by + 9, it.manual() ? 0xFF3A3F4A : it.selected ? 0xFF3FA34D : 0xFF1E222A);
            if (it.selected && !it.manual()) g.drawString(font, "\u2714", bx + 2, by + 1, 0xFFFFFFFF, false);
            g.drawString(font, font.plainSubstrByWidth(it.name, verX - nameX - 6), nameX, y + 6, it.manual() ? 0xFFFFB74D : 0xFFFFFFFF, false);
            String from = it.oldVersion == null ? Component.translatable("slowzupdater.tag.missing").getString() : it.oldVersion;
            String fromCut = font.plainSubstrByWidth(from, (srcX - verX) / 2 - 10);
            g.drawString(font, fromCut, verX, y + 6, 0xFF9AA3B5, false);
            int ax = verX + font.width(fromCut) + 4;
            g.drawString(font, "\u2192", ax, y + 6, 0xFF6C7488, false);
            g.drawString(font, font.plainSubstrByWidth(it.newVersion, srcX - ax - 16), ax + 12, y + 6, 0xFF81C784, false);
            String src = it.manual() ? Component.translatable("slowzupdater.sync.ask_owner").getString() : it.source;
            g.drawString(font, font.plainSubstrByWidth(src, 116), srcX, y + 6, it.manual() ? 0xFFFFB74D : 0xFF78909C, false);
        }
        if (rows.size() > visible()) {
            String pg = (scroll + 1) + "-" + Math.min(rows.size(), scroll + visible()) + " / " + rows.size();
            g.drawString(font, pg, left + w - font.width(pg), listBottom + 1, 0xFF6C7488, false);
        }
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (busy || mx < left || mx >= left + w || my < listTop || my >= listTop + visible() * ROW) return false;
        int i = scroll + (int) ((my - listTop) / ROW);
        if (i < 0 || i >= rows.size() || rows.get(i).manual()) return true;
        rows.get(i).selected = !rows.get(i).selected;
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

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
