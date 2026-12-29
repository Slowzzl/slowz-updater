package com.slowzupdater.fabric;

import com.slowzupdater.core.Checker;
import com.slowzupdater.core.Data;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Hashes;
import com.slowzupdater.core.Data.ModJar;
import com.slowzupdater.core.L;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Both sides: registers the join-time packets. On a dedicated server it also builds the mod list players get when
 * they join, and sends them the files no site has.
 */
public final class ServerMain implements ModInitializer {
    private static volatile String listJson;
    private static final Map<String, Path> FILES = new ConcurrentHashMap<>();
    /** players who got the list and have not answered yet */
    private static final Set<ServerConfigurationPacketListenerImpl> WAITING = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));
    private static final ExecutorService IO = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "slowzupdater-send");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.configurationS2C().register(Sync.ModList.TYPE, Sync.ModList.CODEC);
        PayloadTypeRegistry.configurationS2C().register(Sync.Part.TYPE, Sync.Part.CODEC);
        PayloadTypeRegistry.configurationC2S().register(Sync.Done.TYPE, Sync.Done.CODEC);
        PayloadTypeRegistry.configurationC2S().register(Sync.Want.TYPE, Sync.Want.CODEC);
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return;
        Path game = Game.dir();
        Config cfg = Config.load(game);
        if (!cfg.syncClients) return;
        L.setLang(cfg.language.isBlank() ? "pt_br" : cfg.language);
        Thread t = new Thread(() -> build(game, cfg), "slowzupdater-list");
        t.setDaemon(true);
        t.start();
        // before Fabric's registry check, which would kick a player with different mods before the list arrives
        net.minecraft.resources.ResourceLocation first = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("slowzupdater", "first");
        ServerConfigurationConnectionEvents.CONFIGURE.addPhaseOrdering(first, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        ServerConfigurationConnectionEvents.CONFIGURE.register(first, (handler, server) -> {
            String json = listJson;
            if (json != null && ServerConfigurationNetworking.canSend(handler, Sync.ModList.TYPE)) {
                WAITING.add(handler);
                handler.addTask(new Task(json));
            }
        });
        ServerConfigurationNetworking.registerGlobalReceiver(Sync.Done.TYPE, (p, ctx) -> ctx.server().execute(() -> {
            if (WAITING.remove(ctx.networkHandler())) ctx.networkHandler().completeTask(Task.TYPE);
        }));
        ServerConfigurationNetworking.registerGlobalReceiver(Sync.Want.TYPE, (p, ctx) -> {
            PacketSender s = ctx.responseSender();
            IO.execute(() -> send(p, s));
        });
    }

    record Task(String json) implements ConfigurationTask {
        static final Type TYPE = new Type("slowzupdater:mods");

        @Override
        public void start(Consumer<Packet<?>> sender) {
            sender.accept(new ClientboundCustomPayloadPacket(new Sync.ModList(json)));
        }

        @Override
        public Type type() {
            return TYPE;
        }
    }

    /** Only files of the list, by hash: nothing else of the server can be asked for. */
    private static void send(Sync.Want w, PacketSender s) {
        Path f = FILES.get(w.sha1());
        try {
            if (f == null) throw new IOException("not on the list");
            try (FileChannel ch = FileChannel.open(f, StandardOpenOption.READ)) {
                long total = ch.size();
                if (w.offset() < 0 || w.offset() > total) throw new IOException("bad offset");
                ByteBuffer b = ByteBuffer.allocate((int) Math.min(Sync.CHUNK, total - w.offset()));
                ch.read(b, w.offset());
                s.sendPacket(new Sync.Part(w.sha1(), w.offset(), total, b.array()));
            }
        } catch (IOException e) {
            s.sendPacket(new Sync.Part(w.sha1(), w.offset(), -1, new byte[0]));
        }
    }

    private static void build(Path game, Config cfg) {
        try {
            Sync.Manifest m = new Sync.Manifest();
            m.updater = Data.Version.V;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(game.resolve("mods"), "*.jar")) {
                for (Path p : ds) {
                    ModJar j = ModJar.read(p);
                    if (j == null || "server".equals(j.environment)) continue;
                    Sync.Mod mod = new Sync.Mod();
                    mod.id = j.id;
                    mod.name = j.name;
                    mod.version = j.version;
                    mod.env = j.environment;
                    mod.file = p.getFileName().toString();
                    mod.size = Files.size(p);
                    mod.sha1 = Hashes.of(p, "SHA-1");
                    m.mods.add(mod);
                    if (cfg.serveFiles) FILES.put(mod.sha1, p);
                }
            }
            if (cfg.modrinthLinksForPlayers) {
                List<String> hashes = new ArrayList<>();
                for (Sync.Mod mod : m.mods) hashes.add(mod.sha1);
                try {
                    Map<String, String[]> urls = Checker.modrinthFiles(hashes);
                    for (Sync.Mod mod : m.mods) {
                        String[] u = urls.get(mod.sha1);
                        if (u != null) {
                            mod.url = u[0];
                            mod.page = u[1];
                        }
                    }
                } catch (IOException e) {
                    Game.LOG.warn("SlowzUpdater: Modrinth lookup failed ({}); the server sends every file itself", e.getMessage());
                }
            }
            int site = 0, served = 0;
            for (Sync.Mod mod : m.mods) {
                if (!mod.url.isEmpty()) site++;
                else if (cfg.serveFiles) {
                    mod.served = true;
                    served++;
                }
            }
            listJson = Data.GSON.toJson(m);
            Game.LOG.info("[SlowzUpdater] {}", L.t("c_sync", m.mods.size(), site, served));
        } catch (Exception e) {
            Game.LOG.warn("SlowzUpdater: could not build the mod list for players", e);
        }
    }
}
