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
        public final String accent, mode, font, image, icons;
        public final long version;
        public State(String accent, String mode, String font, String image, String icons, long version) {
            this.accent = accent; this.mode = mode; this.font = font; this.image = image; this.icons = icons; this.version = version;
        }
    }
    public static final class Conflict extends IOException {
        public Conflict() { super("別の画面で設定が変更されています。選んだ内容は残しています。一度キャンセルして最新の設定を確認し、もう一度選んでください。"); }
    }
    public static State defaults() { return new State("#49382b", "light", "standard", "desk", "", 0); }
    public static void validate(State state) {
        if (state.accent == null || !state.accent.matches("#[0-9a-fA-F]{6}") || state.mode == null || state.font == null || !List.of("light", "dark", "system").contains(state.mode)
                || !List.of("standard", "large", "xlarge").contains(state.font) || state.image == null || state.icons == null || state.icons.length() > 500_000
                || state.version < 0 || !(List.of("none", "nature", "flowers", "city", "desk").contains(state.image) || state.image.matches("attachment:[0-9a-f-]{36}")))
            throw new IllegalArgumentException("設定を保存できません。色・文字サイズ・ホーム画像を選び直してください。選んだ内容は残しています。");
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
            State state = new State(values.getOrDefault("accent", initial.accent), values.getOrDefault("mode", initial.mode), values.getOrDefault("font", initial.font),
                    values.getOrDefault("image", initial.image), values.getOrDefault("icons", initial.icons), Long.parseLong(values.getOrDefault("version", "0")));
            validate(state); return state;
        } catch (RuntimeException exception) { throw new IOException("保存した設定を読み込めません。元の設定は残しています。バックアップを確認してください。", exception); }
    }
    public synchronized State read() throws IOException { return transaction(this::read); }
    public synchronized State save(State proposed) throws IOException {
        validate(proposed);
        return transaction(connection -> {
            State current = read(connection);
            boolean same = current.accent.equalsIgnoreCase(proposed.accent) && current.mode.equals(proposed.mode) && current.font.equals(proposed.font)
                    && current.image.equals(proposed.image) && current.icons.equals(proposed.icons);
            if (current.version != proposed.version) { if (same) return current; throw new Conflict(); }
            if (proposed.image.startsWith("attachment:")) {
                var files = new AttachmentStore(database.getParent()); var file = files.find(proposed.image.substring(11));
                if (file == null || !file.mediaType.startsWith("image/")) throw new IllegalArgumentException("ホーム画像が見つかりません。もう一度画像を選んでください。");
                files.read(file);
            }
            State result = new State(proposed.accent.toLowerCase(Locale.ROOT), proposed.mode, proposed.font, proposed.image, proposed.icons, Math.addExact(current.version, 1));
            String[] keys = {"accent", "mode", "font", "image", "icons", "version"};
            String[] values = {result.accent, result.mode, result.font, result.image, result.icons, Long.toString(result.version)};
            try (PreparedStatement sql = connection.prepareStatement("INSERT INTO app_meta(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
                for (int i = 0; i < keys.length; i++) { sql.setString(1, "appearance." + keys[i]); sql.setString(2, values[i]); sql.executeUpdate(); }
            }
            return result;
        });
    }
}
