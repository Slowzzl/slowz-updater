package com.slowzupdater.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.LongConsumer;

/**
 * Plain data and small tools shared by the game and the helper process (no Minecraft or Fabric classes here, so the
 * helper can run with only this jar and Gson on its classpath).
 */
public final class Data {
    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private Data() {}

    // ------------------------------------------------------------------ version
    public static final class Version {
        public static final String V;

        static {
            Properties p = new Properties();
            try (InputStream in = Data.class.getResourceAsStream("/slowzupdater.properties")) {
                if (in != null) p.load(in);
            } catch (Exception ignored) {
            }
            V = p.getProperty("version", "dev");
        }

        private Version() {}

        /** Compares versions number by number ("1.10.2" > "1.9"); text in between is ignored. */
        public static int compare(String a, String b) {
            String[] x = a.replaceAll("[^0-9]+", " ").trim().split(" "), y = b.replaceAll("[^0-9]+", " ").trim().split(" ");
            for (int i = 0; i < Math.max(x.length, y.length); i++) {
                long p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
                if (p != q) return Long.compare(p, q);
            }
            return 0;
        }

        private static long num(String s) {
            try {
                return s.isEmpty() ? 0 : Long.parseLong(s.length() > 15 ? s.substring(0, 15) : s);
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    // ------------------------------------------------------------------ hashes
    public static final class Hashes {
        private Hashes() {}

        public static String hex(byte[] b) {
            StringBuilder sb = new StringBuilder(b.length * 2);
            for (byte x : b) sb.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return sb.toString();
        }

        public static String of(byte[] data, String algo) {
            try {
                return hex(MessageDigest.getInstance(algo).digest(data));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        public static String of(Path f, String algo) throws IOException {
            try (InputStream in = Files.newInputStream(f)) {
                return of(in, algo);
            }
        }

        public static String of(InputStream in, String algo) throws IOException {
            try {
                MessageDigest md = MessageDigest.getInstance(algo);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                return hex(md.digest());
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        /** CurseForge fingerprint: MurmurHash2 (seed 1) of the file without tabs, newlines, carriage returns and spaces. */
        public static long murmur2(byte[] raw) {
            int len = 0;
            for (byte b : raw) if (b != 9 && b != 10 && b != 13 && b != 32) len++;
            byte[] d = new byte[len];
            int j = 0;
            for (byte b : raw) if (b != 9 && b != 10 && b != 13 && b != 32) d[j++] = b;
            final int m = 0x5bd1e995, r = 24;
            int h = 1 ^ len, i = 0, left = len;
            while (left >= 4) {
                int k = (d[i] & 0xff) | (d[i + 1] & 0xff) << 8 | (d[i + 2] & 0xff) << 16 | (d[i + 3] & 0xff) << 24;
                k *= m;
                k ^= k >>> r;
                k *= m;
                h *= m;
                h ^= k;
                i += 4;
                left -= 4;
            }
            switch (left) {
                case 3:
                    h ^= (d[i + 2] & 0xff) << 16;
                case 2:
                    h ^= (d[i + 1] & 0xff) << 8;
                case 1:
                    h ^= d[i] & 0xff;
                    h *= m;
                default:
            }
            h ^= h >>> 13;
            h *= m;
            h ^= h >>> 15;
            return h & 0xffffffffL;
        }
    }

    // ------------------------------------------------------------------ http
    public static final class Net {
        public static final String UA = "Slowzzl/slowz-updater/" + Version.V + " (github.com/Slowzzl/slowz-updater)";
        private static final HttpClient CLIENT = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(8))
                .build();

        private Net() {}

        private static HttpRequest.Builder req(String url, Map<String, String> headers, Duration timeout) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("User-Agent", UA);
            if (headers != null) headers.forEach(b::header);
            return b;
        }

        private static <T> HttpResponse<T> send(HttpRequest r, HttpResponse.BodyHandler<T> h) throws IOException {
            try {
                return CLIENT.send(r, h);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted");
            }
        }

        public static String host(String url) {
            try {
                String h = URI.create(url).getHost();
                return h == null ? url : h;
            } catch (Exception e) {
                return url;
            }
        }

        private static JsonElement json(HttpResponse<byte[]> r, String url) throws IOException {
            if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode() + " (" + host(url) + ")");
            return JsonParser.parseString(new String(r.body(), StandardCharsets.UTF_8));
        }

        /** where GitHub API answers are kept (set by the checker): asked again with their ETag, which GitHub does not count */
        public static volatile Path apiCache;

        public static JsonElement get(String url, Map<String, String> headers) throws IOException {
            Path dir = apiCache;
            if (dir == null || !url.startsWith("https://api.github.com/"))
                return json(send(req(url, headers, Duration.ofSeconds(20)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()), url);
            String key = Hashes.of(url.getBytes(StandardCharsets.UTF_8), "SHA-1").substring(0, 16);
            Path body = dir.resolve(key + ".json"), tagF = dir.resolve(key + ".etag");
            HttpRequest.Builder b = req(url, headers, Duration.ofSeconds(20)).GET();
            if (Files.exists(body) && Files.exists(tagF)) b.header("If-None-Match", Files.readString(tagF).trim());
            HttpResponse<byte[]> r;
            try {
                r = send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                if (Files.exists(body)) return JsonParser.parseString(Files.readString(body));
                throw e;
            }
            if (r.statusCode() == 304 && Files.exists(body)) return JsonParser.parseString(Files.readString(body));
            if ((r.statusCode() == 403 || r.statusCode() == 429) && Files.exists(body))
                return JsonParser.parseString(Files.readString(body)); // GitHub's hourly limit: the last answer is used
            if (r.statusCode() == 403 || r.statusCode() == 429) throw new IOException(L.t("err_gh_limit"));
            JsonElement j = json(r, url);
            try {
                Files.createDirectories(dir);
                Files.write(body, r.body());
                String t = r.headers().firstValue("ETag").orElse("");
                if (t.isEmpty()) Files.deleteIfExists(tagF);
                else Files.writeString(tagF, t);
            } catch (IOException ignored) {
            }
            return j;
        }

        public static JsonElement post(String url, JsonElement body, Map<String, String> headers) throws IOException {
            HttpRequest r = req(url, headers, Duration.ofSeconds(30)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            return json(send(r, HttpResponse.BodyHandlers.ofByteArray()), url);
        }

        /** Downloads url into file unless the server says (ETag) nothing changed since the last time. */
        public static Path cached(String url, Path file, Map<String, String> etags) throws IOException {
            HttpRequest.Builder b = req(url, null, Duration.ofMinutes(5)).GET();
            String tag = etags.get(url);
            if (tag != null && Files.exists(file)) b.header("If-None-Match", tag);
            HttpResponse<byte[]> r = send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() == 304) return file;
            if (r.statusCode() / 100 != 2) throw new IOException("HTTP " + r.statusCode() + " (" + host(url) + ")");
            Files.createDirectories(file.getParent());
            Files.write(file, r.body());
            r.headers().firstValue("ETag").ifPresentOrElse(t -> etags.put(url, t), () -> etags.remove(url));
            return file;
        }

        public static void download(String url, Path dest, LongConsumer progress) throws IOException {
            HttpResponse<InputStream> r = send(req(url, null, Duration.ofMinutes(15)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() / 100 != 2) {
                r.body().close();
                throw new IOException("HTTP " + r.statusCode() + " (" + host(url) + ")");
            }
            Files.createDirectories(dest.getParent());
            try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(dest)) {
                byte[] buf = new byte[65536];
                long total = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    total += n;
                    if (progress != null) progress.accept(total);
                }
            }
        }
    }

    // ------------------------------------------------------------------ one update
    /** One change: a new version of a file, a new file, or a file a modpack dropped. Paths are relative to the game folder. */
    public static final class Item {
        public String id, name, oldVersion, newVersion, oldFile, dest, fileName, url, sha1, sha512, sha256, source, channel, page, manualUrl, staged;
        public long size;
        /** applied right away while the game runs (resource packs, shader packs) */
        public boolean live;
        /** the file is deleted (the modpack no longer has it) */
        public boolean remove;
        /** part of a modpack */
        public boolean pack;
        /** the modpack link it belongs to */
        public String packUrl;
        /** same file downloaded again (reinstalling the whole modpack) */
        public boolean reinstall;
        public boolean selected = true;

        /** Key used to ignore or remember this exact update. */
        public String key() {
            return id + "@" + (remove ? "remove" : newVersion);
        }

        /** CurseForge files whose author forbids downloads by other programs: only the site can download them. */
        public boolean manual() {
            return !remove && (url == null || url.isEmpty());
        }

        public Item copy() {
            return GSON.fromJson(GSON.toJson(this), Item.class);
        }
    }

    /** A mod jar as the loader sees it: file (relative, e.g. mods/x.jar), display name, version, id. */
    public static final class LocalMod {
        public String file, name, version, id;

        public LocalMod() {}

        public LocalMod(String file, String name, String version, String id) {
            this.file = file;
            this.name = name;
            this.version = version;
            this.id = id;
        }
    }

    /** Reads fabric.mod.json straight from a jar, for when Fabric is not running (server console, helper). */
    public static final class ModJar {
        public String id, name, version, environment = "*";

        public static ModJar read(Path jar) {
            try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar.toFile())) {
                java.util.zip.ZipEntry e = z.getEntry("fabric.mod.json");
                if (e == null) return null;
                try (InputStream in = z.getInputStream(e)) {
                    com.google.gson.JsonObject o = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
                    ModJar m = new ModJar();
                    m.id = o.has("id") ? o.get("id").getAsString() : null;
                    m.name = o.has("name") ? o.get("name").getAsString() : m.id;
                    m.version = o.has("version") ? o.get("version").getAsString() : "?";
                    if (o.has("environment") && o.get("environment").isJsonPrimitive()) m.environment = o.get("environment").getAsString();
                    return m.id == null ? null : m;
                }
            } catch (Exception ex) {
                return null;
            }
        }

        /** every mod jar in mods/ with its metadata (the LocalMod list the checker uses for names and versions) */
        public static List<LocalMod> scan(Path game) {
            List<LocalMod> out = new ArrayList<>();
            try (java.nio.file.DirectoryStream<Path> ds = Files.newDirectoryStream(game.resolve("mods"), "*.jar")) {
                for (Path p : ds) {
                    ModJar m = read(p);
                    if (m != null) out.add(new LocalMod("mods/" + p.getFileName(), m.name, m.version, m.id));
                }
            } catch (IOException ignored) {
            }
            return out;
        }
    }

    // ------------------------------------------------------------------ config
    /** config/slowzupdater.json: where updates come from and when to ask. A modpack can ship it with its own sources. */
    public static final class Config {
        /** look for updates while the game opens, before Minecraft loads */
        public boolean checkOnLaunch = true;
        /** show the choice window before the game opens when something new turns up */
        public boolean askOnLaunch = true;
        /** look for updates in the background while playing (main menu panel) */
        public boolean checkInGame = true;
        /**
         * Where mods update from when the player gave a mod no source of its own: "" (nowhere: nothing is pulled
         * until the player chooses), "modrinth" or "curseforge".
         */
        public String defaultSource = "";
        /**
         * Source the player chose for each mod (key: mod id, or the file name without its version): "modrinth",
         * "curseforge", "github:owner/repo" (optionally "#asset-*.jar"), "url:https://..." (a direct jar link) or "off".
         */
        public Map<String, String> modSources = new LinkedHashMap<>();
        /** server: give players Modrinth download links for the mods that are there (saves the server's upload) */
        public boolean modrinthLinksForPlayers = true;
        /** optional CurseForge API key (console.curseforge.com), to recognise mods from CurseForge too */
        public String curseforgeKey = "";
        /** how long the check before the game opens may take; after that the game opens and the check goes on in the menu */
        public int launchTimeoutSeconds = 8;
        public List<GitHub> github = new ArrayList<>();
        /** modpack links: .mrpack, .zip (CurseForge), modrinth.index.json or manifest.json (a GitHub release or raw link, for example) */
        public List<String> packs = new ArrayList<>();
        /**
         * How modpack links are used: "pack" = the whole modpack (.mrpack / .zip / page, with its configs), "mods" =
         * only mod jars: a GitHub modpack repository is read release by release, each release's .jar files only
         * (.mrpack / .zip skipped); installed mods are updated and the rest are offered unticked, to choose.
         */
        public String packMode = "pack";
        /** updates the player chose to ignore (id@version) */
        public List<String> ignored = new ArrayList<>();
        /** file names in mods/ that are never touched */
        public List<String> neverTouch = new ArrayList<>();

        // ---- dedicated server (ignored by the game client)
        /** console language on the server: pt_br or en_us (empty = pt_br) */
        public String language = "";
        /** server jar that slowzupdater-server.jar starts after the updates; empty = find it (fabric-server*.jar, then server.jar) */
        public String serverJar = "";
        /** same = start the server in this same Java (no extra memory); child = start a second Java and wait for it */
        public String serverLaunch = "same";
        /** how long the console waits for an answer before going on by itself (a panel restarting the server is not blocked) */
        public int serverWaitSeconds = 120;
        /** what happens when nobody answers in time: skip, or all (every release update) */
        public String serverDefault = "skip";
        /** players who join get the server's mod list and can download whatever they are missing, then rejoin by themselves */
        public boolean syncClients = true;
        /** mods that are on no site (your own jars, edited jars) are sent to the players by the server itself */
        public boolean serveFiles = true;

        public static final class GitHub {
            /** owner/name */
            public String repo;
            /** release asset to take and the local file it replaces, e.g. slowzhub-*.jar; empty = same name as the asset without its version */
            public String pattern = "";

            public GitHub() {}

            public GitHub(String repo, String pattern) {
                this.repo = repo;
                this.pattern = pattern;
            }
        }

        /** True once the player chose at least one place to update from (the updater's own release does not count). */
        public boolean configured() {
            if (!packs.isEmpty() || !defaultSource.isBlank()) return true;
            for (String v : modSources.values()) if (!v.equals("off")) return true;
            for (GitHub g : github) if (!g.repo.equalsIgnoreCase("Slowzzl/slowz-updater")) return true;
            return false;
        }

        public static Path file(Path game) {
            return game.resolve("config").resolve("slowzupdater.json");
        }

        public static Config load(Path game) {
            Path f = file(game);
            Config c = null;
            if (Files.exists(f)) {
                try {
                    c = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Config.class);
                } catch (Exception ignored) {
                }
            }
            boolean fresh = c == null;
            if (fresh) {
                c = new Config();
                c.github.add(new GitHub("Slowzzl/slowz-updater", "slowzupdater-*.jar"));
            }
            if (c.github == null) c.github = new ArrayList<>();
            if (c.modSources == null) c.modSources = new LinkedHashMap<>();
            if (c.defaultSource == null) c.defaultSource = "";
            c.modSources.values().removeIf(v -> v == null || v.isBlank());
            if (c.packs == null) c.packs = new ArrayList<>();
            if (c.ignored == null) c.ignored = new ArrayList<>();
            if (c.neverTouch == null) c.neverTouch = new ArrayList<>();
            if (c.curseforgeKey == null) c.curseforgeKey = "";
            if (c.language == null) c.language = "";
            if (c.serverJar == null) c.serverJar = "";
            if (c.serverLaunch == null || c.serverLaunch.isBlank()) c.serverLaunch = "same";
            if (c.serverDefault == null || c.serverDefault.isBlank()) c.serverDefault = "skip";
            if (c.serverWaitSeconds == 30) c.serverWaitSeconds = 120; // the old default was too short
            c.serverWaitSeconds = Math.max(0, Math.min(3600, c.serverWaitSeconds));
            c.github.removeIf(g -> g == null || g.repo == null || g.repo.isBlank());
            for (GitHub g : c.github) if (g.pattern == null) g.pattern = "";
            c.packs.removeIf(s -> s == null || s.isBlank());
            // github.com/owner/repo/releases and github.com/owner/repo are the same modpack: keep one owner/repo
            java.util.regex.Pattern gh = java.util.regex.Pattern.compile("^(?i)(?:https?://)?(?:www\\.)?github\\.com/([^/\\s]+)/([^/\\s#?]+?)(?:\\.git)?(?:/.*)?$");
            List<String> norm = new ArrayList<>();
            for (String p : c.packs) {
                java.util.regex.Matcher m = gh.matcher(p.trim());
                String n = m.matches() ? m.group(1) + "/" + m.group(2) : p.trim();
                if (!norm.contains(n)) norm.add(n);
            }
            c.packs = norm;
            if (fresh) c.save(game);
            return c;
        }

        public synchronized void save(Path game) {
            try {
                Path f = file(game);
                Files.createDirectories(f.getParent());
                Files.writeString(f, GSON.toJson(this), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ state
    /** slowzupdater/state.json: hash cache, ETags, files each modpack installed, updates already shown. */
    public static final class State {
        public Map<String, FileHash> hashes = new HashMap<>();
        public Map<String, String> etags = new HashMap<>();
        /** pack url -> (path -> sha1) of the files that pack put in the game folder */
        public Map<String, Map<String, String>> packs = new HashMap<>();
        /** updates already shown in the window before the game (id@version): it only opens again for something new */
        public Set<String> prompted = new HashSet<>();

        public static final class FileHash {
            public long size, mtime, murmur;
            public String sha1;
        }

        public static Path file(Path game) {
            return game.resolve("slowzupdater").resolve("state.json");
        }

        public static State load(Path game) {
            Path f = file(game);
            State s = null;
            if (Files.exists(f)) {
                try {
                    s = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), State.class);
                } catch (Exception ignored) {
                }
            }
            if (s == null) s = new State();
            if (s.hashes == null) s.hashes = new HashMap<>();
            if (s.etags == null) s.etags = new HashMap<>();
            if (s.packs == null) s.packs = new HashMap<>();
            if (s.prompted == null) s.prompted = new HashSet<>();
            return s;
        }

        public synchronized void save(Path game) {
            try {
                Path f = file(game);
                Files.createDirectories(f.getParent());
                Files.writeString(f, GSON.toJson(this), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ plan for the helper
    /** What the helper process gets: the updates, the game to wait for, and how to open it again. */
    public static final class Plan {
        public long pid;
        public String gameDir, workDir, lang, mc;
        /** full command that opens the game again; empty = do not reopen */
        public List<String> relaunch = new ArrayList<>();
        public List<Item> items = new ArrayList<>();
        public List<LocalMod> mods = new ArrayList<>();
        /** the window looks for updates itself (the game did not finish looking in time) */
        public boolean checkNow;
        /** pack url -> (path -> sha1) of the new pack version, saved once the files are in place */
        public Map<String, Map<String, String>> packIndex = new HashMap<>();

        public static Path pending(Path game) {
            return game.resolve("slowzupdater").resolve("pending.json");
        }

        public void write(Path f) throws IOException {
            Files.createDirectories(f.getParent());
            Files.writeString(f, GSON.toJson(this), StandardCharsets.UTF_8);
        }

        public static Plan read(Path f) throws IOException {
            Plan p = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Plan.class);
            if (p.items == null) p.items = new ArrayList<>();
            if (p.mods == null) p.mods = new ArrayList<>();
            if (p.relaunch == null) p.relaunch = new ArrayList<>();
            if (p.packIndex == null) p.packIndex = new HashMap<>();
            return p;
        }
    }
}
