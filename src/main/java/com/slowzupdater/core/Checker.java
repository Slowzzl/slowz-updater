package com.slowzupdater.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.slowzupdater.core.Data.Config;
import com.slowzupdater.core.Data.Hashes;
import com.slowzupdater.core.Data.Item;
import com.slowzupdater.core.Data.LocalMod;
import com.slowzupdater.core.Data.Net;
import com.slowzupdater.core.Data.State;
import com.slowzupdater.core.Data.Version;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Finds updates. Order: modpacks (they own their files), GitHub releases, then every other mod by its hash on Modrinth
 * and, with an API key, CurseForge. A file claimed by one source is not looked up by the next.
 */
public final class Checker {
    private Checker() {}

    /** client or server: which files of a modpack belong here (Modrinth packs mark files and overrides per side) */
    public static volatile String side = "client";

    /** sha1 -> {download url, project page} of the exact files Modrinth knows, for the server's mod list */
    public static Map<String, String[]> modrinthFiles(Collection<String> sha1s) throws IOException {
        Map<String, String[]> out = new HashMap<>();
        if (sha1s.isEmpty()) return out;
        JsonObject body = new JsonObject();
        body.add("hashes", arr(sha1s));
        body.addProperty("algorithm", "sha1");
        JsonObject res = Net.post("https://api.modrinth.com/v2/version_files", body, null).getAsJsonObject();
        for (String h : res.keySet()) {
            JsonObject v = res.getAsJsonObject(h);
            for (JsonElement fe : v.getAsJsonArray("files")) {
                JsonObject f = fe.getAsJsonObject();
                if (h.equalsIgnoreCase(str(f.getAsJsonObject("hashes"), "sha1")))
                    out.put(h, new String[]{str(f, "url"), "https://modrinth.com/mod/" + str(v, "project_id")});
            }
        }
        return out;
    }

    public static final class Result {
        public final List<Item> items = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        public final Map<String, Map<String, String>> packIndex = new HashMap<>();
        public int scanned;
    }

    private static final class Local {
        final String rel, fileName;
        final Path path;
        final LocalMod meta;
        String sha1;
        long murmur;

        Local(String rel, Path path, LocalMod meta) {
            this.rel = rel;
            this.path = path;
            this.meta = meta;
            this.fileName = path.getFileName().toString();
        }

        String name() {
            return meta != null && meta.name != null ? meta.name : fileName;
        }

        String version() {
            return meta != null && meta.version != null ? meta.version : fileName;
        }
    }

    private interface Task {
        void run() throws Exception;
    }

