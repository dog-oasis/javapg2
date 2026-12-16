package myobjectnote.data;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

/** Appearance keys share the existing SQLite metadata table, independently of note revisions. */
public final class AppearanceStore {
    private final Path database;
    public AppearanceStore(Path database) { this.database = database.toAbsolutePath(); }
    public static final class State {
        public final String theme, accent, secondary, support, background, mode, font, image, icons;
        public final long version;
        public State(String accent, String mode, String font, String image, String icons, long version) {
            this("custom", accent, "#806047", "#D8BDA1", "#F4F0EA", mode, font, image, icons, version);
        }
        public State(String theme, String accent, String secondary, String support, String background,
                     String mode, String font, String image, String icons, long version) {
            this.theme = theme; this.accent = accent; this.secondary = secondary; this.support = support;
            this.background = background; this.mode = mode; this.font = font; this.image = image;
            this.icons = icons; this.version = version;
        }
    }
    public static final class Conflict extends IOException {
        public Conflict() { super("別の画面で設定が変更されています。選んだ内容は残しています。一度キャンセルして最新の設定を確認し、もう一度選んでください。"); }
    }
    public static State defaults() { return new State("mocha-brown", "#4d392e", "#806047", "#d8bda1", "#f4f0ea", "light", "standard", "desk", "", 0); }
    public static void validate(State state) {
        if (state.theme == null || !(state.theme.equals("custom") || List.of(
                    "modern-navy", "mocha-brown", "urban-black", "forest-green", "greige", "charcoal",
                    "salmon-pink", "champagne-beige", "rose-beige", "lavender-mist", "ice-blue", "sage",
                    "ruby-red", "royal-blue", "amethyst", "emerald", "sunflower", "coral-orange", "berry-pink", "pearl-white",
                    "monthly-new-year", "monthly-valentine", "monthly-mimosa", "monthly-sakura", "monthly-fresh-green", "monthly-hydrangea",
                    "monthly-star-festival", "monthly-summer-ocean", "monthly-moonlight", "monthly-halloween", "monthly-autumn-leaves", "monthly-christmas",
                    "chocolate-orange", "blue-orange", "navy-champagne", "olive-mustard", "bordeaux-rose", "black-copper",
                    "teal-coral", "lavender-navy", "charcoal-terracotta", "forest-cream").contains(state.theme))
                || !isColor(state.accent) || !isColor(state.secondary) || !isColor(state.support) || !isColor(state.background)
                || state.mode == null || state.font == null || !List.of("light", "dark", "system").contains(state.mode)
                || !List.of("standard", "large", "xlarge").contains(state.font) || state.image == null || state.icons == null || state.icons.length() > 500_000
                || state.version < 0 || !(List.of("none", "nature", "flowers", "city", "desk").contains(state.image) || state.image.matches("attachment:[0-9a-f-]{36}")))
            throw new IllegalArgumentException("設定を保存できません。配色テーマ・色・文字サイズを確認して、もう一度保存してください。");
        Set<String> ids = new HashSet<>();
        if (!state.icons.isEmpty()) for (String line : state.icons.split("\n", -1)) {
            String[] parts = line.split("\t", -1);
            if (parts.length != 2 || !List.of("folder", "work", "book", "calendar", "check", "code", "chart", "star", "leaf", "heart", "none").contains(parts[1])) throw invalidIcons();
            try {
                byte[] bytes = Base64.getDecoder().decode(parts[0]); String id = new String(bytes, StandardCharsets.UTF_8);
                if (id.isEmpty() || id.length() > 1000 || !Arrays.equals(bytes, id.getBytes(StandardCharsets.UTF_8)) || !ids.add(id)) throw invalidIcons();
            } catch (IllegalArgumentException exception) { throw invalidIcons(); }
        }
    }
    private static boolean isColor(String value) { return value != null && value.matches("#[0-9a-fA-F]{6}"); }
    private static IllegalArgumentException invalidIcons() { return new IllegalArgumentException("ページのアイコンを確認できません。選び直してから保存してください。"); }
    @FunctionalInterface private interface Work { State run(Connection connection) throws SQLException, IOException; }
    private State transaction(Work work) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE); config.setBusyTimeout(1500);
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.FULL);
        config.setTransactionMode(org.sqlite.SQLiteConfig.TransactionMode.IMMEDIATE);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties())) {
            connection.setAutoCommit(false);
            try {
                DatabaseSchema.check(connection); State result = work.run(connection); connection.setAutoCommit(true); return result;
            } catch (SQLException | IOException | RuntimeException exception) {
                try (Statement sql = connection.createStatement()) { sql.executeUpdate("ROLLBACK"); } catch (SQLException rollback) { exception.addSuppressed(rollback); }
                throw exception;
            }
        } catch (SQLException exception) { throw new IOException("設定を保存できませんでした。空き容量と保存先を確認して、もう一度保存してください。", exception); }
    }
    private State read(Connection connection) throws SQLException, IOException {
        Map<String, String> values = new HashMap<>();
        try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("SELECT key,value FROM app_meta WHERE key LIKE 'appearance.%'")) {
            while (rows.next()) values.put(rows.getString(1).substring(11), rows.getString(2));
        }
        State initial = defaults();
        try {
            String legacyAccent = values.get("accent");
            boolean hasTheme = values.containsKey("theme");
            State state = new State(values.getOrDefault("theme", legacyAccent == null ? initial.theme : "custom"),
                    values.getOrDefault("accent", initial.accent), values.getOrDefault("secondary", hasTheme ? initial.secondary : "#806047"),
                    values.getOrDefault("support", hasTheme ? initial.support : "#D8BDA1"), values.getOrDefault("background", hasTheme ? initial.background : "#F4F0EA"),
                    values.getOrDefault("mode", initial.mode), values.getOrDefault("font", initial.font),
                    values.getOrDefault("image", initial.image), values.getOrDefault("icons", initial.icons), Long.parseLong(values.getOrDefault("version", "0")));
            validate(state); return state;
        } catch (RuntimeException exception) { throw new IOException("保存した設定を読み込めません。元の設定は残しています。バックアップを確認してください。", exception); }
    }
    public synchronized State read() throws IOException { return transaction(this::read); }
    public synchronized State save(State proposed) throws IOException {
        validate(proposed);
        return transaction(connection -> {
            State current = read(connection);
            boolean same = current.theme.equals(proposed.theme) && current.accent.equalsIgnoreCase(proposed.accent)
                    && current.secondary.equalsIgnoreCase(proposed.secondary) && current.support.equalsIgnoreCase(proposed.support)
                    && current.background.equalsIgnoreCase(proposed.background) && current.mode.equals(proposed.mode) && current.font.equals(proposed.font)
                    && current.image.equals(proposed.image) && current.icons.equals(proposed.icons);
            if (current.version != proposed.version) { if (same) return current; throw new Conflict(); }
            if (!proposed.image.equals(current.image) && proposed.image.startsWith("attachment:")) {
                var files = new AttachmentStore(database.getParent()); var file = files.find(proposed.image.substring(11));
                if (file == null || !file.mediaType.startsWith("image/")) throw new IllegalArgumentException("選択した設定データを確認できません。設定を開き直してください。");
                files.read(file);
            }
            State result = new State(proposed.theme, proposed.accent.toLowerCase(Locale.ROOT), proposed.secondary.toLowerCase(Locale.ROOT),
                    proposed.support.toLowerCase(Locale.ROOT), proposed.background.toLowerCase(Locale.ROOT), proposed.mode, proposed.font,
                    proposed.image, proposed.icons, Math.addExact(current.version, 1));
            String[] keys = {"theme", "accent", "secondary", "support", "background", "mode", "font", "image", "icons", "version"};
            String[] values = {result.theme, result.accent, result.secondary, result.support, result.background, result.mode, result.font, result.image, result.icons, Long.toString(result.version)};
            try (PreparedStatement sql = connection.prepareStatement("INSERT INTO app_meta(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
                for (int i = 0; i < keys.length; i++) { sql.setString(1, "appearance." + keys[i]); sql.setString(2, values[i]); sql.executeUpdate(); }
            }
            return result;
        });
    }
}
