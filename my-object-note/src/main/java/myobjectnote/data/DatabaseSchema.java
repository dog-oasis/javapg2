package myobjectnote.data;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** DBの構造を管理する。既存の不明なDBは作り直さない。 */
public final class DatabaseSchema {
    private static final int APPLICATION_ID = 1297043028; // My Object Note専用の識別値
    private DatabaseSchema() {}

    static void create(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE pages (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, "
                    + "parent_id TEXT REFERENCES pages(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED, "
                    + "list_order INTEGER NOT NULL CHECK(list_order >= 0))");
            sql.executeUpdate("CREATE TABLE notes (id TEXT PRIMARY KEY NOT NULL, "
                    + "page_id TEXT NOT NULL REFERENCES pages(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED, "
                    + "title TEXT NOT NULL, body TEXT NOT NULL, memo TEXT NOT NULL, reflection TEXT NOT NULL, "
                    + "updated_at INTEGER NOT NULL, list_order INTEGER NOT NULL CHECK(list_order >= 0))");
            sql.executeUpdate("CREATE INDEX pages_parent ON pages(parent_id)");
            sql.executeUpdate("CREATE INDEX notes_page ON notes(page_id)");
            sql.executeUpdate("CREATE TABLE app_meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)");
            sql.executeUpdate("INSERT INTO app_meta VALUES ('initialized', '0'), ('revision', '0')");
            sql.executeUpdate("PRAGMA application_id = " + APPLICATION_ID);
            createBlocks(connection);
            createTrash(connection);
            createPlanner(connection);
            sql.executeUpdate("PRAGMA user_version = 5");
        }
    }

    static void check(Connection connection) throws SQLException {
        check(connection, 5);
    }

    static void check(Connection connection, int version) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            try (ResultSet rows = sql.executeQuery("PRAGMA application_id")) {
                if (!rows.next() || rows.getInt(1) != APPLICATION_ID) throw new SQLException("My Object NoteのDBではありません。上書きせず停止します。");
            }
            try (ResultSet rows = sql.executeQuery("PRAGMA user_version")) {
                if (!rows.next() || rows.getInt(1) != version) throw new SQLException("未対応のDBバージョンです。");
            }
        }
    }

    static void createTrash(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE trash_entries(id TEXT PRIMARY KEY NOT NULL, deleted_at INTEGER NOT NULL CHECK(deleted_at >= 0), payload BLOB NOT NULL)");
            sql.executeUpdate("CREATE TABLE trash_attachment_refs(entry_id TEXT NOT NULL REFERENCES trash_entries(id) ON DELETE CASCADE, "
                    + "attachment_id TEXT NOT NULL REFERENCES attachments(id), PRIMARY KEY(entry_id,attachment_id))");
            sql.executeUpdate("CREATE INDEX trash_expiry ON trash_entries(deleted_at)");
        }
    }

    static void createBlocks(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            sql.executeUpdate("ALTER TABLE notes ADD COLUMN blocks_initialized INTEGER NOT NULL DEFAULT 0 CHECK(blocks_initialized IN (0,1))");
            sql.executeUpdate("CREATE TABLE attachments (id TEXT PRIMARY KEY NOT NULL, original_name TEXT NOT NULL, "
                    + "stored_name TEXT UNIQUE NOT NULL, media_type TEXT NOT NULL, byte_size INTEGER NOT NULL CHECK(byte_size > 0), "
                    + "sha256 TEXT NOT NULL, created_at INTEGER NOT NULL)");
            sql.executeUpdate("CREATE TABLE note_blocks (note_id TEXT NOT NULL REFERENCES notes(id) ON DELETE CASCADE, "
                    + "id TEXT NOT NULL, type TEXT NOT NULL, heading TEXT NOT NULL, content TEXT NOT NULL, "
                    + "attachment_id TEXT REFERENCES attachments(id), list_order INTEGER NOT NULL CHECK(list_order >= 0), "
                    + "PRIMARY KEY(note_id,id))");
            sql.executeUpdate("CREATE INDEX blocks_note ON note_blocks(note_id,list_order)");
        }
    }

    static void createPlanner(Connection connection) throws SQLException {
        boolean hasColor = false;
        try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("PRAGMA table_info(note_blocks)")) {
            while (rows.next()) if (rows.getString("name").equals("background")) hasColor = true;
        }
        try (Statement sql = connection.createStatement()) {
            if (!hasColor) sql.executeUpdate("ALTER TABLE note_blocks ADD COLUMN background TEXT NOT NULL DEFAULT ''");
            sql.executeUpdate("CREATE TABLE IF NOT EXISTS home_tasks_state (id INTEGER PRIMARY KEY CHECK(id=1), tasks TEXT NOT NULL, routines TEXT NOT NULL, routine_date TEXT NOT NULL, version INTEGER NOT NULL CHECK(version>=0))");
        }
    }

    static void checkIntegrity(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            try (ResultSet rows = sql.executeQuery("PRAGMA integrity_check")) {
                if (!rows.next() || !"ok".equals(rows.getString(1)) || rows.next()) throw new SQLException("DBの整合性検査に失敗しました。");
            }
            try (ResultSet rows = sql.executeQuery("PRAGMA foreign_key_check")) {
                if (rows.next()) throw new SQLException("存在しないページへの参照があります。");
            }
        }
    }
}
