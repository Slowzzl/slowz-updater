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
 * Finds updates, only where the player said: modpack links first (a pack owns its files), GitHub repositories, then
 * each mod from the source chosen for it (Modrinth, CurseForge, a GitHub release or a direct link), or from the default
 * source. Nothing is looked up until the player chose something.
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
        /** the player has not chosen anywhere to update from yet */
        public boolean unconfigured;
        /** one line per modpack: its link, name, installed and new version, and how many files change */
        public final List<PackInfo> packs = new ArrayList<>();
    }

    public static final class PackInfo {
        public String url, name, oldVersion, newVersion;
        public int changes;

        public boolean newer() {
            return changes > 0 || (newVersion != null && !newVersion.isEmpty() && !newVersion.equals(oldVersion));
        }
    }

    /** A mod in mods/ and where it can be updated from (for the sources screen and console). */
    public static final class ModInfo {
        public String key, file, name, version, source;
        public boolean modrinth, curseforge;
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

        /** What a chosen source is remembered by: the mod id, else the file name without its version. */
        String key() {
            return meta != null && meta.id != null && !meta.id.isBlank() ? meta.id : base(fileName);
        }
    }

    /** The source chosen for a mod: its own, else the default ("" = none). */
    static String sourceOf(Config cfg, String key, String fileName) {
        String s = cfg.modSources.get(key);
        if (s == null) s = cfg.modSources.get(base(fileName));
        return s == null ? cfg.defaultSource : s;
    }

    private static List<Local> locals(Config cfg, Path game, List<LocalMod> mods, Result r) {
        Map<String, LocalMod> meta = new HashMap<>();
        if (mods != null) for (LocalMod m : mods) meta.put(m.file, m);
        List<Local> locals = new ArrayList<>();
        Path modsDir = game.resolve("mods");
        if (Files.isDirectory(modsDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(modsDir, "*.jar")) {
                for (Path p : ds) {
                    String fn = p.getFileName().toString();
                    if (cfg.neverTouch.contains(fn) || !Files.isRegularFile(p)) continue;
                    LocalMod m = meta.get("mods/" + fn);
                    if (m == null) {
                        Data.ModJar j = Data.ModJar.read(p);
                        if (j != null) m = new LocalMod("mods/" + fn, j.name, j.version, j.id);
                    }
                    locals.add(new Local("mods/" + fn, p, m));
                }
            } catch (IOException e) {
                r.errors.add("mods: " + e.getMessage());
            }
        }
        locals.sort(Comparator.comparing(l -> l.fileName));
        return locals;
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
        RELEASES.clear();
        Net.apiCache = game.resolve("slowzupdater").resolve("cache").resolve("api");
        List<Local> locals = locals(cfg, game, mods, r);
        if (!cfg.configured()) {
            r.unconfigured = true;
            r.scanned = locals.size();
            status.accept(L.t("st_unconfigured"));
            return r;
        }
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
        boolean modsOnly = "mods".equals(cfg.packMode);
        List<String> wholePacks = new ArrayList<>(), jarRepos = new ArrayList<>();
        for (String url : cfg.packs) {
            if (modsOnly && url.matches("[\\w.-]+/[\\w.-]+")) jarRepos.add(url);
            else if (!modsOnly) wholePacks.add(url);
        }
        // individual mods: each release's jars, no .mrpack / .zip (one cached API call per repository)
        for (String repo : jarRepos) {
            status.accept(L.t("st_github", repo));
            run(r, "GitHub " + repo, () -> githubMany(new Config.GitHub(repo, ""), locals, claimed, r, true));
        }
        for (String url : wholePacks) {
            status.accept(L.t("st_pack", Net.host(url)));
            run(r, "modpack " + Net.host(url), () -> pack(cfg, st, game, mc, url, locals, claimed, fullPacks, r));
            Map<String, String> idx = r.packIndex.get(url);
            PackInfo pi = new PackInfo();
            pi.url = url;
            pi.oldVersion = st.packs.getOrDefault(url, Map.of()).get("#version");
            pi.newVersion = idx == null ? null : idx.get("#version");
            pi.name = idx == null || idx.get("#name") == null ? Net.host(url) : idx.get("#name");
            for (Item it : r.items) if (url.equals(it.packUrl)) pi.changes++;
            r.packs.add(pi);
        }
        for (Config.GitHub g : cfg.github) {
            status.accept(L.t("st_github", g.repo));
            run(r, "GitHub " + g.repo, () -> github(g, locals, claimed, r, null));
        }
        // every other mod from the source the player chose for it
        List<Local> viaModrinth = new ArrayList<>(), viaCf = new ArrayList<>();
        for (Local l : locals) {
            if (claimed.contains(l.rel)) continue;
            String src = sourceOf(cfg, l.key(), l.fileName);
            if (src.equals("modrinth")) viaModrinth.add(l);
            else if (src.equals("curseforge")) viaCf.add(l);
            else if (src.startsWith("github:")) {
                String repo = src.substring(7), pat = "";
                int h = repo.indexOf('#');
                if (h > 0) {
                    pat = repo.substring(h + 1);
                    repo = repo.substring(0, h);
                }
                Config.GitHub g = new Config.GitHub(repo, pat);
                status.accept(L.t("st_github", repo));
                run(r, "GitHub " + repo, () -> github(g, List.of(l), claimed, r, l));
            } else if (src.startsWith("url:")) {
                String url = src.substring(4);
                status.accept(L.t("st_pack", Net.host(url)));
                run(r, l.name() + " (" + Net.host(url) + ")", () -> urlMod(st, game, l, url, claimed, r));
            }
        }
        if (!viaModrinth.isEmpty()) {
            status.accept(L.t("st_modrinth"));
            run(r, "Modrinth", () -> modrinth(mc, viaModrinth, claimed, r));
        }
        if (!viaCf.isEmpty()) {
            if (cfg.curseforgeKey.isBlank()) r.errors.add("CurseForge: " + L.t("err_cf_key"));
            else {
                status.accept(L.t("st_curseforge"));
                run(r, "CurseForge", () -> curseforge(cfg.curseforgeKey.trim(), mc, viaCf, claimed, r));
            }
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
    /** "slowzhub-2.7.1.jar" -> "2.7.1", "malilib-fabric-1.21-0.21.10.jar" -> "1.21-0.21.10"; else the file name. */
    static String fileVersion(String fileName) {
        String s = fileName.replaceAll("(?i)\\.(jar|zip)$", "");
        String b = base(fileName);
        if (b.length() >= s.length()) return fileName;
        String v = s.substring(b.length()).replaceAll("^[-_+ ]v?", "");
        return v.isEmpty() ? fileName : v;
    }

    /** "litematica-fabric-1.21-0.19.61.jar" -> "Litematica", for a mod not installed yet. */
    static String prettyName(String fileName) {
        String b = base(fileName).replaceAll("(?i)[-_+ ](fabric|quilt|neoforge|forge|mc)$", "").replaceAll("[-_]+", " ").trim();
        if (b.isEmpty()) return fileName;
        StringBuilder out = new StringBuilder();
        for (String w : b.split(" ")) if (!w.isEmpty()) out.append(out.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return out.toString();
    }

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
    private static final Map<String, JsonArray> RELEASES = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A repository listed without a file pattern holds several mods, one release per version (like Slowzzl/slowz-mods):
     * every mod here is matched by name to the newest release jar with that name. Only .jar files count; modpack
     * files (.zip, .mrpack) in the same repository are not looked at.
     */
    private static void githubMany(Config.GitHub g, List<Local> locals, Set<String> claimed, Result r) throws IOException {
        githubMany(g, locals, claimed, r, false);
    }

    /**
     * A repository holding the releases of several mods: only .jar assets count. Installed mods get their newest jar;
     * with {@code offerNew} each other mod's newest release is offered too, unticked, for the player to choose.
     */
    private static void githubMany(Config.GitHub g, List<Local> locals, Set<String> claimed, Result r, boolean offerNew) throws IOException {
        Map<String, JsonObject[]> newest = new LinkedHashMap<>();
        for (JsonElement re : releases(g.repo)) {
            JsonObject rel = re.getAsJsonObject();
            if (rel.has("draft") && rel.get("draft").getAsBoolean()) continue;
            for (JsonElement ae : rel.getAsJsonArray("assets")) {
                String n = str(ae.getAsJsonObject(), "name").toLowerCase(Locale.ROOT);
                if (n.endsWith(".jar") && !n.contains("-sources") && !n.contains("-dev")) newest.putIfAbsent(base(n), new JsonObject[]{rel, ae.getAsJsonObject()});
            }
        }
        Set<String> have = new HashSet<>();
        for (Local l : locals) {
            String b = base(l.fileName);
            if (!newest.containsKey(b)) continue;
            have.add(b);
            if (claimed.contains(l.rel)) continue;
            github(new Config.GitHub(g.repo, ""), List.of(l), claimed, r, l);
        }
        if (!offerNew) return;
        for (Map.Entry<String, JsonObject[]> e : newest.entrySet()) {
            if (have.contains(e.getKey())) continue;
            JsonObject rel = e.getValue()[0], asset = e.getValue()[1];
            String an = str(asset, "name");
            Item it = new Item();
            it.id = "github:" + g.repo + "/" + e.getKey();
            it.name = prettyName(an);
            it.newVersion = fileVersion(an);
            it.fileName = an;
            it.dest = "mods/" + an;
            it.url = str(asset, "browser_download_url");
            String digest = str(asset, "digest");
            if (digest.startsWith("sha256:")) it.sha256 = digest.substring(7);
            it.size = asset.has("size") ? asset.get("size").getAsLong() : 0;
            it.source = "GitHub " + str(rel, "tag_name");
            it.channel = rel.has("prerelease") && rel.get("prerelease").getAsBoolean() ? "beta" : "release";
            it.page = str(rel, "html_url");
            it.selected = false;
            r.items.add(it);
        }
    }

    private static void github(Config.GitHub g, List<Local> locals, Set<String> claimed, Result r, Local forced) throws IOException {
        if (forced == null && g.pattern.isBlank()) {
            githubMany(g, locals, claimed, r);
            return;
        }
        // the newest release that has a matching jar: one repository can hold the releases of several mods
        Pattern pat = g.pattern.isBlank() ? null : glob(g.pattern);
        if (pat == null && forced != null) pat = Pattern.compile(Pattern.quote(base(forced.fileName)) + "[-_+ ]v?\\d.*\\.jar", Pattern.CASE_INSENSITIVE);
        JsonObject rel = null, asset = null;
        for (JsonElement re : releases(g.repo)) {
            JsonObject cand = re.getAsJsonObject();
            if (cand.has("draft") && cand.get("draft").getAsBoolean()) continue;
            for (JsonElement ae : cand.getAsJsonArray("assets")) {
                JsonObject a = ae.getAsJsonObject();
                String n = str(a, "name").toLowerCase(Locale.ROOT);
                if (!n.endsWith(".jar") || n.contains("-sources") || n.contains("-dev")) continue;
                if (pat == null || pat.matcher(str(a, "name")).matches()) {
                    asset = a;
                    break;
                }
            }
            if (asset != null) {
                rel = cand;
                break;
            }
        }
        if (asset == null) return;
        String an = str(asset, "name"), b = base(an);
        Local l = forced;
        for (Local x : locals) {
            if (l != null) break;
            boolean match = pat != null ? pat.matcher(x.fileName).matches() : base(x.fileName).equals(b);
            // already taken by a modpack (same file there, or the pack updates it): not a new mod, nothing to add
            if (match && claimed.contains(x.rel) && forced == null) return;
            if (claimed.contains(x.rel)) continue;
            if (match) {
                l = x;
                break;
            }
        }
        String tag = str(rel, "tag_name");
        // "slowzhub-2.7.0" -> "2.7.0": a tag can carry the mod's name in front of the version
        java.util.regex.Matcher tv = Pattern.compile("(\\d+(?:\\.\\d+)+.*)$").matcher(tag);
        if (tv.find()) tag = tv.group(1);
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

    /** The newest releases of a repository, newest first. */
    private static JsonArray releases(String repo) throws IOException {
        JsonArray a = RELEASES.get(repo);
        if (a != null) return a;
        a = Net.get("https://api.github.com/repos/" + repo + "/releases?per_page=100", Map.of("Accept", "application/vnd.github+json")).getAsJsonArray();
        RELEASES.put(repo, a);
        return a;
    }

    // ------------------------------------------------------------------ a direct link to a jar

    private static void urlMod(State st, Path game, Local l, String url, Set<String> claimed, Result r) throws IOException {
        claimed.add(l.rel);
        Path cache = game.resolve("slowzupdater").resolve("cache").resolve("url-" + Hashes.of(url.getBytes(StandardCharsets.UTF_8), "SHA-1").substring(0, 12) + ".jar");
        Net.cached(url, cache, st.etags);
        String sha1 = Hashes.of(cache, "SHA-1");
        if (sha1.equalsIgnoreCase(l.sha1)) return;
        Data.ModJar j = Data.ModJar.read(cache);
        String name = url.substring(url.lastIndexOf('/') + 1);
        int q = name.indexOf('?');
        if (q >= 0) name = name.substring(0, q);
        if (!name.toLowerCase(Locale.ROOT).endsWith(".jar")) name = l.fileName;
        Item it = new Item();
        it.id = "url:" + url;
        it.name = l.name();
        it.oldVersion = l.version();
        it.newVersion = j != null && j.version != null ? j.version : sha1.substring(0, 8);
        it.oldFile = l.rel;
        it.fileName = name;
        it.dest = "mods/" + name;
        it.url = url;
        it.sha1 = sha1;
        it.size = Files.size(cache);
        it.source = Net.host(url);
        it.page = url;
        r.items.add(it);
    }

    // ------------------------------------------------------------------ sources screen

    /** Every mod in mods/, its chosen source, and whether Modrinth / CurseForge (with a key) know that exact file. */
    public static List<ModInfo> discover(Config cfg, State st, Path game, List<LocalMod> mods, Consumer<String> status) {
        Result r = new Result();
        Net.apiCache = game.resolve("slowzupdater").resolve("cache").resolve("api");
        List<Local> locals = locals(cfg, game, mods, r);
        status.accept(L.t("st_hashing", locals.size()));
        Map<String, Local> bySha = new LinkedHashMap<>();
        Map<Long, Local> byFp = new LinkedHashMap<>();
        for (Local l : locals) {
            try {
                hash(st, l);
                bySha.putIfAbsent(l.sha1, l);
                byFp.putIfAbsent(l.murmur, l);
            } catch (IOException ignored) {
            }
        }
        st.save(game);
        Set<String> onMr = new HashSet<>();
        Set<Long> onCf = new HashSet<>();
        if (!bySha.isEmpty()) {
            status.accept(L.t("st_modrinth"));
            try {
                JsonObject body = new JsonObject();
                body.add("hashes", arr(bySha.keySet()));
                body.addProperty("algorithm", "sha1");
                onMr.addAll(Net.post("https://api.modrinth.com/v2/version_files", body, null).getAsJsonObject().keySet());
            } catch (Exception ignored) {
            }
        }
        if (!cfg.curseforgeKey.isBlank() && !byFp.isEmpty()) {
            status.accept(L.t("st_curseforge"));
            try {
                JsonObject body = new JsonObject();
                body.add("fingerprints", arr(byFp.keySet()));
                JsonObject data = Net.post("https://api.curseforge.com/v1/fingerprints/432", body, cfHeaders(cfg.curseforgeKey.trim())).getAsJsonObject().getAsJsonObject("data");
                for (JsonElement me : data.getAsJsonArray("exactMatches"))
                    onCf.add(me.getAsJsonObject().getAsJsonObject("file").get("fileFingerprint").getAsLong());
            } catch (Exception ignored) {
            }
        }
        List<ModInfo> out = new ArrayList<>();
        for (Local l : locals) {
            ModInfo m = new ModInfo();
            m.key = l.key();
            m.file = l.fileName;
            m.name = l.name();
            m.version = l.version();
            m.source = sourceOf(cfg, m.key, l.fileName);
            if (m.source.isEmpty() || m.source.equals(cfg.defaultSource))
                for (Config.GitHub g : cfg.github)
                    if (!g.pattern.isBlank() && glob(g.pattern).matcher(l.fileName).matches()) m.source = "github:" + g.repo;
            m.modrinth = l.sha1 != null && onMr.contains(l.sha1);
            m.curseforge = onCf.contains(l.murmur);
            out.add(m);
        }
        out.sort(Comparator.comparing(m -> m.name.toLowerCase(Locale.ROOT)));
        status.accept("");
        return out;
    }

    // ------------------------------------------------------------------ modpack links

    private static final Pattern GH_REPO = Pattern.compile("^(?:https?://)?(?:www\\.)?github\\.com/([^/]+)/([^/#?]+?)(?:\\.git)?/?(?:releases/?(?:latest/?)?)?$");
    private static final Pattern SHORT_REPO = Pattern.compile("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$");
    private static final Pattern MR_PACK = Pattern.compile("^(?:https?://)?(?:www\\.)?modrinth\\.com/modpack/([^/#?]+)");
    private static final Pattern CF_PACK = Pattern.compile("^(?:https?://)?(?:www\\.)?curseforge\\.com/minecraft/modpacks/([^/#?]+)");

    /**
     * Turns what the player pasted into a download: a GitHub repository (its latest release: .mrpack, else .zip), a
     * Modrinth or CurseForge modpack page (its newest file for this Minecraft), or a direct link. {url, version}.
     */
    static String[] resolvePack(Config cfg, String mc, String link) throws IOException {
        String u = link.trim();
        java.util.regex.Matcher gh = GH_REPO.matcher(u);
        if (gh.matches() || SHORT_REPO.matcher(u).matches()) {
            String repo = gh.matches() ? gh.group(1) + "/" + gh.group(2) : u;
            JsonObject rel = null, best = null;
            for (JsonElement re : releases(repo)) {
                JsonObject cand = re.getAsJsonObject();
                if (cand.has("draft") && cand.get("draft").getAsBoolean()) continue;
                JsonObject found = null;
                for (JsonElement ae : cand.getAsJsonArray("assets")) {
                    JsonObject a = ae.getAsJsonObject();
                    String n = str(a, "name").toLowerCase(Locale.ROOT);
                    if (n.endsWith(".mrpack")) {
                        found = a;
                        break;
                    }
                    if (found == null && (n.endsWith(".zip") || n.endsWith("manifest.json") || n.endsWith("modrinth.index.json"))) found = a;
                }
                if (found != null) {
                    rel = cand;
                    best = found;
                    break;
                }
            }
            if (best == null) throw new IOException(L.t("err_pack_none", repo));
            return new String[]{str(best, "browser_download_url"), str(rel, "tag_name"), repo.substring(repo.indexOf('/') + 1)};
        }
        java.util.regex.Matcher mr = MR_PACK.matcher(u);
        if (mr.find()) {
            String q = "?loaders=" + URLEncoder.encode("[\"fabric\"]", StandardCharsets.UTF_8) + "&game_versions=" + URLEncoder.encode("[\"" + mc + "\"]", StandardCharsets.UTF_8);
            JsonArray vs = Net.get("https://api.modrinth.com/v2/project/" + mr.group(1) + "/version" + q, null).getAsJsonArray();
            if (vs.isEmpty()) throw new IOException(L.t("err_pack_none", mr.group(1)));
            JsonObject v = vs.get(0).getAsJsonObject();
            JsonObject file = null;
            for (JsonElement fe : v.getAsJsonArray("files")) {
                JsonObject f = fe.getAsJsonObject();
                if (file == null || (f.has("primary") && f.get("primary").getAsBoolean())) file = f;
            }
            if (file == null) throw new IOException(L.t("err_pack_none", mr.group(1)));
            return new String[]{str(file, "url"), str(v, "version_number"), null};
        }
        java.util.regex.Matcher cf = CF_PACK.matcher(u);
        if (cf.find()) {
            if (cfg.curseforgeKey.isBlank()) throw new IOException(L.t("err_cf_key"));
            Map<String, String> h = cfHeaders(cfg.curseforgeKey.trim());
            JsonArray found = Net.get("https://api.curseforge.com/v1/mods/search?gameId=432&classId=4471&slug=" + URLEncoder.encode(cf.group(1), StandardCharsets.UTF_8), h)
                    .getAsJsonObject().getAsJsonArray("data");
            if (found.isEmpty()) throw new IOException(L.t("err_pack_none", cf.group(1)));
            long id = found.get(0).getAsJsonObject().get("id").getAsLong();
            JsonArray files = Net.get("https://api.curseforge.com/v1/mods/" + id + "/files?gameVersion=" + URLEncoder.encode(mc, StandardCharsets.UTF_8) + "&modLoaderType=4", h)
                    .getAsJsonObject().getAsJsonArray("data");
            JsonObject best = null;
            for (JsonElement fe : files) {
                JsonObject f = fe.getAsJsonObject();
                if (best == null || str(f, "fileDate").compareTo(str(best, "fileDate")) > 0) best = f;
            }
            if (best == null) throw new IOException(L.t("err_pack_none", cf.group(1)));
            if (str(best, "downloadUrl").isEmpty()) throw new IOException(L.t("err_pack_manual", "https://www.curseforge.com/minecraft/modpacks/" + cf.group(1)));
            return new String[]{str(best, "downloadUrl"), str(best, "displayName"), str(found.get(0).getAsJsonObject(), "name")};
        }
        return new String[]{u, "", null};
    }

    /** Folders taken from a plain zip of a game folder (a launcher instance), never saves, options or logs. */
    private static final List<String> PLAIN_DIRS = List.of("mods/", "config/", "defaultconfigs/", "kubejs/", "resourcepacks/", "shaderpacks/",
            "datapacks/", "global_packs/", "scripts/");

    /** A jar inside a zip whose fabric.mod.json says "environment": "client". */
    private static boolean clientOnly(ZipFile zf, ZipEntry jar) {
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(zf.getInputStream(jar))) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                if (!e.getName().equals("fabric.mod.json")) continue;
                JsonObject o = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                return "client".equals(str(o, "environment"));
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    /** In a plain zip: "" if mods/ is at the top, "Name/" if it sits in one folder, null if there is no mods/ at all. */
    private static String plainBase(ZipFile zf) {
        Enumeration<? extends ZipEntry> en = zf.entries();
        String found = null;
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            if (n.startsWith("mods/")) return "";
            int i = n.indexOf("/mods/");
            if (found == null && i > 0 && n.indexOf('/') == i) found = n.substring(0, i + 1);
        }
        return found;
    }

    // ------------------------------------------------------------------ modpacks
    private static final class PackCtx {
        String url, name, version;
        Path game;
        boolean full;
        List<Local> locals;
        Set<String> claimed;
        Map<String, String> index = new LinkedHashMap<>();
        /** files the pack has, but not for this side (client-only mods on a server) */
        Set<String> notHere = new HashSet<>();
        Result r;
    }

    private static void pack(Config cfg, State st, Path game, String mc, String url, List<Local> locals, Set<String> claimed,
                             boolean full, Result r) throws IOException {
        Path cache = game.resolve("slowzupdater").resolve("cache").resolve("pack-" + Hashes.of(url.getBytes(StandardCharsets.UTF_8), "SHA-1").substring(0, 12));
        String[] res = resolvePack(cfg, mc, url);
        Net.cached(res[0], cache, st.etags);
        byte[] head = new byte[2];
        try (InputStream in = Files.newInputStream(cache)) {
            if (in.read(head) < 2) throw new IOException(L.t("err_pack_empty"));
        }
        boolean zip = head[0] == 'P' && head[1] == 'K';
        ZipFile zf = zip ? new ZipFile(cache.toFile()) : null;
        try {
            JsonObject idx;
            String overridesDir;
            boolean plain = false;
            if (zf != null) {
                ZipEntry e = zf.getEntry("modrinth.index.json");
                if (e == null) e = zf.getEntry("manifest.json");
                if (e == null) {
                    // a plain zip of a game folder (like a launcher instance)
                    String b = plainBase(zf);
                    if (b == null) throw new IOException(L.t("err_pack_format"));
                    plain = true;
                    idx = new JsonObject();
                    idx.addProperty("name", res[2] != null ? res[2] : b.isEmpty() ? Net.host(url) : b.substring(0, b.length() - 1));
                    idx.addProperty("plainBase", b);
                } else {
                    try (InputStream in = zf.getInputStream(e)) {
                        idx = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                    }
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
            c.name = str(idx, "name").isEmpty() ? (res[2] != null ? res[2] : Net.host(url)) : str(idx, "name");
            if (plain) {
                c.version = res[1];
                overridesDir = str(idx, "plainBase");
            } else if (idx.has("formatVersion") && idx.has("files") && idx.has("dependencies")) {
                c.version = str(idx, "versionId");
                overridesDir = "overrides/";
                for (JsonElement fe : idx.getAsJsonArray("files")) {
                    JsonObject f = fe.getAsJsonObject();
                    JsonObject env = f.has("env") ? f.getAsJsonObject("env") : null;
                    if (env != null && "unsupported".equals(str(env, side))) {
                        String np = safe(str(f, "path"));
                        if (np != null) c.notHere.add(np);
                        continue;
                    }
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
                    else if (!plain && n.startsWith(side + "-overrides/")) rel = n.substring(side.length() + "-overrides/".length());
                    rel = safe(rel);
                    if (rel == null) continue;
                    if (plain) {
                        String rr = rel;
                        if (PLAIN_DIRS.stream().noneMatch(rr::startsWith)) continue;
                        // a plain zip has no side marks: a server leaves out client-only mods and client files
                        if (side.equals("server")) {
                            if (rr.startsWith("resourcepacks/") || rr.startsWith("shaderpacks/")) continue;
                            if (rr.startsWith("mods/") && rr.endsWith(".jar") && clientOnly(zf, e)) {
                                c.notHere.add(rr);
                                continue;
                            }
                        }
                    }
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
            // files the previous version of this pack installed and the new one dropped. Only when the pack is still the
            // same kind of file (a link that went from a big zip to a .mrpack lists files differently: nothing is
            // deleted then), and never a file changed since the pack put it there.
            if (c.version == null || c.version.isEmpty()) c.version = res[1];
            String kind = plain ? "plain" : zf == null ? "json" : zf.getEntry("modrinth.index.json") != null ? "mrpack" : "cf";
            Map<String, String> before = st.packs.getOrDefault(url, Map.of());
            boolean sameKind = kind.equals(before.get("#kind"));
            for (Map.Entry<String, String> be : before.entrySet()) {
                String p = be.getKey();
                if (p.startsWith("#")) continue;
                if (c.index.containsKey(p) || claimed.contains(p) || !Files.exists(game.resolve(p))) continue;
                boolean wrongSide = c.notHere.contains(p);
                if (!wrongSide && !sameKind) continue;
                if (!wrongSide && be.getValue() != null && !be.getValue().isEmpty()) {
                    try {
                        if (!Hashes.of(game.resolve(p), "SHA-1").equalsIgnoreCase(be.getValue())) continue;
                    } catch (IOException ex) {
                        continue;
                    }
                }
                Item it = new Item();
                it.id = "pack:" + url + "#rm:" + p;
                it.name = p.substring(p.lastIndexOf('/') + 1);
                it.oldVersion = it.name;
                it.oldFile = p;
                it.dest = p;
                it.fileName = it.name;
                it.remove = true;
                it.pack = true;
                it.packUrl = url;
                it.source = c.name;
                it.channel = wrongSide ? (side.equals("server") ? "client-only" : "server-only") : "release";
                r.items.add(it);
            }
            // the pack's own client-only files sitting on a server (put there by an older version): they break it
            Set<String> listed = new HashSet<>();
            for (Item x : r.items) if (x.remove && url.equals(x.packUrl)) listed.add(x.oldFile);
            for (String p : c.notHere) {
                if (listed.contains(p) || claimed.contains(p) || !p.startsWith("mods/") || !Files.exists(game.resolve(p))) continue;
                Item it = new Item();
                it.id = "pack:" + url + "#rm:" + p;
                it.name = p.substring(p.lastIndexOf('/') + 1);
                it.oldVersion = it.name;
                it.oldFile = p;
                it.dest = p;
                it.fileName = it.name;
                it.remove = true;
                it.pack = true;
                it.packUrl = url;
                it.source = c.name;
                it.channel = side.equals("server") ? "client-only" : "server-only";
                r.items.add(it);
            }
            c.index.put("#kind", kind);
            if (c.version != null && !c.version.isEmpty()) c.index.put("#version", c.version);
            c.index.put("#name", c.name);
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
        it.name = oldLocal != null ? oldLocal.name() : prettyName(fileName);
        it.oldVersion = oldLocal != null ? oldLocal.version() : oldFile != null ? fileName : null;
        it.newVersion = fileVersion(fileName);
        it.oldFile = oldFile;
        it.dest = path;
        it.fileName = fileName;
        it.url = url;
        it.sha1 = sha1;
        it.sha512 = sha512;
        it.size = size;
        it.source = c.name;
        it.pack = true;
        it.packUrl = c.url;
        it.live = livePath(path);
        it.reinstall = same;
        if (it.manual()) it.manualUrl = manualPage;
        it.selected = !it.manual();
        c.r.items.add(it);
    }
}
