package com.slowzupdater.fabric;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Server -> player mod list, sent while joining (configuration phase), before the mod check that would kick a player
 * with different mods. The player answers once it has what it needs or chose to join anyway.
 */
public final class Sync {
    private Sync() {}

    static final int CHUNK = 512 * 1024;

    /** what the server sends: every mod jar of its mods/ folder that players need (not the server-only ones) */
    public static final class Manifest {
        public String updater;
        public List<Mod> mods = new ArrayList<>();
    }

    public static final class Mod {
        public String id, name, version, file, sha1, url = "", page = "", env = "*";
        /** the server sends this file itself (it is on no site) */
        public boolean served;
        public long size;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("slowzupdater", path);
    }

    /** S2C: the manifest, as JSON */
    public record ModList(String json) implements CustomPacketPayload {
        public static final Type<ModList> TYPE = new Type<>(id("mods"));
        public static final StreamCodec<FriendlyByteBuf, ModList> CODEC = StreamCodec.of((b, p) -> b.writeUtf(p.json, 8_000_000), b -> new ModList(b.readUtf(8_000_000)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** C2S: 0 = go on joining */
    public record Done(int code) implements CustomPacketPayload {
        public static final Type<Done> TYPE = new Type<>(id("done"));
        public static final StreamCodec<FriendlyByteBuf, Done> CODEC = StreamCodec.of((b, p) -> b.writeVarInt(p.code), b -> new Done(b.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** C2S: send me this part of a file of the list */
    public record Want(String sha1, long offset) implements CustomPacketPayload {
        public static final Type<Want> TYPE = new Type<>(id("want"));
        public static final StreamCodec<FriendlyByteBuf, Want> CODEC = StreamCodec.of((b, p) -> {
            b.writeUtf(p.sha1, 64);
            b.writeVarLong(p.offset);
        }, b -> new Want(b.readUtf(64), b.readVarLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** S2C: a part of a file (an empty part with total -1 = the server cannot send it) */
    public record Part(String sha1, long offset, long total, byte[] data) implements CustomPacketPayload {
        public static final Type<Part> TYPE = new Type<>(id("part"));
        public static final StreamCodec<FriendlyByteBuf, Part> CODEC = StreamCodec.of((b, p) -> {
            b.writeUtf(p.sha1, 64);
            b.writeVarLong(p.offset);
            b.writeLong(p.total);
            b.writeByteArray(p.data);
        }, b -> new Part(b.readUtf(64), b.readVarLong(), b.readLong(), b.readByteArray(CHUNK)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
