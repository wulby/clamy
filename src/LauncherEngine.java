import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import java.util.zip.*;

/**
 * Clamy's engine: talks to Mojang (versions/assets), Fabric (loader profiles),
 * Modrinth (the official OneClient modpack) and GitHub (official OneClient app).
 * Pure JDK 27 — no external libraries to install.
 */
public class LauncherEngine {
    public static final String MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    public static final String MODRINTH_PROJECT = "QhX1nx34"; // OneClient (Modpack) by Polyfrost
    public static final String USER_AGENT = "ClamyLauncher/1.0 (Minecraft launcher)";

    public interface Progress {
        void log(String line);
        void task(String phase, int done, int total);
    }
    public static class Cancelled extends RuntimeException { }
    public static class EngineException extends RuntimeException {
        public EngineException(String m) { super(m); }
        public EngineException(String m, Throwable c) { super(m, c); }
    }

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    public final AtomicBoolean cancelled = new AtomicBoolean(false);
    private Progress progress = new Progress() {
        public void log(String l) { System.out.println(l); }
        public void task(String p, int d, int t) { }
    };
    public void setProgress(Progress p) { this.progress = p; }
    private void log(String l) { progress.log(l); }
    private void checkCancel() { if (cancelled.get()) throw new Cancelled(); }

    public record VersionEntry(String id, String type, String url, String releaseTime) {}
    public record Manifest(String latestRelease, String latestSnapshot, List<VersionEntry> versions) {}
    private record LibItem(String url, Path dest, String sha1, boolean nativeJar, String kind) {}
    public record JavaChoice(String path, String version, String warning) {}
    public record FabricInstall(String versionId, String minecraftVersion, String loaderVersion) {}
    public record ModpackInstance(String name, String minecraftVersion, String fabricVersionId, Path gameDir) {}
    public record DownloadAsset(String name, String url, long size) {}

