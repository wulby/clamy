import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Everything Clamy remembers between runs. Stored as plain JSON in ~/.clamy/settings.json */
public class ClamySettings {
    public static final Path DATA_DIR = Path.of(System.getProperty("user.home"), ".clamy");
    public static final Path GAME_DIR_DEFAULT = DATA_DIR.resolve("minecraft");

    // Appearance / customisation
    public String theme = "Dark";                 // Dark | Light
    public String accent = "#FF2727"; // matches clamyLogo.png             // main brand colour
    public String backgroundStyle = "Image";        // Gradient | Image | Plain (default: bundled clamyBG.png)
    public String backgroundImage = "";           // path to user wallpaper
    public double uiScale = 1.0;

    // Game / launch
    public String accountName = "Player";
    public List<String> accounts = new ArrayList<>(List.of("Player"));
    public String selectedVersion = "";
    public int ramMb = 4096;
    public String resolution = "854 x 480 (windowed)";
    public boolean fullscreen = false;
    public boolean closeOnLaunch = false;
    public String javaPath = "";                  // blank = auto
    public String jvmArgs = "";
    public String gameDir = GAME_DIR_DEFAULT.toString();

    public Path gameDir() {
        String g = gameDir == null || gameDir.isBlank() ? GAME_DIR_DEFAULT.toString() : gameDir;
        return Path.of(g);
    }

    public static ClamySettings load() {
        ClamySettings s = new ClamySettings();
        Path f = DATA_DIR.resolve("settings.json");
        try {
            if (!Files.exists(f)) return s;
            Map<String,Object> m = Json.obj(Json.parse(Files.readString(f, StandardCharsets.UTF_8)));
            s.theme = or(s.theme, Json.getStr(m, "theme"));
            s.accent = or(s.accent, Json.getStr(m, "accent"));
            s.backgroundStyle = or(s.backgroundStyle, Json.getStr(m, "backgroundStyle"));
            s.backgroundImage = or("", Json.getStr(m, "backgroundImage"));
            Object ui = m.get("uiScale"); if (ui instanceof Number n) s.uiScale = n.doubleValue();
            s.accountName = or(s.accountName, Json.getStr(m, "accountName"));
            List<Object> acc = Json.arr(m.get("accounts"));
            if (!acc.isEmpty()) { s.accounts = new ArrayList<>(); for (Object a : acc) s.accounts.add(Json.str(a)); }
            s.selectedVersion = or("", Json.getStr(m, "selectedVersion"));
            if (m.get("ramMb") instanceof Number n) s.ramMb = n.intValue();
            s.resolution = or(s.resolution, Json.getStr(m, "resolution"));
            if (m.get("fullscreen") instanceof Boolean b) s.fullscreen = b;
            if (m.get("closeOnLaunch") instanceof Boolean b) s.closeOnLaunch = b;
            s.javaPath = or("", Json.getStr(m, "javaPath"));
            s.jvmArgs = or("", Json.getStr(m, "jvmArgs"));
            s.gameDir = or(s.gameDir, Json.getStr(m, "gameDir"));
        } catch (Exception e) {
            System.err.println("Could not read settings (" + e.getMessage() + ") — using defaults.");
        }
        if (!s.accounts.contains(s.accountName)) s.accounts.add(0, s.accountName);
        return s;
    }

    public void save() {
        try {
            Files.createDirectories(DATA_DIR);
            Map<String,Object> m = new LinkedHashMap<>();
            m.put("theme", theme); m.put("accent", accent); m.put("backgroundStyle", backgroundStyle);
            m.put("backgroundImage", backgroundImage); m.put("uiScale", uiScale);
            m.put("accountName", accountName); m.put("accounts", accounts);
            m.put("selectedVersion", selectedVersion); m.put("ramMb", ramMb);
            m.put("resolution", resolution); m.put("fullscreen", fullscreen);
            m.put("closeOnLaunch", closeOnLaunch); m.put("javaPath", javaPath);
            m.put("jvmArgs", jvmArgs); m.put("gameDir", gameDir);
            Files.writeString(DATA_DIR.resolve("settings.json"), Json.stringify(m), StandardCharsets.UTF_8);
        } catch (Exception e) { System.err.println("Could not save settings: " + e.getMessage()); }
    }

    private static String or(String dflt, String v) { return v == null ? dflt : v; }

    public static int recommendedRamMb() {
        long total = Runtime.getRuntime().maxMemory() / (1024L * 1024);
        // maxMemory is heap cap, not system RAM — fall back to a safe, friendly default.
        int rec = (int) Math.min(8192, Math.max(2048, total / 2));
        return Math.round(rec / 1024f) * 1024;
    }
}
