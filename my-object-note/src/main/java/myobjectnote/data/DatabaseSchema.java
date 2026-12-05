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
            sql.executeUpdate("PRAGMA user_version = 1");
        }
    }

    static void check(Connection connection) throws SQLException {
        try (Statement sql = connection.createStatement()) {
            try (ResultSet rows = sql.executeQuery("PRAGMA application_id")) {
                if (!rows.next() || rows.getInt(1) != APPLICATION_ID) throw new SQLException("My Object NoteのDBではありません。上書きせず停止します。");
            }
            try (ResultSet rows = sql.executeQuery("PRAGMA user_version")) {
                if (!rows.next() || rows.getInt(1) != 1) throw new SQLException("未対応のDBバージョンです。");
            }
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