    // ------------------------------------------------------------------ HTTP
    public String fetchText(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", USER_AGENT).GET().build();
            HttpResponse<String> r = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (r.statusCode() != 200) throw new EngineException("Server returned " + r.statusCode() + " for " + url);
            return r.body();
        } catch (EngineException e) { throw e; }
        catch (Exception e) { throw new EngineException("Could not reach the internet (“" + e.getMessage() + "”). Check your connection and try again.", e); }
    }

    private boolean download(String url, Path dest, String sha1, String kind) {
        checkCancel();
        try {
            if (Files.exists(dest) && Files.size(dest) > 0 && (sha1 == null || sha1.equals(sha1Of(dest)))) return true;
            Files.createDirectories(dest.getParent());
            Path tmp = dest.resolveSibling(dest.getFileName() + ".part");
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5))
                    .header("User-Agent", USER_AGENT).GET().build();
            HttpResponse<InputStream> r = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            if (r.statusCode() != 200) throw new EngineException("Download failed (" + r.statusCode() + "): " + url);
            try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) >= 0) { checkCancel(); out.write(buf, 0, n); }
            }
            if (sha1 != null && !sha1.equals(sha1Of(tmp))) {
                Files.deleteIfExists(tmp);
                throw new EngineException("Downloaded file was damaged (checksum mismatch). Try again.");
            }
            Files.move(tmp, dest, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (EngineException e) { throw e; }
        catch (Cancelled e) { throw e; }
        catch (Exception e) { throw new EngineException("Download failed for " + dest.getFileName() + ": " + e.getMessage(), e); }
    }

    static String sha1Of(Path p) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(p)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) >= 0) md.update(b, 0, n); }
            return HexFormat.of().formatHex(md.digest());
        } catch (Exception e) { return ""; }
    }

    // ------------------------------------------------------------------ Mojang
    public Manifest fetchManifest() {
        Map<String,Object> m = Json.obj(Json.parse(fetchText(MANIFEST_URL)));
        Map<String,Object> latest = Json.get(m, "latest");
        List<VersionEntry> out = new ArrayList<>();
        for (Object o : Json.arr(m.get("versions"))) {
            Map<String,Object> v = Json.obj(o);
            out.add(new VersionEntry(Json.getStr(v, "id"), Json.getStr(v, "type"), Json.getStr(v, "url"), Json.getStr(v, "releaseTime")));
        }
        return new Manifest(Json.getStr(latest, "release"), Json.getStr(latest, "snapshot"), out);
    }

    public Path versionsDir(Path gameDir) { return gameDir.resolve("versions"); }
    public boolean isInstalled(Path gameDir, String id) {
        return Files.exists(versionsDir(gameDir).resolve(id).resolve(id + ".jar"))
            && Files.exists(versionsDir(gameDir).resolve(id).resolve(id + ".json"));
    }
    public List<String> listInstalledIds(Path gameDir) {
        List<String> out = new ArrayList<>();
        Path v = versionsDir(gameDir);
        if (!Files.isDirectory(v)) return out;
        try (var stream = Files.list(v)) {
            stream.filter(Files::isDirectory).sorted().forEach(d -> {
                String id = d.getFileName().toString();
                if (Files.exists(d.resolve(id + ".json"))) out.add(id);
            });
        } catch (Exception ignored) { }
        return out;
    }

    /** Load a version JSON, resolving "inheritsFrom" (how Fabric versions build on vanilla). */
    public Map<String,Object> loadResolvedVersion(Path gameDir, String id) {
        Path f = versionsDir(gameDir).resolve(id).resolve(id + ".json");
        if (!Files.exists(f)) throw new EngineException("Version “" + id + "” is not installed yet. Click Install first.");
        try {
            Map<String,Object> own = Json.obj(Json.parse(Files.readString(f, StandardCharsets.UTF_8)));
            String parent = Json.getStr(own, "inheritsFrom");
            if (parent == null) return own;
            Map<String,Object> base = loadResolvedVersion(gameDir, parent);
            Map<String,Object> merged = new LinkedHashMap<>(base);
            // libraries: base + own (own wins on duplicate maven name)
            Map<String,Object> byName = new LinkedHashMap<>();
            for (Object l : Json.arr(base.get("libraries"))) byName.put(Json.getStr(Json.obj(l), "name"), l);
            for (Object l : Json.arr(own.get("libraries"))) byName.put(Json.getStr(Json.obj(l), "name"), l);
            merged.put("libraries", new ArrayList<>(byName.values()));
            // arguments: concatenate jvm and game arrays
            Map<String,Object> args = new LinkedHashMap<>(Json.get(base, "arguments"));
            Map<String,Object> ownArgs = Json.get(own, "arguments");
            for (String k : List.of("jvm", "game")) {
                List<Object> both = new ArrayList<>(Json.arr(args.get(k)));
                both.addAll(Json.arr(ownArgs.get(k)));
                if (!both.isEmpty()) args.put(k, both);
            }
            if (!ownArgs.isEmpty()) merged.put("arguments", args);
            for (var e : own.entrySet()) {
                if (!e.getKey().equals("libraries") && !e.getKey().equals("arguments") && !e.getKey().equals("inheritsFrom"))
                    merged.put(e.getKey(), e.getValue());
            }
            merged.put("_clamyBaseId", parent);
            return merged;
        } catch (EngineException e) { throw e; }
        catch (Exception e) { throw new EngineException("Could not read version “" + id + "”: " + e.getMessage(), e); }
    }

    public void installVersion(Path gameDir, String id, String versionUrl) {
        Path dir = versionsDir(gameDir).resolve(id);
        try {
            Files.createDirectories(dir);
            Path jsonFile = dir.resolve(id + ".json");
            if (versionUrl == null && !Files.exists(jsonFile)) {
                // Play button passes no URL for a version that has never been downloaded —
                // resolve it from Mojang's manifest instead of failing on the missing JSON.
                log("Looking up “" + id + "” in Mojang's version list…");
                String found = fetchManifest().versions().stream().filter(v -> v.id().equals(id)).findFirst()
                        .map(VersionEntry::url).orElse(null);
                if (found == null) throw new EngineException("Minecraft “" + id + "” was not found in Mojang's version list. Open Versions and pick one there.");
                versionUrl = found;
            }
            if (versionUrl != null) {
                log("Checking “" + id + "” details from Mojang…");
                String text = fetchText(versionUrl);
                Files.writeString(jsonFile, text, StandardCharsets.UTF_8);
            }
            Map<String,Object> own = Json.obj(Json.parse(Files.readString(jsonFile, StandardCharsets.UTF_8)));
            String parent = Json.getStr(own, "inheritsFrom");
            if (parent != null && !isInstalled(gameDir, parent)) {
                log("This version needs Minecraft “" + parent + "” underneath it — installing that first…");
                Manifest mf = fetchManifest();
                String pUrl = mf.versions().stream().filter(v -> v.id().equals(parent)).findFirst()
                        .map(VersionEntry::url).orElse(null);
                if (pUrl == null) throw new EngineException("Could not find base version “" + parent + "” from Mojang.");
                installVersion(gameDir, parent, pUrl);
            }
            installResolved(gameDir, id, loadResolvedVersion(gameDir, id));
        } catch (EngineException | Cancelled e) { throw e; }
        catch (Exception e) { throw new EngineException("Install failed: " + e.getMessage(), e); }
    }

    private void installResolved(Path gameDir, String id, Map<String,Object> version) {
        List<LibItem> items = collectLibraries(gameDir, version);
        // client jar
        Map<String,Object> client = Json.get(Json.get(version, "downloads"), "client");
        if (!client.isEmpty()) items.add(0, new LibItem(Json.getStr(client, "url"),
                versionsDir(gameDir).resolve(id).resolve(id + ".jar"), Json.getStr(client, "sha1"), false, "game"));
        // assets index + objects
        Map<String,Object> assetIndex = Json.get(version, "assetIndex");
        List<LibItem> assetItems = new ArrayList<>();
        Map<String,String> assetPaths = new LinkedHashMap<>(); // hash -> logical path
        boolean virtual = false, mapToResources = false;
        if (assetIndex != null && !assetIndex.isEmpty()) {
            String indexId = Json.getStr(assetIndex, "id");
            Path indexFile = gameDir.resolve("assets/indexes/" + indexId + ".json");
            download(Json.getStr(assetIndex, "url"), indexFile, Json.getStr(assetIndex, "sha1"), "assets index");
            try {
                Map<String,Object> idx = Json.obj(Json.parse(Files.readString(indexFile, StandardCharsets.UTF_8)));
                virtual = idx.get("virtual") instanceof Boolean b && b;
                mapToResources = idx.get("map_to_resources") instanceof Boolean b && b;
                for (var e : Json.get(idx, "objects").entrySet()) {
                    String hash = Json.getStr(Json.obj(e.getValue()), "hash");
                    if (hash == null || hash.length() < 2) continue;
                    Path dest = gameDir.resolve("assets/objects/" + hash.substring(0, 2) + "/" + hash);
                    assetItems.add(new LibItem("https://resources.download.minecraft.net/" + hash.substring(0, 2) + "/" + hash, dest, hash, false, "assets"));
                    assetPaths.put(hash, e.getKey());
                }
            } catch (Exception e) { throw new EngineException("Could not read the asset index: " + e.getMessage(), e); }
        }

        int total = items.size() + assetItems.size() + 1;
        int done = 0;
        log("Downloading game files for “" + id + "”…");
        for (LibItem it : items) {
            checkCancel();
            progress.task(it.kind().equals("assets") ? "Downloading assets" : "Downloading game files (" + it.dest().getFileName() + ")", done, total);
            boolean skip = Files.exists(it.dest()) && it.sha1() != null && it.sha1().equals(sha1Of(it.dest()));
            if (!skip) download(it.url(), it.dest(), it.sha1(), it.kind());
            if (it.nativeJar()) extractNatives(it.dest(), versionsDir(gameDir).resolve(id).resolve("natives"));
            done++; progress.task("Downloading game files", done, total);
        }
        log("Downloading textures, sounds and language files (" + assetItems.size() + " files — only missing ones)…");
        for (LibItem it : assetItems) {
            checkCancel();
            if (!(Files.exists(it.dest()) && it.sha1() != null && it.sha1().equals(sha1Of(it.dest())))) {
                download(it.url(), it.dest(), it.sha1(), "assets");
                String logical = assetPaths.get(it.sha1());
                if ((virtual || mapToResources) && logical != null) {
                    try {
                        Path copyDest = (virtual ? gameDir.resolve("assets/virtual/" + Json.getStr(assetIndex, "id"))
                                                 : gameDir.resolve("resources")).resolve(logical);
                        Files.createDirectories(copyDest.getParent());
                        if (!Files.exists(copyDest)) Files.copy(it.dest(), copyDest);
                    } catch (Exception ignored) { }
                }
            }
            done++; progress.task("Downloading assets", done, total);
        }
        progress.task("Ready", total, total);
        log("“" + id + "” is installed and ready to play.");
    }

    private void extractNatives(Path jar, Path outDir) {
        try {
            Files.createDirectories(outDir);
            try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(jar))) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    String name = e.getName();
                    if (name.startsWith("META-INF") || name.endsWith("/") || name.contains("signature")) continue;
                    Path dest = outDir.resolve(name).normalize();
                    if (!dest.startsWith(outDir)) continue;
                    Files.createDirectories(dest.getParent());
                    Files.copy(zin, dest, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (Exception e) { log("Warning: could not unpack native library " + jar.getFileName() + " (" + e.getMessage() + ")"); }
    }

    // ------------------------------------------------------------------ libraries & rules
    static String osKey() {
        String n = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (n.contains("win")) return "windows";
        if (n.contains("mac") || n.contains("osx") || n.contains("darwin")) return "osx";
        return "linux";
    }
    static String archKey() {
        String a = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (a.contains("aarch64") || a.contains("arm64")) return "arm64";
        if (a.contains("64")) return "x86_64";
        return "x86";
    }

    /** Mojang's rules format: last matching rule wins; no rules = allowed. */
    static boolean rulesAllow(Object rulesObj, boolean customRes) {
        List<Object> rules = Json.arr(rulesObj);
        if (rules.isEmpty()) return true;
        boolean result = false;
        String os = osKey(), arch = archKey(), osVer = System.getProperty("os.version", "");
        for (Object ro : rules) {
            Map<String,Object> r = Json.obj(ro);
            Map<String,Object> jos = Json.get(r, "os");
            boolean match = true;
            if (!jos.isEmpty()) {
                if (Json.getStr(jos, "name") != null && !Json.getStr(jos, "name").equals(os)) match = false;
                if (Json.getStr(jos, "arch") != null && !Json.getStr(jos, "arch").equalsIgnoreCase(arch)) match = false;
                if (Json.getStr(jos, "version") != null && !Pattern.compile(Json.getStr(jos, "version")).matcher(osVer).find()) match = false;
            }
            Map<String,Object> feats = Json.get(r, "features");
            if (!feats.isEmpty()) {
                // Clamy only ever provides the custom-resolution feature. Demo/quick-play
                // features must NOT match, or every variant expands at once and the game
                // crashes with "Only one quick play option can be specified".
                for (var f : feats.entrySet()) {
                    boolean want = f.getValue() instanceof Boolean b ? b : true;
                    boolean have = f.getKey().equals("has_custom_resolution") && customRes;
                    if (want != have) match = false;
                }
            }
            if (match) result = "allow".equals(Json.getStr(r, "action"));
        }
        return result;
    }

    private List<LibItem> collectLibraries(Path gameDir, Map<String,Object> version) {
        List<LibItem> out = new ArrayList<>();
        for (Object lo : Json.arr(version.get("libraries"))) {
            Map<String,Object> lib = Json.obj(lo);
            if (!rulesAllow(lib.get("rules"), false)) continue;
            Map<String,Object> dl = Json.get(lib, "downloads");
            // plain artifact
            Map<String,Object> art = Json.get(dl, "artifact");
            String url = Json.getStr(art, "url"), path = Json.getStr(art, "path"), sha = Json.getStr(art, "sha1");
            boolean gav = false;
            if (url == null && Json.getStr(lib, "name") != null) { // older maven-style entry (e.g. some Fabric libs)
                String[] gavParts = gavToPath(Json.getStr(lib, "name"));
                if (gavParts != null) {
                    String base = Json.getStr(lib, "url"); if (base == null) base = "https://maven.fabricmc.net/";
                    url = base + gavParts[0]; path = gavParts[0]; gav = true;
                }
            }
            if (url != null && path != null) {
                boolean isNative = path.contains("natives") || path.contains("-natives-");
                out.add(new LibItem(url, gameDir.resolve("libraries").resolve(path), gav ? Json.getStr(lib, "sha1") : sha, isNative, "libraries"));
            }
            // natives classifier (pre-1.19 style)
            Map<String,Object> natives = Json.get(lib, "natives");
            Map<String,Object> classifiers = Json.get(dl, "classifiers");
            if (!natives.isEmpty() && !classifiers.isEmpty()) {
                String key = Json.getStr(natives, osKey());
                if (key != null) {
                    String cls = key.replace("${arch}", archKey().equals("x86_64") || archKey().equals("arm64") ? "64" : "32");
                    Map<String,Object> c = Json.get(classifiers, cls);
                    if (!c.isEmpty()) out.add(new LibItem(Json.getStr(c, "url"), gameDir.resolve("libraries").resolve(Json.getStr(c, "path")),
                            Json.getStr(c, "sha1"), true, "libraries"));
                }
            }
        }
        return out;
    }

    static String[] gavToPath(String gavName) {
        String[] p = gavName.split(":");
        if (p.length < 3) return null;
        String rel = p[0].replace('.', '/') + "/" + p[1] + "/" + p[2] + "/" + p[1] + "-" + p[2] + ".jar";
        return new String[]{rel};
    }

    private List<Path> classpathOf(Path gameDir, Map<String,Object> version) {
        List<Path> cp = new ArrayList<>();
        // Include natives jars on the classpath too: modern LWJGL/Netty/JNA extract their
        // libraries from classpath resources themselves (SharedLibraryExtractPath), and
        // excluding them caused "Failed to locate library: liblwjgl.dylib" crashes.
        // Extraction to the natives folder still happens as a fallback for older versions.
        for (LibItem it : collectLibraries(gameDir, version)) cp.add(it.dest());
        return cp;
    }

    // ------------------------------------------------------------------ Java detection
    public JavaChoice detectJava(ClamySettings s, String versionId) {
        if (s.javaPath != null && !s.javaPath.isBlank() && Files.exists(Path.of(s.javaPath))) {
            String v = javaVersionAt(Path.of(s.javaPath).getParent().getParent());
            return new JavaChoice(s.javaPath, v, "");
        }
        int need = requiredJavaMajor(versionId);
        List<Path> homes = new ArrayList<>();
        homes.add(Path.of(System.getProperty("java.home")));
        String os = osKey();
        try {
            if (os.equals("osx")) {
                Path jvms = Path.of("/Library/JavaVirtualMachines");
                if (Files.isDirectory(jvms)) try (var st = Files.list(jvms)) {
                    st.filter(Files::isDirectory).forEach(d -> homes.add(d.resolve("Contents/Home")));
                }
            } else if (os.equals("linux")) {
                Path base = Path.of("/usr/lib/jvm");
                if (Files.isDirectory(base)) try (var st = Files.list(base)) { st.filter(Files::isDirectory).forEach(homes::add); }
            } else {
                Path base = Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"), "Java");
                if (Files.isDirectory(base)) try (var st = Files.list(base)) { st.filter(Files::isDirectory).forEach(homes::add); }
            }
        } catch (Exception ignored) { }
        // also look under clamy runtimes and common downloads-independent places
        JavaChoice best = null; int bestScore = -1;
        for (Path h : homes) {
            Path bin = h.resolve("bin/java" + (os.equals("windows") ? ".exe" : ""));
            if (!Files.exists(bin)) continue;
            String vs = javaVersionAt(h); int major = parseMajor(vs);
            if (major <= 0) continue;
            int score;
            if (major == need) score = 100;
            else if (major > need && need >= 17) score = 80 - Math.min(30, major - need);
            else if (major > need) score = 60;
            else score = Math.max(0, 40 - (need - major) * 5);
            if (score > bestScore) { bestScore = score; best = new JavaChoice(bin.toString(), vs, ""); }
        }
        if (best == null) return new JavaChoice(Path.of(System.getProperty("java.home"), "bin", os.equals("windows") ? "java.exe" : "java").toString(),
                System.getProperty("java.version"), "Clamy could not find a separate Java install, so it will try with Java " + System.getProperty("java.version") + ".");
        String warn = "";
        int major = parseMajor(best.version());
        if (major < need) warn = "Minecraft " + versionId + " ideally needs Java " + need + " (or newer). Clamy found Java " + best.version() + " — the game may refuse to start. You can pick a different Java in Settings.";
        return new JavaChoice(best.path(), best.version(), warn);
    }
    static int requiredJavaMajor(String versionId) {
        try {
            String[] p = versionId.replaceAll("[^0-9.]", "").split("\\.");
            int major = p.length > 0 && !p[0].isBlank() ? Integer.parseInt(p[0]) : 1;
            if (major >= 20) return 21; // Mojang's new 26.x numbering (2026+) is a Java 21-era client
            int minor = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            int patch = p.length > 2 ? Integer.parseInt(p[2].replaceAll("\\D.*", "")) : 0;
            if (minor > 20 || (minor == 20 && patch >= 5)) return 21;
            if (minor >= 18) return 17;
            if (minor >= 17) return 16;
            if (minor >= 13) return 8;
            return 8;
        } catch (Exception e) { return 17; }
    }
    static String javaVersionAt(Path home) {
        try {
            Path rel = home.resolve("release");
            if (Files.exists(rel)) for (String line : Files.readAllLines(rel))
                if (line.startsWith("JAVA_VERSION=")) return line.substring(13).replace("\"", "").trim();
        } catch (Exception ignored) { }
        return "";
    }
    static int parseMajor(String v) {
        if (v == null || v.isBlank()) return -1;
        String[] p = v.split("[^0-9]+");
        for (String x : p) if (!x.isBlank()) { try { int n = Integer.parseInt(x); return n == 1 && p.length > 1 ? Integer.parseInt(p[1]) : n; } catch (Exception ignored) { } }
        return -1;
    }

    // ------------------------------------------------------------------ launch
    public List<String> buildCommand(ClamySettings s, Path gameDir, Path instanceDir, String versionId, int[] resolution) {
        Map<String,Object> version = loadResolvedVersion(gameDir, versionId);
        String baseId = Json.getStr(version, "_clamyBaseId");
        String effectiveId = baseId != null ? baseId : versionId;
        JavaChoice jc = detectJava(s, effectiveId);
        if (!jc.warning().isBlank()) log(jc.warning());
        log("Using Java " + jc.version() + "  (" + jc.path() + ")");

        Path nativesDir = versionsDir(gameDir).resolve(versionId).resolve("natives");
        List<Path> libs = classpathOf(gameDir, version);
        Path clientJar = versionsDir(gameDir).resolve(effectiveId).resolve(effectiveId + ".jar");
        if (!Files.exists(clientJar)) clientJar = versionsDir(gameDir).resolve(versionId).resolve(versionId + ".jar");
        List<Path> cp = new ArrayList<>(libs); cp.add(clientJar);
        String sep = System.getProperty("path.separator");
        StringBuilder cpStr = new StringBuilder();
        for (Path p : cp) { if (cpStr.length() > 0) cpStr.append(sep); cpStr.append(p); }

        Map<String,String> subs = new HashMap<>();
        String name = s.accountName == null || s.accountName.isBlank() ? "Player" : s.accountName.trim();
        subs.put("auth_player_name", name);
        subs.put("auth_uuid", offlineUuid(name).toString().replace("-", ""));
        subs.put("auth_access_token", "clamy-offline-token");
        subs.put("auth_xuid", "0"); subs.put("clientid", "0"); subs.put("user_type", "legacy");
        subs.put("version_name", versionId);
        subs.put("version_type", Json.getStr(version, "type") != null ? Json.getStr(version, "type") : "release");
        Path runDir = instanceDir != null ? instanceDir : gameDir;
        subs.put("game_directory", runDir.toString());
        subs.put("assets_root", gameDir.resolve("assets").toString());
        Map<String,Object> ai = Json.get(version, "assetIndex");
        // Mojang's placeholder is ${assets_index_name} (with an "s") — using the wrong
        // name expanded to "" and the game failed with "Can't open the resource index file: .json".
        String assetIndexId = Json.getStr(ai, "id") != null ? Json.getStr(ai, "id") : "legacy";
        subs.put("assets_index_name", assetIndexId);
        subs.put("asset_index_name", assetIndexId);
        subs.put("game_assets", gameDir.resolve("assets").toString());
        subs.put("library_directory", gameDir.resolve("libraries").toString());
        subs.put("natives_directory", nativesDir.toString());
        subs.put("classpath_separator", sep); subs.put("classpath", cpStr.toString());
        subs.put("launcher_name", "Clamy"); subs.put("launcher_version", "1.0.0");
        subs.put("auth_session", "clamy-offline-token");
        if (resolution != null && resolution.length == 2) { subs.put("resolution_width", "" + resolution[0]); subs.put("resolution_height", "" + resolution[1]); }

        List<String> cmd = new ArrayList<>();
        cmd.add(jc.path());
        boolean customRes = resolution != null;
        Map<String,Object> args = Json.get(version, "arguments");
        if (!args.isEmpty()) {
            for (String a : expandArgs(Json.arr(args.get("jvm")), subs, customRes)) cmd.add(a);
            if (!containsKey(cmd, "-cp") && !containsKey(cmd, "--classpath") && !containsKey(cmd, "-classpath")) {
                // jvm args from Mojang normally include -cp ${classpath}; if missing, add it ourselves below
            }
            if (cmd.stream().noneMatch(x -> x.equals("-cp") || x.equals("-classpath") || x.equals("--classpath"))) {
                // Fabric Knot needs classpath handling too — the loader profile replaces main class, classpath still needed
                cmd.add("-cp"); cmd.add(applySubs("${classpath}", subs));
            }
        } else {
            cmd.add("-Djava.library.path=" + nativesDir);
            cmd.add("-Dminecraft.launcher.brand=Clamy");
            cmd.add("-Dminecraft.launcher.version=1.0.0");
            cmd.add("-cp"); cmd.add(cpStr.toString());
        }
        // memory (unless version/custom args already set it)
        boolean hasXmx = cmd.stream().anyMatch(x -> x.startsWith("-Xmx")) || (s.jvmArgs != null && s.jvmArgs.contains("-Xmx"));
        if (!hasXmx) { cmd.add("-Xmx" + s.ramMb + "m"); cmd.add("-Xms256m"); }
        if (osKey().equals("osx") && cmd.stream().noneMatch(x -> x.equals("-XstartOnFirstThread"))) cmd.add("-XstartOnFirstThread");
        if (s.jvmArgs != null && !s.jvmArgs.isBlank()) cmd.addAll(splitArgs(s.jvmArgs));

        String mainClass = Json.getStr(version, "mainClass");
        if (mainClass == null) mainClass = "net.minecraft.client.main.Main";
        cmd.add(applySubs(mainClass, subs));

        List<String> gameArgs = new ArrayList<>();
        if (!args.isEmpty()) gameArgs.addAll(expandArgs(Json.arr(args.get("game")), subs, customRes));
        else {
            String legacy = Json.getStr(version, "minecraftArguments");
            if (legacy != null) for (String a : splitArgs(legacy)) gameArgs.add(applySubs(a, subs));
        }
        // resolution / fullscreen in plain terms the game understands
        if (s.fullscreen) { if (!gameArgs.contains("--fullscreen")) { gameArgs.add("--fullscreen"); gameArgs.add("true"); } }
        else if (resolution != null && resolution.length == 2) {
            if (!gameArgs.contains("--width")) { gameArgs.add("--width"); gameArgs.add("" + resolution[0]); gameArgs.add("--height"); gameArgs.add("" + resolution[1]); }
        }
        cmd.addAll(gameArgs);
        return cmd;
    }

    private static boolean containsKey(List<String> l, String k) { return l.contains(k); }

    private List<String> expandArgs(List<Object> arr, Map<String,String> subs, boolean customRes) {
        List<String> out = new ArrayList<>();
        for (Object o : arr) {
            if (o instanceof String st) out.add(applySubs(st, subs));
            else if (o instanceof Map) {
                Map<String,Object> m = Json.obj(o);
                if (!rulesAllow(m.get("rules"), customRes)) continue;
                for (Object v : Json.arr(m.get("value"))) out.add(applySubs(Json.str(v), subs));
            }
        }
        return out;
    }

    static String applySubs(String s, Map<String,String> subs) {
        if (s == null) return "";
        String out = s;
        for (var e : subs.entrySet()) out = out.replace("${" + e.getKey() + "}", e.getValue());
        // strip any leftover placeholders so the game never receives a literal ${...}
        return out.replaceAll("\\$\\{[^}]+}", "");
    }

    /** Split a command-line-ish string respecting simple double quotes. */
    static List<String> splitArgs(String text) {
        List<String> out = new ArrayList<>(); StringBuilder cur = new StringBuilder(); boolean q = false;
        for (char c : text.toCharArray()) {
            if (c == '"') q = !q;
            else if (Character.isWhitespace(c) && !q) { if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); } }
            else cur.append(c);
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    public static UUID offlineUuid(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }

    public Process launch(List<String> command, Path workingDir) {
        try {
            Files.createDirectories(workingDir);
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(workingDir.toFile());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            Thread t = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line; while ((line = r.readLine()) != null) { final String l = line; progress.log(l); }
                } catch (Exception ignored) { }
            }, "clamy-game-output");
            t.setDaemon(true); t.start();
            return p;
        } catch (Exception e) { throw new EngineException("Could not start the game: " + e.getMessage(), e); }
    }

    // ------------------------------------------------------------------ Fabric
    /** Latest stable Fabric loader version for a Minecraft version (Fabric meta API). */
    public String latestFabricLoader(String minecraftVersion) {
        Object parsed = Json.parse(fetchText("https://meta.fabricmc.net/v2/versions/loader/" + minecraftVersion));
        String first = null;
        for (Object o : Json.arr(parsed)) {
            Map<String,Object> entry = Json.obj(o);
            String v = Json.getStr(Json.get(entry, "loader"), "version");
            if (v == null) continue;
            if (first == null) first = v;
            if (Json.get(entry, "loader").get("stable") instanceof Boolean b && b) return v;
        }
        if (first == null) throw new EngineException("Fabric has no loader for Minecraft " + minecraftVersion + " (that version may be too new/old for Fabric).");
        return first;
    }

    public String fetchFabricProfileJson(String minecraftVersion, String loaderVersion) {
        return fetchText("https://meta.fabricmc.net/v2/versions/loader/" + minecraftVersion + "/" + loaderVersion + "/profile/json");
    }

    public FabricInstall installFabric(Path gameDir, String minecraftVersion) {
        return installFabric(gameDir, minecraftVersion, null);
    }

    public FabricInstall installFabric(Path gameDir, String minecraftVersion, String wantedLoaderVersion) {
        if (!isInstalled(gameDir, minecraftVersion)) {
            Manifest mf = fetchManifest();
            String url = mf.versions().stream().filter(v -> v.id().equals(minecraftVersion)).findFirst()
                    .map(VersionEntry::url).orElse(null);
            if (url == null) throw new EngineException("Minecraft “" + minecraftVersion + "” was not found in Mojang's list.");
            installVersion(gameDir, minecraftVersion, url);
        }
        String loaderVersion = wantedLoaderVersion;
        try { if (loaderVersion == null || loaderVersion.isBlank()) loaderVersion = latestFabricLoader(minecraftVersion); }
        catch (EngineException e) { log("Fabric version lookup failed (" + e.getMessage() + ") — trying without a pinned loader."); loaderVersion = null; }
        if (loaderVersion == null || loaderVersion.isBlank()) throw new EngineException("Could not find a Fabric loader for Minecraft " + minecraftVersion + ".");
        log("Asking Fabric for loader " + loaderVersion + " for Minecraft " + minecraftVersion + "…");
        String text = fetchFabricProfileJson(minecraftVersion, loaderVersion);
        Map<String,Object> profile = Json.obj(Json.parse(text));
        String fid = Json.getStr(profile, "id");
        if (fid == null || fid.isBlank()) throw new EngineException("Fabric did not reply as expected — try again in a moment.");
        Path dir = versionsDir(gameDir).resolve(fid);
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(fid + ".json"), text, StandardCharsets.UTF_8);
            // stub jar placeholder: the real client jar comes from the base version (inheritsFrom)
            Path jar = dir.resolve(fid + ".jar");
            if (!Files.exists(jar)) Files.copy(versionsDir(gameDir).resolve(minecraftVersion).resolve(minecraftVersion + ".jar"), jar);
        } catch (Exception e) { throw new EngineException("Could not save the Fabric version: " + e.getMessage(), e); }
        installResolved(gameDir, fid, loadResolvedVersion(gameDir, fid));
        String loader = fid;
        return new FabricInstall(fid, minecraftVersion, loader);
    }

    // ------------------------------------------------------------------ OneClient (Modrinth modpack)
    public List<String> oneClientGameVersions() {
        String text = fetchText("https://api.modrinth.com/v2/project/" + MODRINTH_PROJECT + "/version?loaders=%5B%22fabric%22%5D");
        LinkedHashSet<String> games = new LinkedHashSet<>();
        for (Object o : Json.arr(Json.parse(text))) {
            Map<String,Object> v = Json.obj(o);
            if (!"release".equals(Json.getStr(v, "version_type"))) continue;
            for (Object g : Json.arr(v.get("game_versions"))) games.add(Json.str(g));
        }
        return new ArrayList<>(games);
    }

    public ModpackInstance installOneClientModpack(Path gameDir, String wantedMinecraft) {
        log("Finding the official OneClient modpack on Modrinth…");
        String text = fetchText("https://api.modrinth.com/v2/project/" + MODRINTH_PROJECT + "/version?loaders=%5B%22fabric%22%5D");
        Map<String,Object> chosen = null;
        for (Object o : Json.arr(Json.parse(text))) {
            Map<String,Object> v = Json.obj(o);
            if (!"release".equals(Json.getStr(v, "version_type"))) continue;
            boolean has = false;
            for (Object g : Json.arr(v.get("game_versions"))) if (wantedMinecraft.equals(Json.str(g))) has = true;
            if (has) { chosen = v; break; }
        }
        if (chosen == null) throw new EngineException("No OneClient modpack build was found for Minecraft " + wantedMinecraft + ". Pick another version.");
        String fileUrl = null, fileName = "oneclient.mrpack";
        for (Object fo : Json.arr(chosen.get("files"))) {
            Map<String,Object> f = Json.obj(fo);
            if (f.get("primary") instanceof Boolean b && b) { fileUrl = Json.getStr(f, "url"); fileName = Json.getStr(f, "filename"); break; }
            if (fileUrl == null) { fileUrl = Json.getStr(f, "url"); fileName = Json.getStr(f, "filename"); }
        }
        if (fileUrl == null) throw new EngineException("The OneClient modpack file was not found on Modrinth.");
        Path instanceDir = gameDir.resolve("instances/OneClient");
        try { Files.createDirectories(instanceDir); } catch (Exception e) { throw new EngineException("Could not create the OneClient folder: " + e.getMessage(), e); }
        Path mrpack = ClamySettings.DATA_DIR.resolve("downloads/" + fileName);
        log("Downloading the OneClient modpack (" + fileName + ")…");
        download(fileUrl, mrpack, null, "modpack");
        log("Unpacking the modpack…");
        String mcVersion = null, loaderVersion = null;
        List<LibItem> mods = new ArrayList<>();
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(mrpack))) {
            // first pass: index
            byte[] indexBytes = null;
            ZipEntry e;
            List<byte[]> overrideEntries = new ArrayList<>(); List<String> overrideNames = new ArrayList<>();
            while ((e = zin.getNextEntry()) != null) {
                String n = e.getName();
                if (n.equals("modrinth.index.json")) indexBytes = zin.readAllBytes();
                else if (n.startsWith("overrides/") && !e.isDirectory()) { overrideEntries.add(zin.readAllBytes()); overrideNames.add(n.substring("overrides/".length())); }
            }
            if (indexBytes == null) throw new EngineException("That file was not a valid modpack (no modrinth.index.json).");
            Map<String,Object> index = Json.obj(Json.parse(new String(indexBytes, StandardCharsets.UTF_8)));
            Map<String,Object> deps = Json.get(index, "dependencies");
            mcVersion = Json.getStr(deps, "minecraft");
            loaderVersion = Json.getStr(deps, "fabric-loader");
            for (Object fo : Json.arr(index.get("files"))) {
                Map<String,Object> f = Json.obj(fo);
                Map<String,Object> env = Json.get(f, "env");
                String clientSide = Json.getStr(env, "client");
                if ("unsupported".equals(clientSide)) continue;
                String path = Json.getStr(f, "path");
                List<Object> dls = Json.arr(f.get("downloads"));
                if (path == null || dls.isEmpty()) continue;
                Map<String,Object> hashes = Json.get(f, "hashes");
                mods.add(new LibItem(Json.str(dls.get(0)), instanceDir.resolve(path), Json.getStr(hashes, "sha1"), false, "mods"));
            }
            // write overrides
            for (int k = 0; k < overrideEntries.size(); k++) {
                Path dest = instanceDir.resolve(overrideNames.get(k)).normalize();
                if (!dest.startsWith(instanceDir)) continue;
                Files.createDirectories(dest.getParent());
                Files.write(dest, overrideEntries.get(k));
            }
        } catch (EngineException ex) { throw ex; }
        catch (Exception ex) { throw new EngineException("Could not unpack the modpack: " + ex.getMessage(), ex); }
        if (mcVersion == null) throw new EngineException("The modpack did not say which Minecraft version it needs.");
        log("Downloading OneClient's performance & PvP mods (" + mods.size() + " files)…");
        int done = 0;
        for (LibItem m : mods) {
            checkCancel();
            if (!(Files.exists(m.dest()) && m.sha1() != null && m.sha1().equals(sha1Of(m.dest())))) download(m.url(), m.dest(), m.sha1(), "mods");
            done++; progress.task("Installing OneClient mods", done, Math.max(1, mods.size()));
        }
        log("Installing Fabric loader " + (loaderVersion != null ? loaderVersion : "") + " for Minecraft " + mcVersion + "…");
        FabricInstall fab = installFabric(gameDir, mcVersion, loaderVersion);
        // remember which fabric version this instance uses
        try {
            Files.createDirectories(instanceDir);
            Files.writeString(instanceDir.resolve("clamy-instance.json"),
                    Json.stringify(Map.of("name", "OneClient", "versionId", fab.versionId(), "minecraftVersion", mcVersion)), StandardCharsets.UTF_8);
        } catch (Exception ignored) { }
        log("OneClient is installed. Press Play to start it.");
        return new ModpackInstance("OneClient", mcVersion, fab.versionId(), instanceDir);
    }

    public ModpackInstance oneClientInstanceInfo(Path gameDir) {
        Path f = gameDir.resolve("instances/OneClient/clamy-instance.json");
        if (!Files.exists(f)) return null;
        try {
            Map<String,Object> m = Json.obj(Json.parse(Files.readString(f, StandardCharsets.UTF_8)));
            return new ModpackInstance("OneClient", Json.getStr(m, "minecraftVersion"), Json.getStr(m, "versionId"),
                    gameDir.resolve("instances/OneClient"));
        } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ official OneClient app (GitHub)
    public DownloadAsset latestOneClientAppAsset() {
        String text = fetchText("https://api.github.com/repos/Polyfrost/OneLauncher/releases/latest");
        Map<String,Object> rel = Json.obj(Json.parse(text));
        String os = osKey(), arch = archKey();
        DownloadAsset best = null; int bestScore = -1;
        for (Object ao : Json.arr(rel.get("assets"))) {
            Map<String,Object> a = Json.obj(ao);
            String name = Json.getStr(a, "name"); if (name == null) continue;
            String low = name.toLowerCase(Locale.ROOT);
            if (low.endsWith(".sig") || low.endsWith(".json")) continue;
            int score = -1;
            if (os.equals("osx")) {
                boolean arm = low.contains("aarch64") || low.contains("arm64") || low.contains("apple_silicon");
                boolean intel = low.contains("x86_64") || low.contains("x64");
                if (low.endsWith(".dmg")) score = (arch.equals("arm64") && arm) ? 100 : (arch.equals("x86_64") && intel) ? 95 : (!arm && !intel) ? 60 : 10;
                else if (low.endsWith(".tar.gz")) score = (arch.equals("arm64") && arm) ? 80 : 40;
            } else if (os.equals("windows")) {
                if (low.endsWith(".exe") && !low.contains("cli")) score = (low.contains("x86_64") || low.contains("x64")) && arch.equals("x86_64") ? 100 : 80;
            } else {
                if (low.endsWith(".appimage")) score = 100;
                else if (low.endsWith(".deb")) score = 60;
            }
            if (score > bestScore) { bestScore = score; best = new DownloadAsset(name, Json.getStr(a, "browser_download_url"), Json.getLong(a, "size", 0)); }
        }
        if (best == null) throw new EngineException("Could not find a OneClient download for this computer on GitHub.");
        return best;
    }

    public Path downloadTo(Path dest, String url) {
        log("Downloading " + dest.getFileName() + "…");
        download(url, dest, null, "download");
        return dest;
    }

    public static int[] parseResolution(String text) {
        if (text == null) return null;
        var m = Pattern.compile("(\\d+)\\s*x\\s*(\\d+)").matcher(text);
        if (!m.find()) return null;
        return new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
    }
}
