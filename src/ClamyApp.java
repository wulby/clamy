import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.*;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * Clamy — a simple, modern Minecraft launcher (Java 27).
 * Vanilla + Fabric versions, offline accounts, and the official OneClient
 * modpack / app, all in one friendly window.
 * Drop a custom logo at  assets/logo.png  (next to Clamy.jar) to brand it.
 */
public class ClamyApp extends JFrame {
    public static final String VERSION = "1.0.0";
    static ClamySettings settings;
    static LauncherEngine engine = new LauncherEngine();

    // palette (rebuilt when theme/accent changes)
    static boolean dark;
    static Color accent, accent2, cBg, cPanel, cCard, cCard2, cText, cMuted, cLine;
    static double uiScale = 1.0;

    static void applyPalette() {
        dark = !"Light".equalsIgnoreCase(settings.theme);
        uiScale = settings.uiScale <= 0 ? 1.0 : settings.uiScale;
        try { accent = Color.decode(settings.accent); } catch (Exception e) { accent = new Color(0xFF2727); }
        accent2 = lighten(accent, 0.35f);
        if (dark) {
            cBg = new Color(0x2B060B); cPanel = new Color(0x17090D); cCard = new Color(0x1D1219);
            cCard2 = new Color(0x222838); cText = new Color(0xF2F4F8); cMuted = new Color(0x9AA3B5); cLine = new Color(0x2A3042);
        } else {
            cBg = new Color(0xF8E9E9); cPanel = new Color(0xFFFFFF); cCard = new Color(0xFFFFFF);
            cCard2 = new Color(0xE8ECF4); cText = new Color(0x171B28); cMuted = new Color(0x68738A); cLine = new Color(0xD9DEE9);
        }
    }
    static Color blend(Color a, Color b, float f) {
        return new Color((int) (a.getRed() + (b.getRed() - a.getRed()) * f),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * f),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * f));
    }
    static Color lighten(Color c, float f) {
        return new Color(Math.min(255, c.getRed() + (int) ((255 - c.getRed()) * f)),
                Math.min(255, c.getGreen() + (int) ((255 - c.getGreen()) * f)),
                Math.min(255, c.getBlue() + (int) ((255 - c.getBlue()) * f)));
    }
    static Color darken(Color c, float f) {
        return new Color((int) (c.getRed() * (1 - f)), (int) (c.getGreen() * (1 - f)), (int) (c.getBlue() * (1 - f)));
    }
    static final String UI_FONT = pickFont(new String[]{"Inter", ".AppleSystemUIFont", "SF Pro", "Segoe UI", "Helvetica Neue", "Noto Sans", "DejaVu Sans"}, Font.SANS_SERIF);
    static final String MONO_FONT = pickFont(new String[]{"SF Mono", "Menlo", "Consolas", "DejaVu Sans Mono", "Monaco"}, Font.MONOSPACED);
    static boolean fontsRegistered;
    /** Register the bundled Inter TTFs (assets/fonts next to the jar/app) so the UI uses Inter everywhere. */
    static void registerBundledFonts() {
        if (fontsRegistered) return;
        fontsRegistered = true;
        java.util.List<Path> dirs = new java.util.ArrayList<>();
        dirs.add(Path.of("assets/fonts"));
        dirs.add(ClamySettings.DATA_DIR.resolve("assets/fonts"));
        try {
            Path code = Path.of(ClamyApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(code) ? code : code.getParent();
            if (dir != null) { dirs.add(dir.resolve("assets/fonts")); dirs.add(dir.resolve("fonts")); }
        } catch (Exception ignored) { }
        dirs.add(Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/assets/fonts"));
        for (Path d : dirs) {
            try {
                if (!Files.isDirectory(d)) continue;
                try (var stream = Files.list(d)) {
                    for (Path f : stream.filter(x -> x.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ttf")).sorted().toList()) {
                        try { GraphicsEnvironment.getLocalGraphicsEnvironment().registerFont(Font.createFont(Font.TRUETYPE_FONT, f.toFile())); }
                        catch (Exception ignored) { }
                    }
                }
            } catch (Exception ignored) { }
        }
    }
    static String pickFont(String[] candidates, String fallback) {
        registerBundledFonts();
        try {
            java.util.Set<String> avail = new java.util.HashSet<>(java.util.Arrays.asList(
                    GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
            for (String c : candidates) if (avail.contains(c)) return c;
        } catch (Exception ignored) { }
        return fallback;
    }
    static Font font(float size, boolean bold) {
        return new Font(UI_FONT, bold ? Font.BOLD : Font.PLAIN, Math.max(9, (int) Math.round(size * uiScale)));
    }
    static Font fontMed(float size) {
        String fam = "Inter".equals(UI_FONT) ? "Inter Medium" : UI_FONT;
        return new Font(fam, Font.PLAIN, Math.max(9, (int) Math.round(size * uiScale)));
    }
    static Font fontSemi(float size) {
        if ("Inter".equals(UI_FONT)) return new Font("Inter SemiBold", Font.PLAIN, Math.max(9, (int) Math.round(size * uiScale)));
        return new Font(UI_FONT, Font.BOLD, Math.max(9, (int) Math.round(size * uiScale)));
    }
    static Font mono(float size) {
        return new Font(MONO_FONT, Font.PLAIN, Math.max(9, (int) Math.round(size * uiScale)));
    }

    // ---------- shared components ----------
    static class RoundedButton extends JButton {
        boolean primary, ghost, flat;
        RoundedButton(String text, boolean primary) {
            super(text); this.primary = primary;
            setFocusPainted(false); setBorderPainted(false); setContentAreaFilled(false);
            setFont(fontSemi(14)); setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setForeground(primary && !ghost ? Color.WHITE : cText);
            setBorder(new EmptyBorder(10, 18, 10, 18));
            addMouseListener(new MouseAdapter() {
                public void mouseEntered(MouseEvent e) { repaint(); }
                public void mouseExited(MouseEvent e) { repaint(); }
            });
        }
        RoundedButton(String text) { this(text, false); }
        public Dimension getPreferredSize() {
            Dimension d = super.getPreferredSize();
            return new Dimension(Math.max(d.width, 90), Math.max(d.height, 38));
        }
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            boolean hover = getModel().isRollover();
            boolean pressed = getModel().isPressed();
            if (isEnabled() && primary) {
                // soft drop shadow so the PLAY button lifts off the hero
                g2.setColor(new Color(0, 0, 0, 70));
                g2.fill(new RoundRectangle2D.Double(2, 4, w - 4, h - 3, h / 2.0, h / 2.0));
                g2.setColor(new Color(0, 0, 0, 45));
                g2.fill(new RoundRectangle2D.Double(1, 2, w - 2, h - 2, h / 2.0, h / 2.0));
                Color c1 = lighten(accent, hover ? 0.14f : 0f), c2 = accent2;
                if (pressed) { c1 = darken(c1, 0.18f); c2 = darken(c2, 0.18f); }
                g2.setPaint(new GradientPaint(0, 0, c1, w, h, c2));
                g2.fill(new RoundRectangle2D.Double(1, 1, w - 2, h - 2, h / 2.0, h / 2.0));
                g2.setColor(new Color(255, 255, 255, 70));
                g2.drawLine(12, 2, w - 12, 2);
            } else if (flat && !hover && !pressed) {
                // nav buttons sit flat on the sidebar until hovered/selected
            } else {
                g2.setPaint(!isEnabled() ? cCard2 : (pressed ? darken(cCard2, 0.12f) : (hover ? cCard2 : cCard)));
                g2.fill(new RoundRectangle2D.Double(1, 1, w - 2, h - 2, h / 2.0, h / 2.0));
                if (!flat) { g2.setColor(cLine); g2.draw(new RoundRectangle2D.Double(1, 1, w - 2, h - 2, h / 2.0, h / 2.0)); }
            }
            super.paintComponent(g2); g2.dispose();
        }
    }

    static class Card extends JPanel {
        Card() { setOpaque(false); setBorder(new EmptyBorder(16, 18, 16, 18)); }
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            // soft layered shadow, then the card face with a top highlight
            for (int s = 3; s >= 1; s--) {
                g2.setColor(new Color(0, 0, 0, dark ? 26 : 14));
                g2.fill(new RoundRectangle2D.Double(s, s + 2, getWidth() - 2 * s, getHeight() - 4 - s, 20, 20));
            }
            g2.setColor(cCard);
            g2.fill(new RoundRectangle2D.Double(1, 1, getWidth() - 3, getHeight() - 5, 20, 20));
            g2.setColor(cLine); g2.draw(new RoundRectangle2D.Double(1, 1, getWidth() - 3, getHeight() - 5, 20, 20));
            g2.setColor(new Color(255, 255, 255, dark ? 20 : 80));
            g2.drawLine(14, 3, Math.max(14, getWidth() - 14), 3);
            super.paintComponent(g2); g2.dispose();
        }
    }

    static class Pill extends JLabel {
        Color bg;
        Pill(String text, Color bg) {
            super(text); this.bg = bg; setFont(font(10.5f, true));
            setForeground(Color.WHITE); setBorder(new EmptyBorder(3, 9, 4, 9));
        }
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create(); g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(bg); g2.fill(new RoundRectangle2D.Double(0, 1, getWidth(), getHeight() - 2, getHeight(), getHeight()));
            super.paintComponent(g2); g2.dispose();
        }
    }

    /** Deterministic pixel face generated from a username — a friendly offline avatar. */
    static class PixelFace extends JComponent {
        String name; int size;
        PixelFace(String name, int size) { this.name = name == null ? "Player" : name; this.size = size; setPreferredSize(new Dimension(size, size)); setMaximumSize(new Dimension(size, size)); setMinimumSize(new Dimension(size, size)); }
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create(); g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            Random r = new Random(name.toLowerCase(Locale.ROOT).hashCode());
            Color skin = new Color(215 + r.nextInt(30), 170 + r.nextInt(30), 125 + r.nextInt(30));
            Color hair = new Color(40 + r.nextInt(120), 30 + r.nextInt(80), 20 + r.nextInt(60));
            g2.setColor(skin); g2.fillRoundRect(0, 0, w, h, w / 3, h / 3);
            g2.setColor(hair); g2.fillRoundRect(0, 0, w, h / 3, w / 3, h / 3);
            g2.setColor(new Color(25, 25, 35));
            g2.fillOval((int) (w * 0.26), (int) (h * 0.46), Math.max(2, w / 9), Math.max(2, h / 8));
            g2.fillOval((int) (w * 0.66), (int) (h * 0.46), Math.max(2, w / 9), Math.max(2, h / 8));
            g2.setColor(darken(skin, 0.35f)); g2.fillRoundRect((int) (w * 0.38), (int) (h * 0.72), (int) (w * 0.24), Math.max(2, h / 12), 4, 4);
            g2.dispose();
        }
    }

    static class Dot extends JComponent {
        Color color = new Color(0x8A93A5);
        Dot() { setPreferredSize(new Dimension(11, 11)); setMaximumSize(new Dimension(11, 11)); }
        void setColor(Color c) { color = c; repaint(); }
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 70));
            g2.fillOval(0, 0, getWidth(), getHeight());
            g2.setColor(color); g2.fillOval(2, 2, getWidth() - 4, getHeight() - 4);
            g2.dispose();
        }
    }

    static class ProgressMeter extends JComponent {
        int done, total; String phase = "";
        ProgressMeter() { setPreferredSize(new Dimension(200, 22)); }
        void set(int d, int t, String p) { done = d; total = t; phase = p == null ? "" : p; repaint(); }
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g.create(); g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g2.setColor(cCard2); g2.fill(new RoundRectangle2D.Double(0, 3, w, h - 6, h, h));
            if (total > 0) {
                int fw = Math.max(h - 6, (int) (w * Math.min(1.0, done / (double) total)));
                g2.setPaint(new GradientPaint(0, 0, accent, w, 0, accent2));
                g2.fill(new RoundRectangle2D.Double(0, 3, fw, h - 6, h, h));
            }
            g2.setColor(cText); g2.setFont(font(10.5f, true));
            String txt = total > 0 ? phase + "  " + done + " / " + total : phase;
            if (!txt.trim().isEmpty()) {
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString(txt, Math.max(8, (w - fm.stringWidth(txt)) / 2), h / 2 + fm.getAscent() / 2 - 1);
            }
            g2.dispose();
        }
    }

    static ImageIcon logoIcon(int size) {
        for (Path p : logoCandidates()) {
            try {
                if (Files.exists(p)) {
                    BufferedImage img = ImageIO.read(p.toFile());
                    if (img != null) return new ImageIcon(img.getScaledInstance(size, size, Image.SCALE_SMOOTH));
                }
            } catch (Exception ignored) { }
        }
        return null;
    }
    static List<Path> logoCandidates() {
        List<Path> out = new ArrayList<>();
        String env = System.getenv("CLAMY_LOGO"); if (env != null && !env.isBlank()) out.add(Path.of(env));
        out.add(Path.of("assets/logo.png"));
        out.add(ClamySettings.DATA_DIR.resolve("assets/logo.png"));
        try {
            Path code = Path.of(ClamyApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(code) ? code : code.getParent();
            if (dir != null) { out.add(dir.resolve("assets/logo.png")); out.add(dir.getParent() == null ? dir : dir.getParent().resolve("assets/logo.png")); }
        } catch (Exception ignored) { }
        out.add(Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/assets/logo.png"));
        out.add(Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/clamyLogo.png"));
        return out;
    }
    static List<Path> backgroundCandidates() {
        List<Path> out = new ArrayList<>();
        String env = System.getenv("CLAMY_BG"); if (env != null && !env.isBlank()) out.add(Path.of(env));
        if (settings.backgroundImage != null && !settings.backgroundImage.isBlank()) out.add(Path.of(settings.backgroundImage));
        out.add(Path.of("assets/background.png"));
        out.add(ClamySettings.DATA_DIR.resolve("assets/background.png"));
        try {
            Path code = Path.of(ClamyApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(code) ? code : code.getParent();
            if (dir != null) { out.add(dir.resolve("assets/background.png")); out.add(dir.resolve("background.png")); out.add(dir.resolve("clamyBG.png")); }
        } catch (Exception ignored) { }
        out.add(Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/clamyBG.png"));
        out.add(Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/assets/background.png"));
        return out;
    }
    static BufferedImage cachedBgImg; static String cachedBgKey;
    static BufferedImage loadHeroBackground() {
        for (Path pth : backgroundCandidates()) {
            try {
                if (!Files.exists(pth)) continue;
                String key = pth.toAbsolutePath() + "|" + Files.getLastModifiedTime(pth) + "|" + Files.size(pth);
                if (key.equals(cachedBgKey) && cachedBgImg != null) return cachedBgImg;
                BufferedImage im = ImageIO.read(pth.toFile());
                if (im != null) { cachedBgImg = im; cachedBgKey = key; return im; }
            } catch (Exception ignored) { }
        }
        return null;
    }

    static Path logoTargetDir() {
        try {
            Path code = Path.of(ClamyApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path dir = Files.isDirectory(code) ? code : code.getParent();
            if (dir != null && Files.exists(dir.resolve("assets"))) return dir.resolve("assets");
            if (dir != null && dir.getParent() != null && Files.exists(dir.getParent().resolve("assets"))) return dir.getParent().resolve("assets");
        } catch (Exception ignored) { }
        return Path.of("assets");
    }

    static class LogoView extends JComponent {
        int size;
        LogoView(int size) { this.size = size; setPreferredSize(new Dimension(size, size)); }
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create(); g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            ImageIcon ic = logoIcon(size * 2);
            if (ic != null) { g2.drawImage(ic.getImage(), 0, 0, getWidth(), getHeight(), this); g2.dispose(); return; }
            g2.setPaint(new GradientPaint(0, 0, accent, size, size, accent2));
            g2.fill(new RoundRectangle2D.Double(0, 0, size, size, size / 3.0, size / 3.0));
            g2.setColor(Color.WHITE); g2.setFont(new Font(UI_FONT, Font.BOLD, (int) (size * 0.58)));
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString("C", (size - fm.stringWidth("C")) / 2, (size + fm.getAscent() / 2 - fm.getDescent() / 2));
            g2.dispose();
        }
    }

    // ---------- app state ----------
    ClamyApp frame;
    JPanel content, pagesHost;
    Map<String,JPanel> pages = new LinkedHashMap<>();
    String currentPage = "Play";
    Map<String, RoundedButton> navButtons = new LinkedHashMap<>();
    StringBuilder logHistory = new StringBuilder();

    // Play page widgets
    JLabel playGreeting, playSub, playStatus, accountNameLabel, versionInfoLabel, oneClientStatusLabel;
    JComboBox<String> playVersionCombo;
    RoundedButton playButton, stopButton, playInstallButton;
    RoundedButton oneClientPlayButton;
    JScrollPane logPane;
    JTextArea logArea;
    ProgressMeter progressMeter;
    JLabel logPhaseLabel;

    // Versions page widgets
    JTextField versionSearch;
    JComboBox<String> versionFilter;
    JPanel versionListPanel;
    JLabel versionsStatus;
    List<LauncherEngine.VersionEntry> manifestVersions = new ArrayList<>();
    String latestRelease = "", latestSnapshot = "";

    // OneClient page widgets
    JComboBox<String> oneClientVersionCombo;
    JLabel oneClientPageStatus, officialAssetLabel;
    LauncherEngine.DownloadAsset officialAsset;
    List<String> oneClientGames = new ArrayList<>();

    // Settings / customise refreshables
    JLabel settingsRamValue;

    volatile Process gameProcess;
    volatile LauncherEngine.VersionEntry pendingInstallEntry;

    // ---------- helpers ----------
    static JLabel lbl(String t, float size, boolean bold, Color c) {
        JLabel l = new JLabel(t); l.setFont(font(size, bold)); l.setForeground(c); return l;
    }
    static JLabel lbl(String t, float size, boolean bold) { return lbl(t, size, bold, cText); }
    static JLabel muted(String t, float size) { JLabel l = new JLabel(t); l.setFont(fontMed(size)); l.setForeground(cMuted); return l; }
    static JTextArea bodyText(String text, float size) {
        int rows = Math.max(1, Math.min(4, (int) Math.ceil(text.length() / 88.0)));
        JTextArea ta = new JTextArea(text, rows, 110);
        ta.setLineWrap(true); ta.setWrapStyleWord(true);
        ta.setOpaque(false); ta.setEditable(false); ta.setFocusable(false);
        ta.setFont(font(size, false)); ta.setForeground(cMuted);
        ta.setBorder(new EmptyBorder(0, 0, 0, 0));
        return ta;
    }
    static JLabel wrapped(String t, float size, Color c, int widthPx) {
        String esc = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        JLabel l = new JLabel("<html><div style=\"width:" + widthPx + "px\">" + esc + "</div></html>");
        l.setFont(font(size, false)); l.setForeground(c); return l;
    }
    static JPanel row(Component... comps) {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4)); p.setOpaque(false);
        for (Component c : comps) p.add(c); return p;
    }
    static JPanel col(Component... comps) {
        JPanel p = new JPanel(); p.setOpaque(false); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        for (Component c : comps) { if (c instanceof JComponent jc) jc.setAlignmentX(JComponent.LEFT_ALIGNMENT); p.add(c); p.add(Box.createVerticalStrut(6)); }
        return p;
    }
    static void openBrowser(String url) {
        try { Desktop.getDesktop().browse(URI.create(url)); } catch (Exception e) { JOptionPane.showMessageDialog(null, "Could not open the browser.\n" + url); }
    }
    static void openFolder(Path p) {
        try { Files.createDirectories(p); Desktop.getDesktop().open(p.toFile()); }
        catch (Exception e) { JOptionPane.showMessageDialog(null, "Could not open:\n" + p); }
    }
    void info(String title, String msg) { JOptionPane.showMessageDialog(this, msg, title, JOptionPane.INFORMATION_MESSAGE); }
    boolean confirm(String title, String msg) {
        return JOptionPane.showConfirmDialog(this, msg, title, JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
    }
    void appendLog(String line) {
        logHistory.append(line).append("\n");
        if (logArea != null) {
            SwingUtilities.invokeLater(() -> {
                if (logArea == null) return;
                logArea.append(line + "\n");
                logArea.setCaretPosition(logArea.getDocument().getLength());
            });
        }
    }
    void setProgress(String phase, int done, int total) {
        SwingUtilities.invokeLater(() -> {
            if (progressMeter != null) progressMeter.set(done, total, phase);
            if (logPhaseLabel != null && phase != null && !phase.isBlank())
                logPhaseLabel.setText(total > 0 ? phase + " — " + done + " / " + total : phase);
        });
    }
    LauncherEngine.Progress engineProgress() {
        return new LauncherEngine.Progress() {
            public void log(String line) { appendLog(line); }
            public void task(String phase, int done, int total) { setProgress(phase, done, total); }
        };
    }
    Dot logDot;
    static boolean isMacAqua() {
        try { return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")
                && UIManager.getLookAndFeel().getClass().getName().toLowerCase(Locale.ROOT).contains("aqua"); }
        catch (Exception e) { return false; }
    }
    static void styleDarkCombo(JComboBox<String> c) {
        c.setFont(font(14, false));
        if (isMacAqua()) { c.setForeground(new Color(0x171B28)); } // Aqua paints a light face — keep text dark there
        else { c.setBackground(cCard2); c.setForeground(cText); }
    }
    static void styleDarkField(JTextField f) {
        f.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(cLine), new EmptyBorder(6, 9, 6, 9)));
        if (!isMacAqua()) { f.setBackground(cCard); f.setForeground(cText); f.setCaretColor(cText); }
    }
    JLabel sectionTitle(String t) { JLabel l = lbl(t, 20, true); return l; }
    /** Wrap long page bodies so nothing is ever clipped — every page scrolls. */
    JScrollPane scrollable(JComponent content) {
        JScrollPane sp = new JScrollPane(content);
        sp.setBorder(null); sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.getVerticalScrollBar().setUnitIncrement(24);
        sp.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        // Keep the content exactly as wide as the viewport (two-pass: width first, then
        // re-measure height) so wrapping text re-wraps instead of clipping on the right.
        // JViewport sizes its view from the preferred size, so track the viewport width there.
        sp.getViewport().addComponentListener(new java.awt.event.ComponentAdapter() {
            public void componentResized(java.awt.event.ComponentEvent e) {
                int w = sp.getViewport().getWidth();
                if (w <= 0) return;
                content.setPreferredSize(new Dimension(w, content.getPreferredSize().height));
                content.doLayout();
                content.setPreferredSize(new Dimension(w, content.getPreferredSize().height));
                sp.getViewport().revalidate();
            }
        });
        return sp;
    }
    JPanel pageShell(String title, String subtitle) {
        JPanel p = new JPanel(new BorderLayout(0, 14)); p.setOpaque(false);
        p.setBorder(new EmptyBorder(20, 22, 16, 22));
        JComponent bar = new JComponent() {
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setPaint(new GradientPaint(0, 0, accent, 0, getHeight(), accent2));
                g2.fill(new RoundRectangle2D.Double(0, 0, getWidth(), getHeight(), 4, 4));
                g2.dispose();
            }
        };
        bar.setPreferredSize(new Dimension(6, 40)); bar.setMaximumSize(new Dimension(6, 40));
        JPanel headRow = new JPanel(new BorderLayout(12, 0)); headRow.setOpaque(false);
        headRow.add(bar, BorderLayout.WEST);
        headRow.add(col(lbl(title, 27, true), subtitle.length() > 110 ? bodyText(subtitle, 13) : muted(subtitle, 13)), BorderLayout.CENTER);
        p.add(headRow, BorderLayout.NORTH);
        return p;
    }

    // ---------- shell ----------
    void buildShell() {
        applyPalette();
        getContentPane().removeAll();
        setLayout(new BorderLayout());
        getContentPane().setBackground(cBg);

        // Sidebar
        JPanel side = new JPanel() {
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D g2 = (Graphics2D) g.create();
                GradientPaint gp = new GradientPaint(0, 0, cPanel, 0, getHeight(),
                        dark ? blend(darken(cPanel, 0.15f), darken(accent, 0.45f), 0.5f) : darken(cPanel, 0.08f));
                g2.setPaint(gp); g2.fillRect(0, 0, getWidth(), getHeight());
                // warm accent glow behind the logo area
                java.awt.RadialGradientPaint glow = new java.awt.RadialGradientPaint(52, 52, 150,
                        new float[]{0f, 1f}, new Color[]{new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), dark ? 85 : 45),
                                                         new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 0)});
                g2.setPaint(glow); g2.fillRect(0, 0, getWidth(), 230);
                // faint clam-shell arcs low in the sidebar
                g2.setColor(new Color(255, 255, 255, dark ? 13 : 40));
                int cx = getWidth() / 2, cy = getHeight() - 30;
                for (int r = 40; r <= 190; r += 34) g2.drawArc(cx - r, cy - r, r * 2, r * 2, 0, 180);
                g2.setColor(cLine); g2.fillRect(getWidth() - 1, 0, 1, getHeight());
                g2.dispose();
            }
        };
        side.setOpaque(false); side.setPreferredSize(new Dimension(232, 0));
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBorder(new EmptyBorder(20, 18, 18, 18));

        JPanel brand = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 0)); brand.setOpaque(false);
        brand.add(new LogoView(46));
        brand.add(col(lbl("Clamy", 26, true), muted("Minecraft launcher", 12)));
        side.add(brand); side.add(Box.createVerticalStrut(20));
        JLabel menuLbl = lbl("MENU", 10.5f, true, cMuted); menuLbl.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        side.add(menuLbl); side.add(Box.createVerticalStrut(8));

        pages = new LinkedHashMap<>(); navButtons = new LinkedHashMap<>();
        for (String[] n : new String[][]{
                {"Play", "\u25B6  Play"}, {"Versions", "\u2630  Versions"}, {"OneClient", "\u2726  OneClient"},
                {"Customise", "\u25CE  Customise"}, {"Settings", "\u2699  Settings"}, {"About", "\u24D8  About"}}) {
            RoundedButton b = new RoundedButton(n[1]); b.flat = true;
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            b.setPreferredSize(new Dimension(196, 44));
            b.setMaximumSize(new Dimension(196, 44));
            b.setMinimumSize(new Dimension(196, 44));
            b.addActionListener(e -> showPage(n[0]));
            navButtons.put(n[0], b);
            side.add(b); side.add(Box.createVerticalStrut(6));
        }
        side.add(Box.createVerticalGlue());

        // user chip
        Card chip = new Card();
        chip.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        chip.setPreferredSize(new Dimension(196, 80));
        chip.setMaximumSize(new Dimension(196, 80));
        chip.setMinimumSize(new Dimension(196, 80));
        chip.setLayout(new BorderLayout(10, 0));
        chip.add(new PixelFace(settings.accountName, 42), BorderLayout.WEST);
        chip.add(col(lbl(settings.accountName, 15, true), muted("Offline", 11)), BorderLayout.CENTER);
        chip.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        chip.setToolTipText("Click to switch or add an offline account");
        chip.addMouseListener(new MouseAdapter() {
            public void mouseClicked(MouseEvent e) { showAccountsDialog(); }
        });
        side.add(chip); side.add(Box.createVerticalStrut(10));
        JLabel foot = muted("Clamy 1.0  •  Java 27", 11); foot.setAlignmentX(JComponent.LEFT_ALIGNMENT); side.add(foot);
        add(side, BorderLayout.WEST);

        pagesHost = new JPanel(new BorderLayout()) {
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                BufferedImage bg = "Image".equals(settings.backgroundStyle) ? loadHeroBackground() : null;
                if (bg != null) {
                    double scale = Math.max(w / (double) bg.getWidth(), h / (double) bg.getHeight());
                    int iw = (int) Math.ceil(bg.getWidth() * scale), ih = (int) Math.ceil(bg.getHeight() * scale);
                    g2.drawImage(bg, (w - iw) / 2, (h - ih) / 2, iw, ih, this);
                    // deep-red scrim so cards/text stay readable over the artwork
                    if (dark) g2.setPaint(new GradientPaint(0, 0, new Color(16, 3, 6, 208), 0, h, new Color(28, 4, 9, 192)));
                    else g2.setPaint(new GradientPaint(0, 0, new Color(255, 238, 238, 218), 0, h, new Color(255, 244, 244, 202)));
                    g2.fillRect(0, 0, w, h);
                } else if ("Gradient".equals(settings.backgroundStyle)) {
                    g2.setPaint(new GradientPaint(0, 0, dark ? blend(cBg, accent, 0.28f) : blend(cBg, accent, 0.16f), 0, h, cBg));
                    g2.fillRect(0, 0, w, h);
                } else {
                    g2.setColor(cBg); g2.fillRect(0, 0, w, h);
                }
                g2.dispose();
                super.paintComponent(g);
            }
        };
        pagesHost.setOpaque(false);
        add(pagesHost, BorderLayout.CENTER);

        buildPlayPage(); buildVersionsPage(); buildOneClientPage(); buildCustomisePage(); buildSettingsPage(); buildAboutPage();
        showPage(currentPage);
        refreshAll();
        revalidate(); repaint();
    }

    void showPage(String name) {
        currentPage = name;
        for (var e : navButtons.entrySet()) {
            boolean sel = e.getKey().equals(name);
            e.getValue().primary = sel;
            e.getValue().setForeground(sel ? Color.WHITE : cText);
            e.getValue().repaint();
        }
        pagesHost.removeAll();
        JPanel p = pages.get(name);
        if (p != null) pagesHost.add(p, BorderLayout.CENTER);
        pagesHost.revalidate(); pagesHost.repaint();
        if ("Versions".equals(name) && manifestVersions.isEmpty()) fetchManifestAsync(false);
        if ("OneClient".equals(name)) { refreshOneClientStatus(); if (oneClientGames.isEmpty()) fetchOneClientVersionsAsync(); if (officialAsset == null) fetchOfficialAssetAsync(); }
        if ("Play".equals(name)) refreshPlay();
    }

    void refreshAll() { refreshPlay(); refreshVersionsList(); refreshOneClientStatus(); }

    // ---------- PLAY ----------
    void buildPlayPage() {
        JPanel page = pageShell("Play", "Choose your name and version, then press Play. That is all there is to it.");
        JPanel body = new JPanel(new BorderLayout(14, 14)); body.setOpaque(false);

        // Hero
        JPanel hero = new JPanel(new BorderLayout(16, 0)) {
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int w = getWidth(), h = getHeight();
                g2.setClip(new RoundRectangle2D.Double(0, 0, w, h, 22, 22));
                Image bgImg = null;
                if ("Image".equals(settings.backgroundStyle)) bgImg = loadHeroBackground();
                if (bgImg != null) {
                    // cover-fit
                    double scale = Math.max(w / (double) bgImg.getWidth(null), h / (double) bgImg.getHeight(null));
                    int iw = (int) (bgImg.getWidth(null) * scale), ih = (int) (bgImg.getHeight(null) * scale);
                    g2.drawImage(bgImg, (w - iw) / 2, (int) ((h - ih) * 0.03), iw, ih, this);
                    // scrim: darkest behind the greeting (left), clearer over the artwork (right)
                    g2.setPaint(new GradientPaint(0, 0, new Color(6, 6, 12, 195), w * 0.52f, 0, new Color(6, 6, 12, 45)));
                    g2.fillRect(0, 0, w, h);
                } else if ("Plain".equals(settings.backgroundStyle)) {
                    g2.setPaint(new GradientPaint(0, 0, darken(accent, 0.45f), w, h, darken(accent2, 0.55f)));
                    g2.fill(new RoundRectangle2D.Double(0, 0, w, h, 22, 22));
                } else {
                    g2.setPaint(new GradientPaint(0, 0, accent, w * 0.55f, 0, accent2));
                    g2.fill(new RoundRectangle2D.Double(0, 0, w, h, 22, 22));
                    g2.setColor(new Color(255, 255, 255, 14));
                    for (int k = 0; k < 5; k++) g2.fillOval(w - 260 + k * 48, -60 + k * 22, 190, 190);
                }
                g2.dispose();
            }
        };
        hero.setOpaque(false);
        hero.setBorder(new EmptyBorder(22, 26, 22, 26));
        hero.setPreferredSize(new Dimension(0, 196));
        playGreeting = lbl("Ready to play?", 33, true, Color.WHITE);
        playSub = lbl("", 13.5f, false, new Color(255, 255, 255, 225));
        playStatus = lbl("", 12.5f, true, Color.WHITE);
        JPanel heroText = col(playGreeting, playSub, playStatus);
        hero.add(heroText, BorderLayout.CENTER);
        JPanel heroRight = new JPanel(); heroRight.setOpaque(false); heroRight.setLayout(new BoxLayout(heroRight, BoxLayout.Y_AXIS));
        playButton = new RoundedButton("\u25B6   PLAY", true);
        playButton.setFont(font(20, true));
        playButton.setPreferredSize(new Dimension(230, 64));
        playButton.setMaximumSize(new Dimension(230, 64));
        playButton.setMinimumSize(new Dimension(230, 64));
        playButton.addActionListener(e -> onPlayPressed());
        playInstallButton = new RoundedButton("Download missing files");
        playInstallButton.setPreferredSize(new Dimension(230, 40));
        playInstallButton.setMaximumSize(new Dimension(230, 40));
        playInstallButton.setMinimumSize(new Dimension(230, 40));
        playInstallButton.addActionListener(e -> installSelectedFromPlay());
        playInstallButton.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        heroRight.setPreferredSize(new Dimension(230, 118));
        heroRight.add(playButton); heroRight.add(Box.createVerticalStrut(8)); heroRight.add(playInstallButton);
        heroRight.setAlignmentX(Component.RIGHT_ALIGNMENT);
        hero.add(heroRight, BorderLayout.EAST);
        body.add(hero, BorderLayout.NORTH);

        // Middle cards
        JPanel mid = new JPanel(new GridLayout(1, 3, 14, 0)); mid.setOpaque(false);

        Card accCard = new Card(); accCard.setLayout(new BorderLayout(10, 8));
        JPanel accTop = row(new PixelFace(settings.accountName, 46), col(lbl("YOUR ACCOUNT", 11.5f, true, cMuted), lbl(settings.accountName, 17, true)));
        accCard.add(accTop, BorderLayout.NORTH);
        accCard.add(wrapped("Your name in single-player and offline-mode servers.", 12, cMuted, 205), BorderLayout.CENTER);
        JPanel accBtns = row();
        RoundedButton addAcc = new RoundedButton("Add name"); addAcc.addActionListener(e -> addAccountDialog());
        RoundedButton swAcc = new RoundedButton("Switch"); swAcc.addActionListener(e -> showAccountsDialog());
        accBtns.add(addAcc); accBtns.add(swAcc);
        accCard.add(accBtns, BorderLayout.SOUTH);
        // keep label refs (rebuilt per theme, fine)
        mid.add(accCard);

        Card verCard = new Card(); verCard.setLayout(new BorderLayout(0, 8));
        verCard.add(col(lbl("MINECRAFT VERSION", 11.5f, true, cMuted), lbl("Choose your version", 17, true)), BorderLayout.NORTH);
        playVersionCombo = new JComboBox<>();
        styleDarkCombo(playVersionCombo);
        playVersionCombo.setRenderer(new DefaultListCellRenderer() {
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean sel, boolean focus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, sel, focus);
                String id = value == null ? "" : value.toString();
                if ("oneclient".equals(id)) {
                    var ocInfo = engine.oneClientInstanceInfo(settings.gameDir());
                    l.setText(ocInfo != null ? "OneClient — Minecraft " + ocInfo.minecraftVersion() + " (installed)" : "OneClient");
                } else {
                    l.setText(id + (engine.isInstalled(settings.gameDir(), id) ? "" : "  (not downloaded yet)"));
                }
                return l;
            }
        });
        playVersionCombo.setFont(font(14, false));
        playVersionCombo.addActionListener(e -> {
            String sel = (String) playVersionCombo.getSelectedItem();
            if (sel != null) { settings.selectedVersion = sel; settings.save(); refreshPlayLabelsOnly(); }
        });
        verCard.add(playVersionCombo, BorderLayout.CENTER);
        versionInfoLabel = muted("", 12);
        JPanel verBtns = row();
        RoundedButton browseV = new RoundedButton("Browse all versions…"); browseV.addActionListener(e -> showPage("Versions"));
        verBtns.add(browseV); verBtns.add(versionInfoLabel);
        verCard.add(verBtns, BorderLayout.SOUTH);
        mid.add(verCard);

        Card ocCard = new Card(); ocCard.setLayout(new BorderLayout(0, 8));
        ocCard.add(col(lbl("ONECLIENT", 11.5f, true, cMuted), lbl("FPS mods, built in", 17, true)), BorderLayout.NORTH);
        oneClientStatusLabel = wrapped("OneClient runs inside Clamy as the official Modrinth modpack, or as Polyfrost's own app.", 12, cMuted, 205);
        ocCard.add(oneClientStatusLabel, BorderLayout.CENTER);
        JPanel ocBtns = row();
        RoundedButton ocGo = new RoundedButton("Get OneClient");
        oneClientPlayButton = ocGo;
        ocGo.addActionListener(e -> {
            var ocInfo = engine.oneClientInstanceInfo(settings.gameDir());
            if (ocInfo != null) {
                settings.selectedVersion = "oneclient"; settings.save(); refreshPlay();
                launchSelected(ocInfo.fabricVersionId(), ocInfo.gameDir());
            } else showPage("OneClient");
        });
        ocBtns.add(ocGo);
        ocCard.add(ocBtns, BorderLayout.SOUTH);
        mid.add(ocCard);
        body.add(mid, BorderLayout.CENTER);

        // Console
        Card consoleCard = new Card(); consoleCard.setLayout(new BorderLayout(10, 8));
        progressMeter = new ProgressMeter();
        logDot = new Dot();
        logPhaseLabel = lbl("Activity", 14, true);
        stopButton = new RoundedButton("Stop game");
        stopButton.setEnabled(false);
        stopButton.addActionListener(e -> stopGame());
        RoundedButton openFolderBtn = new RoundedButton("Open game folder");
        openFolderBtn.addActionListener(e -> openFolder(settings.gameDir()));
        JPanel consoleHead = new JPanel(new BorderLayout(10, 0)); consoleHead.setOpaque(false);
        JCheckBox detailsCb = new JCheckBox("Show details");
        detailsCb.setForeground(cText); detailsCb.setOpaque(false); detailsCb.setFont(font(12.5f, false));
        detailsCb.addActionListener(e -> { if (logPane != null) { logPane.setVisible(detailsCb.isSelected()); consoleCard.revalidate(); consoleCard.repaint(); } });
        JPanel logTitle = row(logDot, logPhaseLabel, detailsCb); consoleHead.add(logTitle, BorderLayout.WEST);
        JPanel ch = row(progressMeter, stopButton, openFolderBtn);
        consoleHead.add(ch, BorderLayout.EAST);
        consoleCard.add(consoleHead, BorderLayout.NORTH);
        logArea = new JTextArea();
        logArea.setFont(mono(11.5f)); logArea.setEditable(false);
        logArea.setBackground(new Color(0x10131C));
        logArea.setForeground(new Color(0xD7DEEA));
        logArea.setBorder(new EmptyBorder(10, 12, 10, 12));
        logArea.setText(logHistory.toString());
        JScrollPane sp = new JScrollPane(logArea);
        logPane = sp; sp.setVisible(false);
        sp.setBorder(BorderFactory.createLineBorder(cLine));
        sp.setPreferredSize(new Dimension(0, 150));
        consoleCard.add(sp, BorderLayout.CENTER);
        body.add(consoleCard, BorderLayout.SOUTH);

        page.add(scrollable(body), BorderLayout.CENTER);
        pages.put("Play", page);
    }

    void refreshPlay() {
        // rebuild combo choices
        if (playVersionCombo == null) return;
        Object cur = playVersionCombo.getSelectedItem();
        playVersionCombo.removeAllItems();
        var oc = engine.oneClientInstanceInfo(settings.gameDir());
        if (oc != null) playVersionCombo.addItem("oneclient");
        Set<String> have = new HashSet<>();
        for (String id : engine.listInstalledIds(settings.gameDir())) { playVersionCombo.addItem(id); have.add(id); }
        if (latestRelease != null && !latestRelease.isBlank() && !have.contains(latestRelease)) playVersionCombo.addItem(latestRelease);
        if (settings.selectedVersion != null && !settings.selectedVersion.isBlank()) playVersionCombo.setSelectedItem(settings.selectedVersion);
        else if (cur != null) playVersionCombo.setSelectedItem(cur);
        if (playVersionCombo.getSelectedItem() == null && playVersionCombo.getItemCount() > 0) playVersionCombo.setSelectedIndex(0);
        refreshPlayLabelsOnly();
    }
    void refreshPlayLabelsOnly() {
        if (playGreeting == null) return;
        String name = settings.accountName == null || settings.accountName.isBlank() ? "Player" : settings.accountName;
        playGreeting.setText("Ready to play, " + name + "?");
        String sel = settings.selectedVersion;
        boolean isOc = "oneclient".equals(sel);
        var oc = engine.oneClientInstanceInfo(settings.gameDir());
        if (isOc && oc != null) {
            if (playButton != null) playButton.setText("▶  PLAY ONECLIENT");
            playSub.setText("OneClient  •  Minecraft " + oc.minecraftVersion() + "  •  Fabric inside Clamy");
            playStatus.setText("<html><font color='#7CFFB2'>●</font>&nbsp; Installed — press PLAY</html>");
            if (versionInfoLabel != null) versionInfoLabel.setText("OneClient (Modrinth modpack)");
        } else if (sel != null && !sel.isBlank()) {
            boolean inst = engine.isInstalled(settings.gameDir(), sel);
            playSub.setText("Minecraft " + sel + (sel.toLowerCase(Locale.ROOT).contains("fabric") ? "  •  with Fabric loader" : ""));
            if (playButton != null) playButton.setText(inst ? "▶  PLAY" : "↓  DOWNLOAD & PLAY");
            playStatus.setText(inst ? "<html><font color='#7CFFB2'>●</font>&nbsp; Installed — ready to play</html>"
                                   : "<html><font color='#FFC24D'>●</font>&nbsp; Not downloaded yet — PLAY downloads it first, then starts the game</html>");
            if (versionInfoLabel != null) versionInfoLabel.setText(inst ? "Installed" : "Needs installing");
        } else {
            playSub.setText("No version selected yet");
            if (playButton != null) playButton.setText("Choose a version");
            playStatus.setText("<html><font color='#FFC24D'>●</font>&nbsp; Open Versions and pick one — PLAY does the rest</html>");
            if (versionInfoLabel != null) versionInfoLabel.setText("None selected");
        }
        if (oneClientPlayButton != null) oneClientPlayButton.setText(oc != null ? "Play OneClient" : "Get OneClient");
        if (oc != null && oneClientStatusLabel != null) oneClientStatusLabel.setText("Installed inside Clamy: Minecraft " + oc.minecraftVersion() + " + Fabric. Or pick it in the version box above.");
    }

    String selectedPlayVersion() {
        Object o = playVersionCombo == null ? null : playVersionCombo.getSelectedItem();
        return o == null ? settings.selectedVersion : o.toString();
    }

    void installSelectedFromPlay() {
        String sel = selectedPlayVersion();
        if (sel == null || sel.isBlank()) { showPage("Versions"); return; }
        if ("oneclient".equals(sel)) { showPage("OneClient"); return; }
        // fabric ids need their base too — engine handles inheritsFrom by fetching manifest
        installVersionAsync(sel, null, () -> refreshAll());
    }

    void onPlayPressed() {
        String sel = selectedPlayVersion();
        if (sel == null || sel.isBlank() || sel.equals("oneclient") && engine.oneClientInstanceInfo(settings.gameDir()) == null) {
            info("Pick a version first", "Choose a Minecraft version (or install OneClient), then press Play.");
            showPage(engine.oneClientInstanceInfo(settings.gameDir()) != null && "oneclient".equals(sel) ? "OneClient" : "Versions");
            return;
        }
        boolean isOc = "oneclient".equals(sel);
        var oc = engine.oneClientInstanceInfo(settings.gameDir());
        String versionId = isOc ? oc.fabricVersionId() : sel;
        Path instanceDir = isOc ? oc.gameDir() : null;
        if (!isOc && !engine.isInstalled(settings.gameDir(), sel)) {
            installVersionAsync(sel, null, () -> launchSelected(versionId, instanceDir));
            return;
        }
        launchSelected(versionId, instanceDir);
    }

    void launchSelected(String versionId, Path instanceDir) {
        appendLog("— Launching Minecraft " + versionId + " as " + settings.accountName + " —");
        setBusy(true);
        LauncherEngine eng = new LauncherEngine();
        eng.setProgress(engineProgress());
        new SwingWorker<List<String>, String>() {
            protected List<String> doInBackground() {
                try {
                    eng.cancelled.set(false);
                    int[] res = settings.fullscreen ? null : LauncherEngine.parseResolution(settings.resolution);
                    // windowed presets other than tiny default pass through; "854 x 480" stays game default
                    if (res != null && res[0] == 854 && res[1] == 480) res = null;
                    return eng.buildCommand(settings, settings.gameDir(), instanceDir, versionId, res);
                } catch (Exception e) { publish("ERROR: " + e.getMessage()); throw e; }
            }
            protected void process(List<String> chunks) { for (String c : chunks) appendLog(c); }
            protected void done() {
                try {
                    List<String> cmd = get();
                    appendLog("Starting game… (Java " + settings.ramMb / 1024 + " GB RAM allocated)");
                    gameProcess = eng.launch(cmd, instanceDir != null ? instanceDir : settings.gameDir());
                    if (logDot != null) logDot.setColor(new Color(0x2FD67B));
                    stopButton.setEnabled(true);
                    playButton.setEnabled(false);
                    if (settings.closeOnLaunch) { appendLog("Clamy will close itself — the game keeps running. Reopen Clamy any time."); setVisible(false); }
                    new Thread(() -> {
                        try { int code = gameProcess.waitFor(); publish2("Game closed (exit code " + code + "). Thanks for playing!"); }
                        catch (Exception ignored) { }
                        SwingUtilities.invokeLater(() -> { setBusy(false); if (stopButton != null) stopButton.setEnabled(false); if (playButton != null) playButton.setEnabled(true); gameProcess = null; if (logDot != null) logDot.setColor(new Color(0x8A93A5)); });
                    }).start();
                } catch (Exception e) {
                    setBusy(false);
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    appendLog("Could not launch: " + cause.getMessage());
                    JOptionPane.showMessageDialog(ClamyApp.this, "Clamy couldn't start the game.\n\n" + cause.getMessage() + "\n\nTip: check the log below, try a different version, or pick a Java version in Settings.", "Launch problem", JOptionPane.ERROR_MESSAGE);
                }
            }
            void publish2(String s) { SwingUtilities.invokeLater(() -> appendLog(s)); }
        }.execute();
    }
    void stopGame() {
        if (gameProcess != null && gameProcess.isAlive()) {
            appendLog("Stopping the game…");
            if (logDot != null) logDot.setColor(new Color(0xFFC24D));
            gameProcess.destroy();
            new Thread(() -> {
                try { Thread.sleep(2500); if (gameProcess != null && gameProcess.isAlive()) gameProcess.destroyForcibly(); } catch (Exception ignored) { }
            }).start();
        }
    }
    void setBusy(boolean b) {
        if (playButton != null) playButton.setEnabled(!b);
        if (playInstallButton != null) playInstallButton.setEnabled(!b);
    }

    // ---------- VERSIONS ----------
    void buildVersionsPage() {
        JPanel page = pageShell("Versions", "Every Minecraft release and snapshot, straight from Mojang. Install once — play offline any time after.");
        JPanel body = new JPanel(new BorderLayout(0, 12)); body.setOpaque(false);

        Card top = new Card(); top.setLayout(new BorderLayout(12, 6));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4)); controls.setOpaque(false);
        versionSearch = new JTextField(22); versionSearch.setFont(font(14, false));
        versionSearch.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) { refreshVersionsList(); }
            public void removeUpdate(javax.swing.event.DocumentEvent e) { refreshVersionsList(); }
            public void changedUpdate(javax.swing.event.DocumentEvent e) { refreshVersionsList(); }
        });
        versionFilter = new JComboBox<>(new String[]{"All versions", "Releases only", "Snapshots only", "Old alpha / beta", "Installed only"});
        styleDarkCombo(versionFilter); styleDarkField(versionSearch);
        versionFilter.addActionListener(e -> refreshVersionsList());
        RoundedButton refresh = new RoundedButton("Refresh list");
        refresh.addActionListener(e -> fetchManifestAsync(true));
        controls.add(lbl("Search", 13, true)); controls.add(versionSearch); controls.add(versionFilter); controls.add(refresh);
        top.add(controls, BorderLayout.NORTH);

        JPanel fabricRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4)); fabricRow.setOpaque(false);
        fabricRow.add(muted("Want mods? Add the Fabric loader to an installed version:", 12.5f));
        RoundedButton fabricBtn = new RoundedButton("Add Fabric to selected version");
        fabricBtn.addActionListener(e -> {
            String sel = settings.selectedVersion;
            if (sel == null || sel.isBlank() || sel.equals("oneclient")) { info("Pick a version", "First select a normal Minecraft version on the Play page or below, then add Fabric to it."); return; }
            installFabricAsync(sel);
        });
        fabricRow.add(fabricBtn);
        JLabel latestLbl = lbl("", 12.5f, true);
        fabricRow.add(latestLbl);
        top.add(fabricRow, BorderLayout.CENTER);
        // stash label via client property trick: refresh fills it
        top.putClientProperty("latestLbl", latestLbl);
        body.add(top, BorderLayout.NORTH);

        versionListPanel = new JPanel(); versionListPanel.setOpaque(false);
        versionListPanel.setLayout(new BoxLayout(versionListPanel, BoxLayout.Y_AXIS));
        JScrollPane sp = new JScrollPane(versionListPanel);
        sp.setBorder(null); sp.getViewport().setOpaque(false); sp.setOpaque(false);
        sp.getVerticalScrollBar().setUnitIncrement(16);
        body.add(sp, BorderLayout.CENTER);

        versionsStatus = muted("Loading Mojang's version list…", 12.5f);
        body.add(versionsStatus, BorderLayout.SOUTH);
        page.add(body, BorderLayout.CENTER);
        pages.put("Versions", page);
    }

    void fetchManifestAsync(boolean announce) {
        if (versionsStatus != null) versionsStatus.setText("Asking Mojang for the version list…");
        LauncherEngine eng = new LauncherEngine();
        new SwingWorker<LauncherEngine.Manifest, String>() {
            protected LauncherEngine.Manifest doInBackground() { return eng.fetchManifest(); }
            protected void done() {
                try {
                    var mf = get();
                    manifestVersions = mf.versions(); latestRelease = mf.latestRelease(); latestSnapshot = mf.latestSnapshot();
                    if (announce) appendLog("Version list refreshed. Latest release: " + latestRelease + " • Latest snapshot: " + latestSnapshot);
                    refreshVersionsList();
                    // fill latest label if page built
                    Component c = pages.get("Versions");
                    if (c instanceof JPanel jp) {
                        // find via traversal: status text is enough
                    }
                    if (versionsStatus != null) versionsStatus.setText("Latest release: " + latestRelease + "   •   Latest snapshot: " + latestSnapshot + "   •   Click Install on any row.");
                    if ((settings.selectedVersion == null || settings.selectedVersion.isBlank()) && !latestRelease.isEmpty()) {
                        settings.selectedVersion = latestRelease; settings.save();
                    }
                    refreshPlay();
                } catch (Exception e) {
                    if (versionsStatus != null) versionsStatus.setText("Couldn't load the list (you may be offline). Installed versions below still work.");
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    appendLog("Could not fetch versions: " + cause.getMessage());
                    refreshVersionsList();
                }
            }
        }.execute();
    }

    void refreshVersionsList() {
        if (versionListPanel == null) return;
        SwingUtilities.invokeLater(() -> {
            versionListPanel.removeAll();
            String q = versionSearch != null ? versionSearch.getText().trim().toLowerCase(Locale.ROOT) : "";
            String filter = versionFilter != null ? String.valueOf(versionFilter.getSelectedItem()) : "All versions";
            int shown = 0;
            // installed-but-not-in-manifest (Fabric ids)
            Set<String> seen = new HashSet<>();
            for (String id : engine.listInstalledIds(settings.gameDir())) {
                seen.add(id);
                if (filter.equals("Installed only") || q.isEmpty() || id.toLowerCase(Locale.ROOT).contains(q)) {
                    if (!q.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(q)) continue;
                    versionListPanel.add(versionRow(new LauncherEngine.VersionEntry(id, id.toLowerCase(Locale.ROOT).contains("fabric") ? "fabric" : "installed", null, "")));
                    shown++;
                }
            }
            for (var ve : manifestVersions) {
                if (seen.contains(ve.id())) continue;
                if (!q.isEmpty() && !ve.id().toLowerCase(Locale.ROOT).contains(q)) continue;
                boolean rel = "release".equals(ve.type()), snap = "snapshot".equals(ve.type());
                if (filter.equals("Releases only") && !rel) continue;
                if (filter.equals("Snapshots only") && !snap) continue;
                if (filter.equals("Old alpha / beta") && (rel || snap)) continue;
                if (filter.equals("Installed only")) continue;
                if (q.isEmpty() && shown > 140) break;
                versionListPanel.add(versionRow(ve)); shown++;
            }
            if (shown == 0) versionListPanel.add(row(muted("Nothing matches. Try a different search — for example “1.21”.", 13)));
            if (q.isEmpty() && shown >= 140) versionListPanel.add(row(muted("Showing the 140 newest. Search to find older versions.", 12)));
            versionListPanel.add(Box.createVerticalGlue());
            versionListPanel.revalidate(); versionListPanel.repaint();
        });
    }

    JPanel versionRow(LauncherEngine.VersionEntry ve) {
        boolean installed = engine.isInstalled(settings.gameDir(), ve.id());
        boolean selected = ve.id().equals(settings.selectedVersion);
        Card card = new Card(); card.setLayout(new BorderLayout(12, 0));
        card.setMaximumSize(new Dimension(Short.MAX_VALUE, 62));
        Color badge = switch (ve.type() == null ? "" : ve.type()) {
            case "release" -> new Color(0x2FA84F); case "snapshot" -> new Color(0xE08A00);
            case "fabric" -> accent; case "installed" -> new Color(0x3FA9F5); default -> new Color(0x7A8499);
        };
        JPanel left = row(lbl(ve.id(), 15, true), new Pill(ve.type() == null ? "" : ve.type(), badge));
        if (selected) left.add(new Pill("selected", accent2));
        left.add(muted(ve.releaseTime() != null && ve.releaseTime().length() >= 10 ? ve.releaseTime().substring(0, 10) : "", 11.5f));
        card.add(left, BorderLayout.WEST);
        card.add(muted(installed ? "Installed" : "Not installed", 12.5f), BorderLayout.CENTER);
        JPanel btns = row();
        if (installed) {
            RoundedButton play = new RoundedButton("Play", true);
            play.addActionListener(e -> { settings.selectedVersion = ve.id(); settings.save(); refreshPlay(); showPage("Play"); launchSelected(ve.id(), null); });
            btns.add(play);
            RoundedButton sel = new RoundedButton(selected ? "Selected" : "Select");
            sel.setEnabled(!selected);
            sel.addActionListener(e -> { settings.selectedVersion = ve.id(); settings.save(); refreshPlay(); refreshVersionsList(); });
            btns.add(sel);
            RoundedButton del = new RoundedButton("Delete");
            del.addActionListener(e -> {
                if (confirm("Delete " + ve.id() + "?", "This removes the game files for “" + ve.id() + trustSuffix() + "” from your computer.\nYour worlds in that version's folder will be deleted too.\n\nThis cannot be undone.")) {
                    deleteVersionFolder(ve.id());
                }
            });
            btns.add(del);
        } else {
            RoundedButton inst = new RoundedButton("Install", true);
            inst.addActionListener(e -> installVersionAsync(ve.id(), ve.url(), () -> { settings.selectedVersion = ve.id(); settings.save(); refreshAll(); }));
            btns.add(inst);
        }
        RoundedButton re = new RoundedButton("Re-check files");
        if (!installed) re.setVisible(false);
        re.addActionListener(e -> installVersionAsync(ve.id(), ve.url(), () -> refreshAll()));
        btns.add(re);
        card.add(btns, BorderLayout.EAST);
        JPanel wrap = new JPanel(new BorderLayout()); wrap.setOpaque(false); wrap.add(card);
        wrap.setMaximumSize(new Dimension(Short.MAX_VALUE, 68));
        wrap.setBorder(new EmptyBorder(0, 0, 8, 0));
        return wrap;
    }
    String trustSuffix() { return ""; }

    void deleteVersionFolder(String id) {
        try {
            Path dir = settings.gameDir().resolve("versions").resolve(id);
            deleteTree(dir);
            if (id.equals(settings.selectedVersion)) { settings.selectedVersion = ""; settings.save(); }
            appendLog("Deleted version “" + id + "”.");
            refreshAll();
        } catch (Exception e) { info("Delete failed", e.getMessage()); }
    }
    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var walk = Files.walk(p)) { walk.sorted(Comparator.reverseOrder()).forEach(f -> { try { Files.deleteIfExists(f); } catch (Exception ignored) { } }); }
    }

    void installVersionAsync(String id, String url, Runnable after) {
        showPage("Play");
        appendLog("Installing Minecraft “" + id + "”…");
        setBusy(true);
        LauncherEngine eng = new LauncherEngine(); eng.setProgress(engineProgress());
        new SwingWorker<Void, String>() {
            protected Void doInBackground() throws Exception {
                try { eng.installVersion(settings.gameDir(), id, url); }
                catch (LauncherEngine.Cancelled c) { publish("Install cancelled."); throw c; }
                return null;
            }
            protected void process(List<String> c) { for (String s : c) appendLog(s); }
            protected void done() {
                setBusy(false);
                try { get(); appendLog("Done — “" + id + "” is ready."); progressMeter.set(0, 0, "Ready"); }
                catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    if (!(cause instanceof LauncherEngine.Cancelled)) {
                        appendLog("Install failed: " + cause.getMessage());
                        JOptionPane.showMessageDialog(ClamyApp.this, "Install didn't finish.\n\n" + cause.getMessage(), "Install problem", JOptionPane.ERROR_MESSAGE);
                    }
                }
                refreshAll();
                if (after != null) SwingUtilities.invokeLater(after);
            }
        }.execute();
    }

    void installFabricAsync(String minecraftVersion) {
        showPage("Play");
        appendLog("Adding Fabric loader to Minecraft " + minecraftVersion + "…");
        setBusy(true);
        LauncherEngine eng = new LauncherEngine(); eng.setProgress(engineProgress());
        new SwingWorker<LauncherEngine.FabricInstall, String>() {
            protected LauncherEngine.FabricInstall doInBackground() { return eng.installFabric(settings.gameDir(), minecraftVersion); }
            protected void process(List<String> c) { for (String s : c) appendLog(s); }
            protected void done() {
                setBusy(false);
                try {
                    var r = get();
                    settings.selectedVersion = r.versionId(); settings.save();
                    appendLog("Fabric is ready: " + r.versionId() + " — press PLAY to launch with mods.");
                    refreshAll();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    appendLog("Fabric install failed: " + cause.getMessage());
                    JOptionPane.showMessageDialog(ClamyApp.this, "Fabric didn't install.\n\n" + cause.getMessage(), "Problem", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    // ---------- ONECLIENT ----------
    void buildOneClientPage() {
        JPanel page = pageShell("OneClient", "The popular all-in-one client by Polyfrost — Sodium and friends for FPS, plus PvP and quality-of-life mods. Clamy installs the official builds for you.");
        JPanel body = new JPanel(); body.setOpaque(false); body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        Card hero = new Card(); hero.setLayout(new BorderLayout(16, 0));
        hero.add(col(lbl("OneClient, two simple ways", 20, true),
                muted("1) Inside Clamy (easiest): the official OneClient modpack from Modrinth — Fabric + its mods, launched by Clamy's Play button.", 13),
                muted("2) Official app: Polyfrost's own OneClient launcher downloaded from GitHub, if you'd rather run that instead.", 13)), BorderLayout.CENTER);
        body.add(hero); body.add(Box.createVerticalStrut(14));

        Card inside = new Card(); inside.setLayout(new BorderLayout(0, 8));
        inside.add(col(lbl("Option 1 — Install inside Clamy  (recommended)", 16, true),
                bodyText("Clamy downloads the modpack, installs Fabric for the right Minecraft version, and puts every mod in its own OneClient folder. Your normal versions stay untouched.", 12.5f)), BorderLayout.NORTH);
        JPanel inRow = row(lbl("Minecraft version for OneClient:", 13, true));
        oneClientVersionCombo = new JComboBox<>(); styleDarkCombo(oneClientVersionCombo);
        oneClientVersionCombo.setPreferredSize(new Dimension(180, 36));
        inRow.add(oneClientVersionCombo);
        RoundedButton instOc = new RoundedButton("Install OneClient", true);
        instOc.addActionListener(e -> {
            String mc = (String) oneClientVersionCombo.getSelectedItem();
            if (mc == null) { info("Pick a version", "Clamy is still loading the list — try Refresh. Or pick the official app below."); return; }
            installOneClientAsync(mc);
        });
        inRow.add(instOc);
        RoundedButton playOc = new RoundedButton("Play OneClient");
        playOc.addActionListener(e -> {
            settings.selectedVersion = "oneclient"; settings.save(); refreshPlay();
            showPage("Play"); launchSelected(engine.oneClientInstanceInfo(settings.gameDir()).fabricVersionId(), engine.oneClientInstanceInfo(settings.gameDir()).gameDir());
        });
        inRow.add(playOc);
        RoundedButton refreshOc = new RoundedButton("Refresh versions");
        refreshOc.addActionListener(e -> fetchOneClientVersionsAsync());
        inRow.add(refreshOc);
        inside.add(inRow, BorderLayout.CENTER);
        oneClientPageStatus = muted("Checking whether OneClient is already installed…", 12.5f);
        inside.add(oneClientPageStatus, BorderLayout.SOUTH);
        body.add(inside); body.add(Box.createVerticalStrut(14));

        Card official = new Card(); official.setLayout(new BorderLayout(0, 8));
        official.add(col(lbl("Option 2 — Official OneClient app", 16, true),
                bodyText("Downloads Polyfrost's own launcher for this computer from GitHub (Polyfrost/OneLauncher releases) and opens the installer. Independent of Clamy.", 12.5f)), BorderLayout.NORTH);
        officialAssetLabel = muted("Looking up the right download for this computer…", 12.5f);
        JPanel offRow = row();
        RoundedButton dl = new RoundedButton("Download official app", true);
        dl.addActionListener(e -> downloadOfficialAsync());
        RoundedButton gh = new RoundedButton("Open GitHub releases"); gh.addActionListener(e -> openBrowser("https://github.com/Polyfrost/OneLauncher/releases"));
        offRow.add(dl); offRow.add(gh);
        official.add(offRow, BorderLayout.CENTER);
        official.add(officialAssetLabel, BorderLayout.SOUTH);
        body.add(official); body.add(Box.createVerticalStrut(14));

        Card notes = new Card(); notes.setLayout(new BorderLayout(0, 6));
        notes.add(col(lbl("Good to know", 16, true),
                wrapped("•  OneClient is open source (GPL-3.0) by Polyfrost. Clamy is not affiliated with Polyfrost, Mojang or Microsoft — it just installs their official releases.", 12.5f, cText, 860),
                wrapped("•  The modpack inside Clamy uses Fabric. Mods live in  minecraft/instances/OneClient/mods  — you can remove or add .jar mods there any time.", 12.5f, cText, 860),
                wrapped("•  Updating: press Install again after Polyfrost publishes a new modpack build. Clamy skips files you already have.", 12.5f, cText, 860)), BorderLayout.NORTH);
        body.add(notes);
        page.add(scrollable(body), BorderLayout.CENTER);
        pages.put("OneClient", page);
    }

    void refreshOneClientStatus() {
        var oc = engine.oneClientInstanceInfo(settings.gameDir());
        if (oneClientPageStatus != null) {
            oneClientPageStatus.setText(oc != null
                    ? "Installed inside Clamy: Minecraft " + oc.minecraftVersion() + " + Fabric (" + oc.fabricVersionId() + "). Press Play OneClient above, or pick it on the Play page."
                    : "Not installed inside Clamy yet. Pick a Minecraft version above and press Install OneClient.");
        }
        if (oc != null && oneClientStatusLabel != null) oneClientStatusLabel.setText("Installed: Minecraft " + oc.minecraftVersion() + " + Fabric. Press Play OneClient here or select it on the Play page.");
    }

    void fetchOneClientVersionsAsync() {
        LauncherEngine eng = new LauncherEngine();
        new SwingWorker<List<String>, Object>() {
            protected List<String> doInBackground() { return eng.oneClientGameVersions(); }
            protected void done() {
                try {
                    oneClientGames = get();
                    if (oneClientVersionCombo != null) {
                        oneClientVersionCombo.removeAllItems();
                        for (String g : oneClientGames) oneClientVersionCombo.addItem(g);
                        // prefer a 1.21.x-ish stable if present, else first
                        String pref = oneClientGames.stream().filter(g -> g.startsWith("1.21")).findFirst().orElse(oneClientGames.isEmpty() ? null : oneClientGames.get(0));
                        if (pref != null) oneClientVersionCombo.setSelectedItem(pref);
                    }
                    if (oneClientPageStatus != null && engine.oneClientInstanceInfo(settings.gameDir()) == null)
                        oneClientPageStatus.setText(oneClientGames.size() + " OneClient builds available. Pick a Minecraft version and press Install OneClient.");
                } catch (Exception e) {
                    Throwable c = e.getCause() == null ? e : e.getCause();
                    if (oneClientPageStatus != null) oneClientPageStatus.setText("Couldn't load OneClient versions (" + c.getMessage() + "). Check your connection, or use the official app below.");
                }
            }
        }.execute();
    }

    void fetchOfficialAssetAsync() {
        LauncherEngine eng = new LauncherEngine();
        new SwingWorker<LauncherEngine.DownloadAsset, Object>() {
            protected LauncherEngine.DownloadAsset doInBackground() { return eng.latestOneClientAppAsset(); }
            protected void done() {
                try {
                    officialAsset = get();
                    if (officialAssetLabel != null) officialAssetLabel.setText("For this computer: " + officialAsset.name() + (officialAsset.size() > 0 ? " (" + (officialAsset.size() / 1048576) + " MB)" : ""));
                } catch (Exception e) {
                    if (officialAssetLabel != null) officialAssetLabel.setText("Couldn't check GitHub right now — use “Open GitHub releases” instead.");
                }
            }
        }.execute();
    }

    void installOneClientAsync(String mcVersion) {
        showPage("Play");
        appendLog("Installing OneClient (Minecraft " + mcVersion + ") inside Clamy…");
        setBusy(true);
        LauncherEngine eng = new LauncherEngine(); eng.setProgress(engineProgress());
        new SwingWorker<LauncherEngine.ModpackInstance, String>() {
            protected LauncherEngine.ModpackInstance doInBackground() { return eng.installOneClientModpack(settings.gameDir(), mcVersion); }
            protected void process(List<String> c) { for (String s : c) appendLog(s); }
            protected void done() {
                setBusy(false);
                try {
                    var r = get();
                    settings.selectedVersion = "oneclient"; settings.save();
                    appendLog("OneClient installed (Minecraft " + r.minecraftVersion() + "). Press PLAY — welcome to the fast lane.");
                    refreshAll();
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    appendLog("OneClient install failed: " + cause.getMessage());
                    JOptionPane.showMessageDialog(ClamyApp.this, "OneClient didn't install.\n\n" + cause.getMessage() + "\n\nYou can also try the official app on the OneClient page.", "Problem", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    void downloadOfficialAsync() {
        if (officialAsset == null) { fetchOfficialAssetAsync(); info("One moment", "Clamy is still finding the right download. Try again in a second."); return; }
        Path destDir = Path.of(System.getProperty("user.home"), "Downloads");
        Path dest = destDir.resolve(officialAsset.name());
        appendLog("Downloading the official OneClient app: " + officialAsset.name());
        showPage("Play"); setBusy(true);
        LauncherEngine eng = new LauncherEngine(); eng.setProgress(engineProgress());
        new SwingWorker<Path, String>() {
            protected Path doInBackground() { return eng.downloadTo(dest, officialAsset.url()); }
            protected void process(List<String> c) { for (String s : c) appendLog(s); }
            protected void done() {
                setBusy(false);
                try {
                    get();
                    appendLog("Downloaded to " + dest);
                    if (confirm("Download complete", "Clamy downloaded:\n" + dest + "\n\nOpen it now to install the official OneClient app?")) {
                        try { Desktop.getDesktop().open(dest.toFile()); } catch (Exception ex) { openFolder(destDir); }
                    }
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    JOptionPane.showMessageDialog(ClamyApp.this, "Download failed.\n\n" + cause.getMessage(), "Problem", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    // ---------- CUSTOMISE ----------
    void buildCustomisePage() {
        JPanel page = pageShell("Customise", "Make Clamy yours. Changes apply instantly and are remembered.");
        JPanel body = new JPanel(); body.setOpaque(false); body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        Card colour = new Card(); colour.setLayout(new BorderLayout(0, 8));
        colour.add(col(lbl("Accent colour", 16, true), muted("Buttons, the Play hero and highlights. Pick a preset or choose your own.", 12.5f)), BorderLayout.NORTH);
        JPanel swatches = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 6)); swatches.setOpaque(false);
        String[] presets = {"#FF2727 Clamy red", "#12B5A5 Clam teal", "#3FA9F5 Sky", "#FFB020 Sunny", "#FF6B6B Coral", "#F65FA5 Pink", "#78C850 Lime"};
        for (String p : presets) {
            String hex = p.split(" ")[0];
            Color swCol; try { swCol = Color.decode(hex); } catch (Exception ex) { swCol = accent; }
            final Color fcol = swCol;
            JComponent sw = new JComponent() {
                boolean hov;
                { setPreferredSize(new Dimension(46, 46)); setMaximumSize(new Dimension(46, 46));
                  setToolTipText(p); setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                  addMouseListener(new MouseAdapter() {
                      public void mouseEntered(MouseEvent e) { hov = true; repaint(); }
                      public void mouseExited(MouseEvent e) { hov = false; repaint(); }
                      public void mouseClicked(MouseEvent e) { settings.accent = hex; settings.save(); rebuildPreservingPage(); }
                  }); }
                protected void paintComponent(Graphics g) {
                    Graphics2D g2 = (Graphics2D) g.create();
                    g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    int d = hov ? 40 : 36, x = (getWidth() - d) / 2, y = (getHeight() - d) / 2;
                    g2.setColor(new Color(0, 0, 0, 80)); g2.fillOval(x, y + 3, d, d);
                    g2.setColor(fcol); g2.fillOval(x, y, d, d);
                    g2.setColor(new Color(255, 255, 255, 70)); g2.fillOval(x + d / 5, y + d / 8, d / 3, d / 5);
                    if (hex.equalsIgnoreCase(settings.accent)) {
                        g2.setColor(Color.WHITE); g2.setStroke(new BasicStroke(2.5f));
                        g2.drawOval(x - 3, y - 3, d + 6, d + 6);
                    }
                    g2.dispose();
                }
            };
            swatches.add(sw);
        }
        RoundedButton customColour = new RoundedButton("Choose your own colour…");
        customColour.addActionListener(e -> {
            Color start; try { start = Color.decode(settings.accent); } catch (Exception ex) { start = accent; }
            Color chosen = JColorChooser.showDialog(this, "Pick Clamy's accent colour", start);
            if (chosen != null) {
                settings.accent = String.format("#%02X%02X%02X", chosen.getRed(), chosen.getGreen(), chosen.getBlue());
                settings.save(); rebuildPreservingPage();
            }
        });
        swatches.add(customColour);
        JPanel preview = row(new RoundedButton("PLAY preview", true), new Pill("Sample tag", accent));
        colour.add(swatches, BorderLayout.CENTER);
        colour.add(preview, BorderLayout.SOUTH);
        body.add(colour); body.add(Box.createVerticalStrut(14));

        Card theme = new Card(); theme.setLayout(new BorderLayout(0, 8));
        theme.add(col(lbl("Theme", 16, true), muted("Dark is easy on the eyes at night. Light is bright and simple.", 12.5f)), BorderLayout.NORTH);
        JPanel themeRow = row();
        RoundedButton darkB = new RoundedButton("Dark", !"Light".equals(settings.theme));
        darkB.addActionListener(e -> { settings.theme = "Dark"; settings.save(); rebuildPreservingPage(); });
        RoundedButton lightB = new RoundedButton("Light", "Light".equals(settings.theme));
        lightB.addActionListener(e -> { settings.theme = "Light"; settings.save(); rebuildPreservingPage(); });
        themeRow.add(darkB); themeRow.add(lightB);
        theme.add(themeRow, BorderLayout.CENTER);
        body.add(theme); body.add(Box.createVerticalStrut(14));

        Card bg = new Card(); bg.setLayout(new BorderLayout(0, 8));
        bg.add(col(lbl("Play-screen background", 16, true), muted("Image (default) uses the bundled clamyBG.png wallpaper — or pick your own. Gradient uses your accent colour.", 12.5f)), BorderLayout.NORTH);
        JPanel bgRow = row();
        JComboBox<String> bgCombo = new JComboBox<>(new String[]{"Gradient", "Image", "Plain"}); styleDarkCombo(bgCombo);
        bgCombo.setSelectedItem(settings.backgroundStyle == null ? "Gradient" : settings.backgroundStyle);
        bgCombo.setFont(font(14, false));
        bgCombo.addActionListener(e -> { settings.backgroundStyle = String.valueOf(bgCombo.getSelectedItem()); settings.save(); rebuildPreservingPage(); });
        bgRow.add(lbl("Style:", 13, true)); bgRow.add(bgCombo);
        RoundedButton chooseBg = new RoundedButton("Choose wallpaper image…");
        chooseBg.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(); fc.setFileFilter(new FileNameExtensionFilter("Images", "png", "jpg", "jpeg"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                settings.backgroundImage = fc.getSelectedFile().getAbsolutePath();
                settings.backgroundStyle = "Image"; settings.save(); rebuildPreservingPage();
            }
        });
        bgRow.add(chooseBg);
        if (settings.backgroundImage != null && !settings.backgroundImage.isBlank())
            bgRow.add(muted("Current: " + Path.of(settings.backgroundImage).getFileName(), 11.5f));
        bg.add(bgRow, BorderLayout.CENTER);
        body.add(bg); body.add(Box.createVerticalStrut(14));

        Card logo = new Card(); logo.setLayout(new BorderLayout(12, 0));
        JPanel logoPreview = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0)); logoPreview.setOpaque(false);
        if (logoIcon(72) != null) logoPreview.add(new JLabel(logoIcon(72))); else logoPreview.add(new LogoView(72));
        logo.add(logoPreview, BorderLayout.WEST);
        logo.add(col(lbl("Launcher logo", 16, true),
                bodyText("Clamy looks for  assets/logo.png  next to Clamy.jar. Send / drop your logo file there (square PNG works best) and it appears here and in the sidebar instantly.", 12.5f),
                muted("Looking in: " + logoTargetDir().toAbsolutePath(), 11.5f)), BorderLayout.CENTER);
        RoundedButton chooseLogo = new RoundedButton("Use my logo file…");
        chooseLogo.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(); fc.setFileFilter(new FileNameExtensionFilter("Images", "png", "jpg", "jpeg"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                try {
                    Path targetDir = logoTargetDir(); Files.createDirectories(targetDir);
                    Path source = fc.getSelectedFile().toPath();
                    BufferedImage img = ImageIO.read(source.toFile());
                    if (img == null) { info("Not an image", "Clamy couldn't read that file as an image. Try a PNG or JPG."); return; }
                    ImageIO.write(img, "png", targetDir.resolve("logo.png").toFile());
                    // also keep a copy in ~/.clamy/assets so it survives anywhere the jar moves
                    Path homeAssets = ClamySettings.DATA_DIR.resolve("assets"); Files.createDirectories(homeAssets);
                    Files.copy(targetDir.resolve("logo.png"), homeAssets.resolve("logo.png"), StandardCopyOption.REPLACE_EXISTING);
                    info("Logo updated", "Your logo is now Clamy's logo. It will show in the sidebar and on the About page.");
                    rebuildPreservingPage();
                } catch (Exception ex) { info("Couldn't save logo", ex.getMessage()); }
            }
        });
        RoundedButton openAssets = new RoundedButton("Open assets folder");
        openAssets.addActionListener(e -> openFolder(logoTargetDir()));
        logo.add(row(chooseLogo, openAssets), BorderLayout.SOUTH);
        body.add(logo); body.add(Box.createVerticalStrut(14));

        Card textSize = new Card(); textSize.setLayout(new BorderLayout(0, 8));
        textSize.add(col(lbl("Text size", 16, true), muted("Make everything a little bigger or smaller. 100% is the default.", 12.5f)), BorderLayout.NORTH);
        JPanel tsRow = row();
        JSlider ts = new JSlider(85, 130, (int) Math.round(settings.uiScale * 100));
        ts.setMajorTickSpacing(15); ts.setPaintTicks(true);
        ts.setPreferredSize(new Dimension(320, 32));
        JLabel tsLbl = lbl((int) Math.round(settings.uiScale * 100) + "%", 14, true);
        ts.addChangeListener(e -> {
            tsLbl.setText(ts.getValue() + "%");
            if (!ts.getValueIsAdjusting()) { settings.uiScale = ts.getValue() / 100.0; settings.save(); rebuildPreservingPage(); }
        });
        tsRow.add(ts); tsRow.add(tsLbl);
        textSize.add(tsRow, BorderLayout.CENTER);
        body.add(textSize);

        page.add(scrollable(body), BorderLayout.CENTER);
        pages.put("Customise", page);
    }

    void rebuildPreservingPage() {
        String keep = currentPage;
        int w = getWidth(), h = getHeight();
        buildShell();
        setSize(w, h);
    }

    // ---------- SETTINGS ----------
    void buildSettingsPage() {
        JPanel page = pageShell("Settings", "Plain-English options. Everything saves automatically.");
        JPanel body = new JPanel(); body.setOpaque(false); body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));

        // RAM
        Card ram = new Card(); ram.setLayout(new BorderLayout(0, 6));
        ram.add(col(lbl("Memory (RAM)", 16, true),
                bodyText("More RAM = smoother game, especially with mods like OneClient. 4 GB suits most computers; 6–8 GB is nice for modded play. Don't use all your RAM.", 12.5f)), BorderLayout.NORTH);
        JPanel ramRow = row();
        JSlider ramSlider = new JSlider(512, 16384, settings.ramMb);
        ramSlider.setMajorTickSpacing(2048); ramSlider.setMinorTickSpacing(512); ramSlider.setPaintTicks(true); ramSlider.setSnapToTicks(true);
        ramSlider.setPreferredSize(new Dimension(380, 36));
        settingsRamValue = lbl(formatRam(settings.ramMb), 15, true);
        ramSlider.addChangeListener(e -> {
            int v = ramSlider.getValue();
            settingsRamValue.setText(formatRam(v));
            if (!ramSlider.getValueIsAdjusting()) { settings.ramMb = v; settings.save(); appendLog("Memory set to " + formatRam(v) + "."); }
        });
        ramRow.add(ramSlider); ramRow.add(settingsRamValue);
        RoundedButton ramAuto = new RoundedButton("Recommended for this computer");
        ramAuto.addActionListener(e -> {
            int rec = ClamySettings.recommendedRamMb();
            ramSlider.setValue(rec); settings.ramMb = rec; settings.save();
            settingsRamValue.setText(formatRam(rec));
            info("Recommended RAM", "Clamy suggests " + formatRam(rec) + " for this computer. It's already set.");
        });
        ramRow.add(ramAuto);
        ram.add(ramRow, BorderLayout.CENTER);
        body.add(ram); body.add(Box.createVerticalStrut(14));

        // Window
        Card win = new Card(); win.setLayout(new BorderLayout(0, 8));
        win.add(col(lbl("Game window", 16, true), muted("How big the Minecraft window opens.", 12.5f)), BorderLayout.NORTH);
        JPanel winRow = row();
        String[] presets = {"854 x 480 (windowed)", "1280 x 720 (windowed)", "1600 x 900 (windowed)", "1920 x 1080 (windowed)"};
        JComboBox<String> resCombo = new JComboBox<>(presets); styleDarkCombo(resCombo);
        resCombo.setSelectedItem(settings.resolution);
        if (resCombo.getSelectedItem() == null && presets.length > 0) resCombo.setSelectedIndex(0);
        resCombo.addActionListener(e -> { settings.resolution = String.valueOf(resCombo.getSelectedItem()); settings.save(); });
        winRow.add(lbl("Size:", 13, true)); winRow.add(resCombo);
        JCheckBox fs = new JCheckBox("Open full-screen", settings.fullscreen); fs.setForeground(cText); fs.setOpaque(false);
        fs.setFont(font(13.5f, false)); if (fs.getUI() != null) { /* keep platform look */ }
        fs.addActionListener(e -> { settings.fullscreen = fs.isSelected(); settings.save(); });
        winRow.add(fs);
        JCheckBox closeCb = new JCheckBox("Close Clamy when the game starts (game keeps running)", settings.closeOnLaunch); closeCb.setForeground(cText); closeCb.setOpaque(false);
        closeCb.setFont(font(13.5f, false));
        closeCb.addActionListener(e -> { settings.closeOnLaunch = closeCb.isSelected(); settings.save(); });
        JPanel winCol = new JPanel(); winCol.setOpaque(false); winCol.setLayout(new BoxLayout(winCol, BoxLayout.Y_AXIS));
        winCol.add(winRow);
        winCol.add(row(closeCb));
        win.add(winCol, BorderLayout.CENTER);
        body.add(win); body.add(Box.createVerticalStrut(14));

        // Java
        Card java = new Card(); java.setLayout(new BorderLayout(0, 8));
        java.add(col(lbl("Java", 16, true),
                bodyText("Clamy normally picks the right Java for your Minecraft version automatically (you are running Java " + System.getProperty("java.version") + " for Clamy itself). Only change this if the game won't start.", 12.5f)), BorderLayout.NORTH);
        JPanel javaRow = row();
        JTextField javaField = new JTextField(settings.javaPath == null ? "" : settings.javaPath, 34); javaField.setFont(mono(12)); styleDarkField(javaField);
        javaField.setToolTipText("Leave empty for auto — Clamy finds Java 21 / 17 / 8 as needed");
        RoundedButton javaChoose = new RoundedButton("Choose Java…");
        javaChoose.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("Pick the java executable (inside the JDK's bin folder)");
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                javaField.setText(fc.getSelectedFile().getAbsolutePath());
                settings.javaPath = javaField.getText().trim(); settings.save();
            }
        });
        RoundedButton javaAuto = new RoundedButton("Auto (recommended)");
        javaAuto.addActionListener(e -> { javaField.setText(""); settings.javaPath = ""; settings.save(); info("Java", "Clamy will auto-detect the right Java for each version."); });
        javaRow.add(javaField); javaRow.add(javaChoose); javaRow.add(javaAuto);
        java.add(javaRow, BorderLayout.CENTER);
        body.add(java); body.add(Box.createVerticalStrut(14));

        // Advanced
        Card adv = new Card(); adv.setLayout(new BorderLayout(0, 8));
        adv.add(col(lbl("Advanced startup options", 16, true),
                muted("Leave blank unless you know what you're doing. Example:  -XX:+UseG1GC -Dmy.option=value", 12.5f)), BorderLayout.NORTH);
        JTextField jvmField = new JTextField(settings.jvmArgs == null ? "" : settings.jvmArgs, 48); jvmField.setFont(mono(12)); styleDarkField(jvmField);
        jvmField.addActionListener(e -> { settings.jvmArgs = jvmField.getText().trim(); settings.save(); info("Saved", "Startup options saved. They apply next time you press Play."); });
        RoundedButton jvmSave = new RoundedButton("Save startup options");
        jvmSave.addActionListener(e -> { settings.jvmArgs = jvmField.getText().trim(); settings.save(); info("Saved", "Startup options saved."); });
        adv.add(row(jvmField, jvmSave), BorderLayout.CENTER);
        body.add(adv); body.add(Box.createVerticalStrut(14));

        // Folder
        Card folder = new Card(); folder.setLayout(new BorderLayout(0, 8));
        folder.add(col(lbl("Game folder", 16, true),
                muted("Versions, mods, worlds and settings live here. Default: " + ClamySettings.GAME_DIR_DEFAULT, 12.5f)), BorderLayout.NORTH);
        JPanel fRow = row();
        JTextField folderField = new JTextField(settings.gameDir, 36); folderField.setFont(mono(12)); styleDarkField(folderField);
        RoundedButton fChoose = new RoundedButton("Choose…");
        fChoose.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(); fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                folderField.setText(fc.getSelectedFile().getAbsolutePath());
                settings.gameDir = folderField.getText().trim(); settings.save(); appendLog("Game folder changed to " + settings.gameDir);
                refreshAll();
            }
        });
        RoundedButton fOpen = new RoundedButton("Open folder");
        fOpen.addActionListener(e -> openFolder(Path.of(folderField.getText().trim().isBlank() ? settings.gameDir : folderField.getText().trim())));
        fRow.add(folderField); fRow.add(fChoose); fRow.add(fOpen);
        folder.add(fRow, BorderLayout.CENTER);
        body.add(folder);

        page.add(scrollable(body), BorderLayout.CENTER);
        pages.put("Settings", page);
    }
    static String formatRam(int mb) { return mb >= 1024 ? (mb / 1024.0 == (int) (mb / 1024.0) ? (mb / 1024) + " GB" : String.format("%.1f GB", mb / 1024.0)) + " (" + mb + " MB)" : mb + " MB"; }

    // ---------- ABOUT ----------
    void buildAboutPage() {
        JPanel page = pageShell("About Clamy", "A simple Minecraft launcher, built with Java 27.");
        JPanel body = new JPanel(); body.setOpaque(false); body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        Card top = new Card(); top.setLayout(new BorderLayout(16, 0));
        top.add(logoIcon(72) != null ? new JLabel(logoIcon(72)) : new LogoView(72), BorderLayout.WEST);
        top.add(col(lbl("Clamy 1.0", 22, true),
                wrapped("Vanilla + Fabric versions from Mojang, offline accounts, and the official OneClient modpack/app — nothing to configure, just press Play.", 13, cText, 720),
                muted("Built with Java 27 (" + System.getProperty("java.version") + " on this computer). Your files live in " + ClamySettings.DATA_DIR + " by default.", 12)), BorderLayout.CENTER);
        body.add(top); body.add(Box.createVerticalStrut(14));

        Card how = new Card(); how.setLayout(new BorderLayout(0, 6));
        how.add(col(lbl("How accounts work in Clamy 1.0", 15, true),
                wrapped("•  Offline names: type any name (3–16 letters/numbers/underscore). It works for single-player and offline-mode servers.", 12.5f, cText, 860),
                wrapped("•  Premium servers that check Mojang accounts need a real Microsoft sign-in. That's planned — it needs an official Microsoft app registration, so Clamy won't pretend otherwise.", 12.5f, cText, 860),
                wrapped("•  Never enter your Microsoft password into any fan launcher. Real sign-in always happens in Microsoft's own browser window.", 12.5f, cText, 860)), BorderLayout.NORTH);
        body.add(how); body.add(Box.createVerticalStrut(14));

        Card credits = new Card(); credits.setLayout(new BorderLayout(0, 6));
        credits.add(col(lbl("Credits & honesty", 15, true),
                lbl("Minecraft is a trademark of Mojang/Microsoft. Clamy is a fan-made launcher and is not affiliated with or endorsed by Mojang, Microsoft, Fabric, Modrinth or Polyfrost.", 12.5f, false),
                lbl("OneClient and OneLauncher are by Polyfrost (open source, GPL-3.0). Fabric loader is by the Fabric project. Version data comes from Mojang's public manifests.", 12.5f, false)), BorderLayout.NORTH);
        JPanel links = row();
        for (String[] l : new String[][]{{"Minecraft.net", "https://www.minecraft.net"}, {"Fabric", "https://fabricmc.net"}, {"Modrinth", "https://modrinth.com"}, {"Polyfrost / OneClient", "https://github.com/Polyfrost/OneLauncher"}}) {
            RoundedButton b = new RoundedButton(l[0]); b.addActionListener(e -> openBrowser(l[1])); links.add(b);
        }
        credits.add(links, BorderLayout.CENTER);
        body.add(credits); body.add(Box.createVerticalStrut(14));

        Card files = new Card(); files.setLayout(new BorderLayout(0, 6));
        files.add(col(lbl("Your files", 15, true),
                muted("Settings & accounts: " + ClamySettings.DATA_DIR.resolve("settings.json"), 12),
                muted("Game (versions, OneClient mods, worlds): " + settings.gameDir(), 12),
                muted("Logo: drop logo.png in " + logoTargetDir().toAbsolutePath() + " (or use Customise → Use my logo file).", 12)), BorderLayout.NORTH);
        JPanel fBtns = row();
        RoundedButton o1 = new RoundedButton("Open Clamy data folder"); o1.addActionListener(e -> openFolder(ClamySettings.DATA_DIR));
        RoundedButton o2 = new RoundedButton("Open game folder"); o2.addActionListener(e -> openFolder(settings.gameDir()));
        fBtns.add(o1); fBtns.add(o2);
        files.add(fBtns, BorderLayout.CENTER);
        body.add(files);

        page.add(scrollable(body), BorderLayout.CENTER);
        pages.put("About", page);
    }

    // ---------- accounts ----------
    void addAccountDialog() {
        JTextField nameField = new JTextField(20);
        JLabel err = lbl("", 12, true, new Color(0xE04848));
        Object[] msg = {lbl("Choose a name for offline play (3–16 characters: letters, numbers or _).", 13, false), nameField, err};
        int ok = JOptionPane.showConfirmDialog(this, msg, "Add offline account", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) return;
        String name = nameField.getText().trim();
        if (!name.matches("[A-Za-z0-9_]{3,16}")) {
            info("That name won't work", "Offline names must be 3–16 characters and only use letters, numbers or underscore (_).");
            return;
        }
        if (!settings.accounts.contains(name)) settings.accounts.add(name);
        settings.accountName = name; settings.save();
        appendLog("Account set to “" + name + "” (offline).");
        rebuildPreservingPage();
    }

    void showAccountsDialog() {
        JPanel p = new JPanel(); p.setOpaque(false); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        ButtonGroup group = new ButtonGroup();
        Map<JRadioButton,String> map = new LinkedHashMap<>();
        for (String acc : settings.accounts) {
            JRadioButton rb = new JRadioButton("<html><b>" + acc + "</b> &nbsp;<font color='#888888'>offline</font></html>", acc.equals(settings.accountName));
            rb.setFont(font(14, false));
            group.add(rb); map.put(rb, acc);
            JPanel r = row(new PixelFace(acc, 30), rb);
            p.add(r); p.add(Box.createVerticalStrut(4));
        }
        JRadioButton[] sel = new JRadioButton[1];
        int ok = JOptionPane.showConfirmDialog(this, p, "Choose account", JOptionPane.OK_CANCEL_OPTION);
        if (ok != JOptionPane.OK_OPTION) return;
        for (var e : map.entrySet()) if (e.getKey().isSelected()) sel[0] = e.getKey();
        if (sel[0] != null) {
            settings.accountName = map.get(sel[0]); settings.save();
            appendLog("Account switched to “" + settings.accountName + "”.");
            rebuildPreservingPage();
        }
    }

    // ---------- boot ----------
    ClamyApp() {
        super("Clamy — Minecraft Launcher");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(980, 640));
        setSize(1220, 800);
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception ignored) { }
        // dialog/button defaults follow system LAF; our custom buttons paint themselves
        buildShell();
        setLocationRelativeTo(null);
        appendLog("Welcome to Clamy 1.0 (Java " + System.getProperty("java.version") + ").");
        appendLog("Game folder: " + settings.gameDir());
        var oc = engine.oneClientInstanceInfo(settings.gameDir());
        appendLog(oc != null ? "OneClient is installed inside Clamy (Minecraft " + oc.minecraftVersion() + ")." : "Tip: visit the OneClient page to install the official OneClient modpack inside Clamy.");
        if (settings.selectedVersion != null && !settings.selectedVersion.isBlank())
            appendLog("Selected version: " + settings.selectedVersion + (engine.isInstalled(settings.gameDir(), settings.selectedVersion) ? " (installed)" : " (not downloaded yet — PLAY will download it)"));
        // prefetch manifest quietly so Play/Versions feels instant
        fetchManifestAsync(false);
    }

    public static void main(String[] args) {
        if (args.length > 0 && args[0].equals("--self-test")) { System.exit(SelfTest.run()); return; }
        if (args.length > 0 && args[0].equals("--install") && args.length > 1) {
            settings = ClamySettings.load();
            try {
                LauncherEngine eng = new LauncherEngine();
                String url = null;
                for (var ve : eng.fetchManifest().versions()) if (ve.id().equals(args[1])) { url = ve.url(); break; }
                if (url == null && !java.nio.file.Files.exists(settings.gameDir().resolve("versions").resolve(args[1]).resolve(args[1] + ".json"))) { System.err.println("Unknown version " + args[1]); System.exit(2); }
                eng.installVersion(settings.gameDir(), args[1], url);
                System.out.println("INSTALL OK " + args[1]);
                System.exit(0);
            } catch (Exception e) { System.err.println("INSTALL FAIL: " + e.getMessage()); System.exit(1); }
            return;
        }
        if (args.length > 0 && args[0].equals("--install-fabric") && args.length > 1) {
            settings = ClamySettings.load();
            try {
                LauncherEngine eng = new LauncherEngine();
                var r = eng.installFabric(settings.gameDir(), args[1]);
                System.out.println("FABRIC OK " + r.versionId());
                System.exit(0);
            } catch (Exception e) { System.err.println("FABRIC FAIL: " + e.getMessage()); System.exit(1); }
            return;
        }
        if (args.length > 0 && args[0].equals("--launch-test") && args.length > 1) {
            settings = ClamySettings.load();
            try {
                LauncherEngine eng = new LauncherEngine();
                int[] res = LauncherEngine.parseResolution(settings.resolution);
                if (res != null && res[0] == 854) res = null;
                java.util.List<String> cmd = eng.buildCommand(settings, settings.gameDir(), null, args[1], res);
                Process proc = eng.launch(cmd, settings.gameDir());
                long deadline = System.currentTimeMillis() + 45000;
                boolean alive = true;
                while (System.currentTimeMillis() < deadline) {
                    Thread.sleep(1000);
                    if (!proc.isAlive()) { alive = false; break; }
                }
                System.out.println("LAUNCH-TEST aliveAfterWait=" + alive + " exit=" + (proc.isAlive() ? "running" : proc.exitValue()));
                if (proc.isAlive()) proc.destroy();
                Thread.sleep(1500);
                if (proc.isAlive()) proc.destroyForcibly();
                System.exit(alive ? 0 : 3);
            } catch (Exception e) { System.err.println("LAUNCH FAIL: " + e.getMessage()); System.exit(1); }
            return;
        }
        if (args.length > 0 && args[0].equals("--print-command") && args.length > 1) {
            settings = ClamySettings.load();
            try {
                LauncherEngine eng = new LauncherEngine();
                int[] res = LauncherEngine.parseResolution(settings.resolution);
                if (res != null && res[0] == 854) res = null;
                List<String> cmd = eng.buildCommand(settings, settings.gameDir(), null, args[1], res);
                for (String c : cmd) System.out.println(c);
                System.exit(0);
            } catch (Exception e) { System.err.println("FAIL: " + e.getMessage()); System.exit(1); }
            return;
        }
        System.setProperty("apple.laf.useScreenMenuBar", "true");
        System.setProperty("com.apple.mrj.application.apple.menu.about.name", "Clamy");
        settings = ClamySettings.load();
        SwingUtilities.invokeLater(() -> {
            ClamyApp app = new ClamyApp();
            app.setVisible(true);
            if (args.length > 0 && args[0].equals("--screenshot")) {
                if (args.length > 1) app.showPage(args[1]);
                new Thread(() -> {
                    try { Thread.sleep(4000); } catch (Exception ignored) { }
                    SwingUtilities.invokeLater(() -> {
                        try {
                            BufferedImage img = new BufferedImage(app.getWidth(), app.getHeight(), BufferedImage.TYPE_INT_RGB);
                            Graphics2D g = img.createGraphics(); app.paintAll(g); g.dispose();
                            Path out = Path.of(System.getProperty("user.home"), "Documents/clamyLauncher/clamy-screenshot.png");
                            ImageIO.write(img, "png", out.toFile());
                            System.out.println("screenshot -> " + out);
                        } catch (Exception e) { System.err.println(e); }
                        System.exit(0);
                    });
                }).start();
            }
        });
    }

    /** Headless logic tests: JSON, rules, gav, command building prerequisites. Network checks are warnings only. */
    static class SelfTest {
        static int failures = 0;
        static void check(String name, boolean ok) {
            System.out.println((ok ? "PASS  " : "FAIL  ") + name);
            if (!ok) failures++;
        }
        static int run() {
            System.out.println("Clamy self-test (Java " + System.getProperty("java.version") + ")");
            // JSON
            Object v = Json.parse("{\"a\":[1,true,\"x\\u0041\"],\"b\":{\"c\":2.5}}");
            Map<String,Object> m = Json.obj(v);
            check("json parse array+unicode", Json.arr(m.get("a")).size() == 3 && "xA".equals(Json.arr(m.get("a")).get(2)));
            check("json nested number", Json.get(m, "b").get("c") instanceof Double);
            check("json stringify roundtrip", Json.obj(Json.parse(Json.stringify(Map.of("k", "v\"1")))).get("k").equals("v\"1"));
            // gav
            check("maven gav to path", LauncherEngine.gavToPath("net.fabricmc:sponge-mixin:0.15.0")[0].equals("net/fabricmc/sponge-mixin/0.15.0/sponge-mixin-0.15.0.jar"));
            // rules: no rules allowed; allow-osx only matters per platform — test deny wins inversion simply
            check("empty rules allow", LauncherEngine.rulesAllow(null, false));
            check("resolution parse", LauncherEngine.parseResolution("1920 x 1080")[0] == 1920);
            check("split quoted args", LauncherEngine.splitArgs("-Da=\"x y\" -Db=2").equals(List.of("-Da=x y", "-Db=2")));
            check("offline uuid deterministic", LauncherEngine.offlineUuid("Steve").equals(LauncherEngine.offlineUuid("Steve"))
                    && !LauncherEngine.offlineUuid("Steve").equals(LauncherEngine.offlineUuid("Alex")));
            check("required java for 1.21.4 = 21", LauncherEngine.requiredJavaMajor("1.21.4") == 21);
            check("required java for 1.20.1 = 17", LauncherEngine.requiredJavaMajor("1.20.1") == 17);
            check("required java for 1.16.5 = 8", LauncherEngine.requiredJavaMajor("1.16.5") == 8);
            check("subs strip unknowns", LauncherEngine.applySubs("${auth_player_name}/${nope}", Map.of("auth_player_name", "Steve")).equals("Steve/"));
            var s = ClamySettings.load();
            check("settings load defaults sane", s.accounts != null && !s.accounts.isEmpty() && s.ramMb >= 512);
            boolean hasInter = java.util.Arrays.asList(java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()).contains("Inter");
            check("bundled Inter font available (UI_FONT=" + ClamyApp.UI_FONT + ")", hasInter);
            // network soft checks
            try {
                LauncherEngine eng = new LauncherEngine();
                var mf = eng.fetchManifest();
                check("mojang manifest reachable (" + mf.versions().size() + " versions, latest=" + mf.latestRelease() + ")", !mf.versions().isEmpty());
                String games = eng.oneClientGameVersions().toString();
                System.out.println("INFO  OneClient modpack game versions: " + games);
                var asset = eng.latestOneClientAppAsset();
                System.out.println("INFO  Official OneClient asset for this OS: " + asset.name());
                String fl = eng.latestFabricLoader("1.21.1");
                String profile = eng.fetchFabricProfileJson("1.21.1", fl);
                check("fabric loader profile for 1.21.1 (" + fl + ")", profile.contains("KnotClient"));
            } catch (Exception e) {
                System.out.println("WARN  network checks skipped: " + e.getMessage());
            }
            System.out.println(failures == 0 ? "ALL CHECKS PASSED" : failures + " CHECK(S) FAILED");
            return failures == 0 ? 0 : 1;
        }
    }
}
