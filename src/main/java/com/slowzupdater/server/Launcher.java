package com.slowzupdater.server;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * Main class of the jar, for servers: set slowzupdater-server.jar as the server's start file (in a panel like Enxada
 * Host, the "server jar"). It asks about updates in the console, puts them in place while nothing is loaded yet, and
 * then starts the real server jar in this same Java, so there is no restart and no extra memory.
 * <p>No Gson here: it is loaded from the server's libraries (or downloaded once) into a separate class loader.
 */
public final class Launcher {
    private static final String GSON = "com/google/code/gson/gson/2.11.0/gson-2.11.0.jar";
    private static final String GSON_SHA1 = "527175ca6d81050b53bdd4c457a6d6e017626b0e";

    private Launcher() {}

    private static void say(String s) {
        System.out.println("[SlowzUpdater] " + s);
    }

    public static void main(String[] args) throws Throwable {
        Path game = Path.of("").toAbsolutePath().normalize();
        Path self = null;
        try {
            self = Path.of(Launcher.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
        } catch (Exception ignored) {
        }
        String jar = null, mode = "same";
        try {
            Path gson = gson(game);
            try (URLClassLoader cl = new URLClassLoader(new URL[]{self.toUri().toURL(), gson.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
                String[] r = (String[]) cl.loadClass("com.slowzupdater.server.Console").getMethod("launcher", Path.class, Path.class, String[].class)
                        .invoke(null, game, self, args);
                jar = r[0];
                mode = r[1];
            }
        } catch (Throwable t) {
            Throwable c = t instanceof InvocationTargetException i && i.getCause() != null ? i.getCause() : t;
            say("could not check for updates (" + c + "); starting the server anyway");
        }
        if (jar == null) {
            Path p = findServerJar(game, self);
            if (p == null) {
                say("server jar not found: put its name in config/slowzupdater.json (\"serverJar\")");
                System.exit(1);
            }
            jar = p.toString();
        }
        System.setProperty("slowzupdater.launched", "true");
        System.gc();
        if (!"child".equalsIgnoreCase(mode) && same(Path.of(jar), args)) return;
        child(Path.of(jar), args);
    }

    /** Starts the server jar inside this Java, as if it had been started with -jar. False if it could not be loaded. */
    private static boolean same(Path jar, String[] args) throws Throwable {
        Method main;
        URLClassLoader cl;
        try {
            String mainClass;
            try (JarFile jf = new JarFile(jar.toFile())) {
                mainClass = jf.getManifest().getMainAttributes().getValue("Main-Class");
            }
            if (mainClass == null) throw new IOException("no Main-Class in " + jar.getFileName());
            System.setProperty("java.class.path", jar.toString());
            cl = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
            main = cl.loadClass(mainClass).getMethod("main", String[].class);
        } catch (Throwable t) {
            say("could not start " + jar.getFileName() + " in the same Java (" + t + "), starting a second one");
            return false;
        }
        say("-> " + jar.getFileName());
        Thread.currentThread().setContextClassLoader(cl);
        try {
            main.invoke(null, (Object) args);
        } catch (InvocationTargetException e) {
            throw e.getCause() == null ? e : e.getCause();
        }
        return true;
    }

    /** Fallback: a second Java with the same memory settings; this one waits and hands its exit code on. */
    private static void child(Path jar, String[] args) throws Exception {
        List<String> cmd = new ArrayList<>();
        cmd.add(ProcessHandle.current().info().command().orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString()));
        cmd.addAll(ManagementFactory.getRuntimeMXBean().getInputArguments());
        cmd.add("-Dslowzupdater.launched=true");
        cmd.add("-jar");
        cmd.add(jar.toString());
        cmd.addAll(List.of(args));
        say("-> " + jar.getFileName() + " (second Java)");
        Process p = new ProcessBuilder(cmd).inheritIO().start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (p.isAlive()) {
                p.destroy();
                try {
                    p.waitFor(60, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                }
            }
        }));
        System.exit(p.waitFor());
    }

    /** fabric-server-launch.jar, fabric-server-*.jar, then server.jar (never this jar or a mod). */
    static Path findServerJar(Path game, Path self) {
        List<Path> jars = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(game, "*.jar")) {
            for (Path p : ds) if (self == null || !p.toAbsolutePath().equals(self)) jars.add(p);
        } catch (IOException ignored) {
        }
        for (String want : List.of("fabric-server-launch.jar", "fabric-server", "server.jar")) {
            for (Path p : jars) {
                String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (n.equals(want) || (want.equals("fabric-server") && n.startsWith(want))) return p;
            }
        }
        for (Path p : jars) {
            String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
            if (!n.startsWith("slowzupdater") && hasMain(p)) return p;
        }
        return null;
    }

    private static boolean hasMain(Path p) {
        try (JarFile jf = new JarFile(p.toFile())) {
            return jf.getManifest() != null && jf.getManifest().getMainAttributes().getValue("Main-Class") != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** Gson from the server's libraries folder; on the very first start (no libraries yet) it is downloaded once. */
    private static Path gson(Path game) throws Exception {
        Path lib = game.resolve("libraries").resolve("com/google/code/gson/gson");
        if (Files.isDirectory(lib)) {
            try (Stream<Path> s = Files.walk(lib, 2)) {
                Path best = s.filter(p -> p.getFileName().toString().matches("gson-[0-9.]+\\.jar")).max((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString())).orElse(null);
                if (best != null) return best;
            }
        }
        Path own = game.resolve("slowzupdater").resolve("lib").resolve("gson-2.11.0.jar");
        if (Files.isRegularFile(own) && GSON_SHA1.equals(sha1(own))) return own;
        Files.createDirectories(own.getParent());
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build();
        Path tmp = own.resolveSibling("gson.part");
        HttpResponse<Path> r = http.send(HttpRequest.newBuilder(URI.create("https://repo1.maven.org/maven2/" + GSON)).timeout(Duration.ofSeconds(60)).build(),
                HttpResponse.BodyHandlers.ofFile(tmp));
        if (r.statusCode() != 200 || !GSON_SHA1.equals(sha1(tmp))) {
            Files.deleteIfExists(tmp);
            throw new IOException("gson download failed (HTTP " + r.statusCode() + ")");
        }
        Files.move(tmp, own, StandardCopyOption.REPLACE_EXISTING);
        return own;
    }

    private static String sha1(Path f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(f)) {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }
}