    private static void run(Result r, String what, Task t) {
        try {
            t.run();
        } catch (Exception e) {
            r.errors.add(what + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    /**
     * @param fullPacks reinstall: list every file of every modpack again, even unchanged ones, plus its configs
     */
    public static Result check(Config cfg, State st, Path game, String mc, List<LocalMod> mods, boolean fullPacks, Consumer<String> status) {
        Result r = new Result();
        Map<String, LocalMod> meta = new HashMap<>();
        if (mods != null) for (LocalMod m : mods) meta.put(m.file, m);
        List<Local> locals = new ArrayList<>();
        Path modsDir = game.resolve("mods");
        if (Files.isDirectory(modsDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(modsDir, "*.jar")) {
                for (Path p : ds) {
                    String fn = p.getFileName().toString();
                    if (cfg.neverTouch.contains(fn) || !Files.isRegularFile(p)) continue;
                    locals.add(new Local("mods/" + fn, p, meta.get("mods/" + fn)));
                }
            } catch (IOException e) {
                r.errors.add("mods: " + e.getMessage());
            }
        }
        locals.sort(Comparator.comparing(l -> l.fileName));
        status.accept(L.t("st_hashing", locals.size()));
        Set<String> seen = new HashSet<>();
        for (Local l : locals) {
            try {
                hash(st, l);
                seen.add(l.fileName);
            } catch (IOException e) {
                r.errors.add(l.fileName + ": " + e.getMessage());
            }
        }
        st.hashes.keySet().retainAll(seen);
        r.scanned = locals.size();
        Set<String> claimed = new HashSet<>();
        for (String url : cfg.packs) {
            status.accept(L.t("st_pack", Net.host(url)));
            run(r, "modpack " + Net.host(url), () -> pack(cfg, st, game, mc, url, locals, claimed, fullPacks, r));
        }
        for (Config.GitHub g : cfg.github) {
            status.accept(L.t("st_github", g.repo));
            run(r, "GitHub " + g.repo, () -> github(g, locals, claimed, r));
        }
        if (cfg.modrinth) {
            status.accept(L.t("st_modrinth"));
            run(r, "Modrinth", () -> modrinth(mc, locals, claimed, r));
        }
        if (!cfg.curseforgeKey.isBlank()) {
            status.accept(L.t("st_curseforge"));
            run(r, "CurseForge", () -> curseforge(cfg.curseforgeKey.trim(), mc, locals, claimed, r));
        }
        r.items.removeIf(it -> cfg.ignored.contains(it.key()));
        // one change per file
        Set<String> dests = new HashSet<>();
        r.items.removeIf(it -> !dests.add(it.remove ? "rm:" + it.oldFile : it.dest));
        r.items.sort(Comparator.comparing((Item i) -> !i.pack).thenComparing(i -> i.name == null ? "" : i.name.toLowerCase(Locale.ROOT)));
        st.save(game);
        status.accept(r.items.isEmpty() ? L.t("st_none") : L.t("st_found", r.items.size()));
        return r;
    }

    private static void hash(State st, Local l) throws IOException {
        long size = Files.size(l.path), mtime = Files.getLastModifiedTime(l.path).toMillis();
        State.FileHash h = st.hashes.get(l.fileName);
        if (h == null || h.size != size || h.mtime != mtime || h.sha1 == null) {
            byte[] b = Files.readAllBytes(l.path);
            h = new State.FileHash();
            h.size = size;
            h.mtime = mtime;
            h.sha1 = Hashes.of(b, "SHA-1");
            h.murmur = Hashes.murmur2(b);
            st.hashes.put(l.fileName, h);
        }
        l.sha1 = h.sha1;
        l.murmur = h.murmur;
    }

    // ------------------------------------------------------------------ helpers
    static String str(JsonObject o, String k) {
        JsonElement e = o == null ? null : o.get(k);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    static JsonArray arr(Collection<?> c) {
        JsonArray a = new JsonArray();
        for (Object o : c) {
            if (o instanceof Number n) a.add(n);
            else a.add(String.valueOf(o));
        }
        return a;
    }

    /** "sodium-fabric-0.6.0+mc1.21.1.jar" -> "sodium-fabric": the name without its version, to pair old and new files. */
    static String base(String fileName) {
        String s = fileName.toLowerCase(Locale.ROOT);
        if (s.endsWith(".jar")) s = s.substring(0, s.length() - 4);
        if (s.endsWith(".zip")) s = s.substring(0, s.length() - 4);
        var m = Pattern.compile("[-_+ ]v?\\d").matcher(s);
        return m.find() && m.start() > 0 ? s.substring(0, m.start()) : s;
    }

    static Pattern glob(String g) {
        StringBuilder sb = new StringBuilder();
        for (char c : g.toCharArray()) {
            if (c == '*') sb.append(".*");
            else if (c == '?') sb.append('.');
            else sb.append(Pattern.quote(String.valueOf(c)));
        }
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE);
    }

    /** Paths from a modpack must stay inside the game folder. */
    static String safe(String p) {
        if (p == null || p.isBlank()) return null;
        p = p.replace('\\', '/');
        while (p.startsWith("./")) p = p.substring(2);
        if (p.startsWith("/") || p.contains(":") || p.endsWith("/")) return null;
        for (String part : p.split("/")) if (part.equals("..") || part.isEmpty()) return null;
        if (p.startsWith("slowzupdater/")) return null;
        return p;
    }

    static boolean livePath(String p) {
        return p.startsWith("resourcepacks/") || p.startsWith("shaderpacks/");
    }

    // ------------------------------------------------------------------ Modrinth
    private static void modrinth(String mc, List<Local> locals, Set<String> claimed, Result r) throws IOException {
        Map<String, Local> bySha = new LinkedHashMap<>();
        for (Local l : locals) if (!claimed.contains(l.rel) && l.sha1 != null) bySha.putIfAbsent(l.sha1, l);
        if (bySha.isEmpty()) return;
        JsonObject body = new JsonObject();
        body.add("hashes", arr(bySha.keySet()));
        body.addProperty("algorithm", "sha1");
        JsonObject current = Net.post("https://api.modrinth.com/v2/version_files", body, null).getAsJsonObject();
        body.add("loaders", arr(List.of("fabric")));
        body.add("game_versions", arr(List.of(mc)));
        JsonObject latest = Net.post("https://api.modrinth.com/v2/version_files/update", body, null).getAsJsonObject();
        for (String h : current.keySet()) {
            Local l = bySha.get(h);
            if (l != null) claimed.add(l.rel);
        }
        Map<String, List<Item>> byProject = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : latest.entrySet()) {
            Local l = bySha.get(e.getKey());
            if (l == null || !e.getValue().isJsonObject()) continue;
            claimed.add(l.rel);
            JsonObject v = e.getValue().getAsJsonObject();
            JsonObject now = current.has(e.getKey()) && current.get(e.getKey()).isJsonObject() ? current.getAsJsonObject(e.getKey()) : null;
            if (now != null && str(now, "id").equals(str(v, "id"))) continue;
            // never "update" to something older than what is installed
            if (now != null && str(v, "date_published").compareTo(str(now, "date_published")) <= 0) continue;
            JsonObject file = null;
            for (JsonElement fe : v.getAsJsonArray("files")) {
                JsonObject f = fe.getAsJsonObject();
                if (file == null || (f.has("primary") && f.get("primary").getAsBoolean())) file = f;
            }
            if (file == null) continue;
            JsonObject hs = file.getAsJsonObject("hashes");
            if (l.sha1.equalsIgnoreCase(str(hs, "sha1"))) continue;
            Item it = new Item();
            it.id = "modrinth:" + str(v, "project_id");
            it.name = l.name();
            it.oldVersion = l.version();
            it.newVersion = str(v, "version_number");
            it.oldFile = l.rel;
            it.fileName = str(file, "filename");
            it.dest = "mods/" + it.fileName;
            it.url = str(file, "url");
            it.sha1 = str(hs, "sha1");
            it.sha512 = str(hs, "sha512");
            it.size = file.has("size") ? file.get("size").getAsLong() : 0;
            it.source = "Modrinth";
            it.channel = str(v, "version_type");
            it.selected = it.channel.isEmpty() || it.channel.equals("release");
            r.items.add(it);
            byProject.computeIfAbsent(str(v, "project_id"), k -> new ArrayList<>()).add(it);
        }
        if (byProject.isEmpty()) return;
        try {
            String ids = URLEncoder.encode(arr(byProject.keySet()).toString(), StandardCharsets.UTF_8);
            for (JsonElement pe : Net.get("https://api.modrinth.com/v2/projects?ids=" + ids, null).getAsJsonArray()) {
                JsonObject p = pe.getAsJsonObject();
                for (Item it : byProject.getOrDefault(str(p, "id"), List.of())) {
                    it.page = "https://modrinth.com/mod/" + str(p, "slug");
                    if (it.name == null || it.name.endsWith(".jar")) it.name = str(p, "title");
                }
            }
        } catch (Exception ignored) {
            // names are a nicety
        }
    }

    // ------------------------------------------------------------------ CurseForge
    private static Map<String, String> cfHeaders(String key) {
        return Map.of("x-api-key", key, "Accept", "application/json");
    }

    private static boolean fits(JsonObject f, String mc) {
        boolean ver = false, fabric = false;
        for (JsonElement g : f.getAsJsonArray("gameVersions")) {
            String s = g.getAsString();
            if (s.equals(mc)) ver = true;
            if (s.equalsIgnoreCase("fabric")) fabric = true;
        }
        return ver && fabric;
    }

    private static String cfSha1(JsonObject f) {
        if (!f.has("hashes")) return "";
        for (JsonElement h : f.getAsJsonArray("hashes")) {
            JsonObject o = h.getAsJsonObject();
            if (o.get("algo").getAsInt() == 1) return str(o, "value");
        }
        return "";
    }

    private static void curseforge(String key, String mc, List<Local> locals, Set<String> claimed, Result r) throws IOException {
        Map<Long, Local> byFp = new LinkedHashMap<>();
        for (Local l : locals) if (!claimed.contains(l.rel)) byFp.putIfAbsent(l.murmur, l);
        if (byFp.isEmpty()) return;
        JsonObject body = new JsonObject();
        body.add("fingerprints", arr(byFp.keySet()));
        JsonObject data = Net.post("https://api.curseforge.com/v1/fingerprints/432", body, cfHeaders(key)).getAsJsonObject().getAsJsonObject("data");
        Map<Long, List<Item>> byMod = new LinkedHashMap<>();
        for (JsonElement me : data.getAsJsonArray("exactMatches")) {
            JsonObject m = me.getAsJsonObject();
            JsonObject file = m.getAsJsonObject("file");
            Local l = byFp.get(file.get("fileFingerprint").getAsLong());
            if (l == null) continue;
            claimed.add(l.rel);
            JsonObject best = null;
            for (JsonElement fe : m.getAsJsonArray("latestFiles")) {
                JsonObject f = fe.getAsJsonObject();
                if (!fits(f, mc)) continue;
                if (best == null || str(f, "fileDate").compareTo(str(best, "fileDate")) > 0) best = f;
            }
            if (best == null || best.get("id").getAsLong() == file.get("id").getAsLong()
                    || str(best, "fileDate").compareTo(str(file, "fileDate")) <= 0) continue;
            long modId = m.get("id").getAsLong();
            Item it = new Item();
            it.id = "curseforge:" + modId;
            it.name = l.name();
            it.oldVersion = l.version();
            it.newVersion = str(best, "displayName");
            it.oldFile = l.rel;
            it.fileName = str(best, "fileName");
            it.dest = "mods/" + it.fileName;
            it.url = str(best, "downloadUrl");
            it.sha1 = cfSha1(best);
            it.size = best.has("fileLength") ? best.get("fileLength").getAsLong() : 0;
            it.source = "CurseForge";
            int rt = best.has("releaseType") ? best.get("releaseType").getAsInt() : 1;
            it.channel = rt == 1 ? "release" : rt == 2 ? "beta" : "alpha";
            it.selected = rt == 1 && !it.manual();
            r.items.add(it);
            byMod.computeIfAbsent(modId, k -> new ArrayList<>()).add(it);
            it.manualUrl = "https://www.curseforge.com/projects/" + modId;
        }
        if (byMod.isEmpty()) return;
        try {
            JsonObject q = new JsonObject();
            q.add("modIds", arr(byMod.keySet()));
            for (JsonElement me : Net.post("https://api.curseforge.com/v1/mods", q, cfHeaders(key)).getAsJsonObject().getAsJsonArray("data")) {
                JsonObject m = me.getAsJsonObject();
                String site = m.has("links") ? str(m.getAsJsonObject("links"), "websiteUrl") : "";
                for (Item it : byMod.getOrDefault(m.get("id").getAsLong(), List.of())) {
                    if (!site.isEmpty()) {
                        it.page = site;
                        it.manualUrl = site + "/files/" + it.fileName;
                    }
                    if (it.name == null || it.name.endsWith(".jar")) it.name = str(m, "name");
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ GitHub releases
    private static void github(Config.GitHub g, List<Local> locals, Set<String> claimed, Result r) throws IOException {
        JsonObject rel = Net.get("https://api.github.com/repos/" + g.repo + "/releases/latest",
                Map.of("Accept", "application/vnd.github+json")).getAsJsonObject();
        Pattern pat = g.pattern.isBlank() ? null : glob(g.pattern);
        JsonObject asset = null;
        for (JsonElement ae : rel.getAsJsonArray("assets")) {
            JsonObject a = ae.getAsJsonObject();
            String n = str(a, "name").toLowerCase(Locale.ROOT);
            if (!n.endsWith(".jar") || n.contains("-sources") || n.contains("-dev")) continue;
            if (pat == null || pat.matcher(str(a, "name")).matches()) {
                asset = a;
                break;
            }
        }
        if (asset == null) return;
        String an = str(asset, "name"), b = base(an);
        Local l = null;
        for (Local x : locals) {
            if (claimed.contains(x.rel)) continue;
            if (pat != null ? pat.matcher(x.fileName).matches() : base(x.fileName).equals(b)) {
                l = x;
                break;
            }
        }
        String tag = str(rel, "tag_name");
        if (l != null) {
            claimed.add(l.rel);
            if (l.fileName.equals(an)) return;
            if (l.meta != null && Version.compare(l.meta.version, tag) >= 0) return;
        }
        Item it = new Item();
        it.id = "github:" + g.repo + "/" + (g.pattern.isBlank() ? b : g.pattern);
        it.name = l != null ? l.name() : g.repo.substring(g.repo.indexOf('/') + 1);
        it.oldVersion = l != null ? l.version() : null;
        it.newVersion = tag;
        it.oldFile = l != null ? l.rel : null;
        it.fileName = an;
        it.dest = "mods/" + an;
        it.url = str(asset, "browser_download_url");
        String digest = str(asset, "digest");
        if (digest.startsWith("sha256:")) it.sha256 = digest.substring(7);
        it.size = asset.has("size") ? asset.get("size").getAsLong() : 0;
        it.source = "GitHub";
        it.channel = rel.has("prerelease") && rel.get("prerelease").getAsBoolean() ? "beta" : "release";
        it.page = str(rel, "html_url");
        r.items.add(it);
    }

    // ------------------------------------------------------------------ modpacks
    private static final class PackCtx {
        String url, name, version;
        Path game;
        boolean full;
        List<Local> locals;
        Set<String> claimed;
        Map<String, String> index = new LinkedHashMap<>();
        Result r;
    }

    private static void pack(Config cfg, State st, Path game, String mc, String url, List<Local> locals, Set<String> claimed,
                             boolean full, Result r) throws IOException {
        Path cache = game.resolve("slowzupdater").resolve("cache").resolve("pack-" + Hashes.of(url.getBytes(StandardCharsets.UTF_8), "SHA-1").substring(0, 12));
        Net.cached(url, cache, st.etags);
        byte[] head = new byte[2];
        try (InputStream in = Files.newInputStream(cache)) {
            if (in.read(head) < 2) throw new IOException(L.t("err_pack_empty"));
        }
        boolean zip = head[0] == 'P' && head[1] == 'K';
        ZipFile zf = zip ? new ZipFile(cache.toFile()) : null;
        try {
            JsonObject idx;
            String overridesDir;
            if (zf != null) {
                ZipEntry e = zf.getEntry("modrinth.index.json");
                if (e == null) e = zf.getEntry("manifest.json");
                if (e == null) throw new IOException(L.t("err_pack_format"));
                try (InputStream in = zf.getInputStream(e)) {
                    idx = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                }
            } else {
                idx = JsonParser.parseString(Files.readString(cache, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            PackCtx c = new PackCtx();
            c.url = url;
            c.game = game;
            c.full = full;
            c.locals = locals;
            c.claimed = claimed;
            c.r = r;
            c.name = str(idx, "name").isEmpty() ? Net.host(url) : str(idx, "name");
            if (idx.has("formatVersion") && idx.has("files") && idx.has("dependencies")) {
                c.version = str(idx, "versionId");
                overridesDir = "overrides/";
                for (JsonElement fe : idx.getAsJsonArray("files")) {
                    JsonObject f = fe.getAsJsonObject();
                    JsonObject env = f.has("env") ? f.getAsJsonObject("env") : null;
                    if (env != null && "unsupported".equals(str(env, side))) continue;
                    String path = safe(str(f, "path"));
                    JsonArray dl = f.getAsJsonArray("downloads");
                    if (path == null || dl == null || dl.isEmpty()) continue;
                    JsonObject hs = f.getAsJsonObject("hashes");
                    packFile(c, path, dl.get(0).getAsString(), str(hs, "sha1"), str(hs, "sha512"), f.has("fileSize") ? f.get("fileSize").getAsLong() : 0, null);
                }
            } else if (idx.has("minecraft") && idx.has("files")) {
                c.version = str(idx, "version");
                overridesDir = (str(idx, "overrides").isEmpty() ? "overrides" : str(idx, "overrides")) + "/";
                curseforgePack(cfg, c, idx.getAsJsonArray("files"));
            } else throw new IOException(L.t("err_pack_format"));

            if (zf != null) {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory()) continue;
                    String n = e.getName(), rel = null;
                    if (n.startsWith(overridesDir)) rel = n.substring(overridesDir.length());
                    else if (n.startsWith(side + "-overrides/")) rel = n.substring(side.length() + "-overrides/".length());
                    rel = safe(rel);
                    if (rel == null) continue;
                    boolean exists = Files.exists(game.resolve(rel));
                    // configs only change on a full reinstall (or when the file is new): the player's settings stay
                    boolean content = rel.startsWith("mods/") || livePath(rel);
                    if (!full && !content && exists) continue;
                    String sha1;
                    try (InputStream in = zf.getInputStream(e)) {
                        sha1 = Hashes.of(in, "SHA-1");
                    }
                    packFile(c, rel, "zip:" + cache.toAbsolutePath() + "!" + n, sha1, "", e.getSize(), null);
                }
            }
            // files the previous version of this pack installed and the new one dropped
            Map<String, String> before = st.packs.getOrDefault(url, Map.of());
            for (String p : before.keySet()) {
                if (c.index.containsKey(p) || claimed.contains(p) || !Files.exists(game.resolve(p))) continue;
                Item it = new Item();
                it.id = "pack:" + url + "#rm:" + p;
                it.name = p.substring(p.lastIndexOf('/') + 1);
                it.oldVersion = it.name;
                it.oldFile = p;
                it.dest = p;
                it.fileName = it.name;
                it.remove = true;
                it.pack = true;
                it.source = c.name;
                r.items.add(it);
                claimed.add(p);
            }
            r.packIndex.put(url, c.index);
        } finally {
            if (zf != null) zf.close();
        }
    }

    private static void curseforgePack(Config cfg, PackCtx c, JsonArray files) throws IOException {
        if (cfg.curseforgeKey.isBlank()) throw new IOException(L.t("err_cf_key"));
        List<Long> ids = new ArrayList<>();
        for (JsonElement fe : files) ids.add(fe.getAsJsonObject().get("fileID").getAsLong());
        if (ids.isEmpty()) return;
        JsonObject q = new JsonObject();
        q.add("fileIds", arr(ids));
        for (JsonElement fe : Net.post("https://api.curseforge.com/v1/mods/files", q, cfHeaders(cfg.curseforgeKey.trim())).getAsJsonObject().getAsJsonArray("data")) {
            JsonObject f = fe.getAsJsonObject();
            String path = safe("mods/" + str(f, "fileName"));
            if (path == null) continue;
            packFile(c, path, str(f, "downloadUrl"), cfSha1(f), "", f.has("fileLength") ? f.get("fileLength").getAsLong() : 0,
                    "https://www.curseforge.com/projects/" + f.get("modId").getAsLong());
        }
    }

    private static void packFile(PackCtx c, String path, String url, String sha1, String sha512, long size, String manualPage) throws IOException {
        c.index.put(path, sha1);
        Path local = c.game.resolve(path);
        String localSha = null;
        if (Files.isRegularFile(local)) {
            for (Local l : c.locals) if (l.rel.equals(path)) localSha = l.sha1;
            if (localSha == null) localSha = Hashes.of(local, "SHA-1");
        }
        boolean same = localSha != null && (sha1.isEmpty() || localSha.equalsIgnoreCase(sha1));
        if (same && !c.full) {
            c.claimed.add(path);
            return;
        }
        String fileName = path.substring(path.lastIndexOf('/') + 1), b = base(fileName);
        String oldFile = localSha != null ? path : null;
        Local oldLocal = null;
        if (oldFile == null && path.startsWith("mods/")) {
            for (Local l : c.locals) {
                if (!c.claimed.contains(l.rel) && base(l.fileName).equals(b)) {
                    oldLocal = l;
                    oldFile = l.rel;
                    break;
                }
            }
        } else if (oldFile != null) {
            for (Local l : c.locals) if (l.rel.equals(path)) oldLocal = l;
        }
        if (oldFile != null) c.claimed.add(oldFile);
        c.claimed.add(path);
        Item it = new Item();
        it.id = "pack:" + c.url + "#" + (path.startsWith("mods/") ? "mods/" + b : path);
        it.name = oldLocal != null ? oldLocal.name() : fileName;
        it.oldVersion = oldLocal != null ? oldLocal.version() : oldFile != null ? fileName : null;
        it.newVersion = (c.version == null || c.version.isEmpty() ? "" : c.version + " · ") + fileName;
        it.oldFile = oldFile;
        it.dest = path;
        it.fileName = fileName;
        it.url = url;
        it.sha1 = sha1;
        it.sha512 = sha512;
        it.size = size;
        it.source = c.name;
        it.pack = true;
        it.live = livePath(path);
        it.reinstall = same;
        if (it.manual()) it.manualUrl = manualPage;
        it.selected = !it.manual();
        c.r.items.add(it);
    }
}
