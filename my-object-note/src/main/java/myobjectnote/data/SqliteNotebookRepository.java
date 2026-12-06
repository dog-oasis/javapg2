package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.NoteBlock;
import myobjectnote.model.TrashEntry;
import myobjectnote.model.Page;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SQLによるCRUD。save全体を1回のトランザクションとして確定する。 */
public final class SqliteNotebookRepository implements NotebookRepository {
    private final Path file;
    private Long expectedRevision;

    public SqliteNotebookRepository(Path file) { this.file = file.toAbsolutePath(); }

    private Connection connect() throws SQLException {
        SQLiteConfig config = new SQLiteConfig();
        // 間違ったパスや削除済みのDBを空のDBとして自動生成しない。
        config.resetOpenMode(SQLiteOpenMode.CREATE);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(1500);
        config.setSynchronous(SQLiteConfig.SynchronousMode.FULL);
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        return DriverManager.getConnection("jdbc:sqlite:" + file, config.toProperties());
    }

    @FunctionalInterface
    private interface Work<T> { T run(Connection connection) throws SQLException, IOException; }

    private <T> T transaction(Work<T> work) throws IOException {
        Connection connection = null;
        boolean committed = false;
        Throwable failure = null;
        try {
            connection = connect();
            connection.setAutoCommit(false);
            T result = work.run(connection);
            // このXerial版のcommit()は直後に次のBEGINも行う。
            // 今回は1接続1処理なので、自動コミットへ戻して現在の処理だけを確定する。
            connection.setAutoCommit(true);
            committed = true;
            return result;
        } catch (SQLException | IOException | RuntimeException exception) {
            failure = exception;
            if (connection != null) {
                // COMMIT失敗後はJDBC側のautoCommit値が変わる場合があるためSQLで取り消す。
                try (Statement rollback = connection.createStatement()) { rollback.executeUpdate("ROLLBACK"); }
                catch (SQLException rollback) { exception.addSuppressed(rollback); }
            }
            if (exception instanceof IOException) throw (IOException) exception;
            throw new IOException("SQLiteの読み書きに失敗しました。変更は確定していません。", exception);
        } finally {
            if (connection != null) {
                try { connection.close(); } catch (SQLException close) {
                    if (failure != null) failure.addSuppressed(close);
                    // commit後のcloseエラーを保存失敗と誤認してメモリの反映を止めない。
                    else if (committed) System.err.println("DB保存は完了しましたが、接続終了時にエラーがありました: " + close.getMessage());
                }
            }
        }
    }

    @Override
    public synchronized NotebookData load() throws IOException {
        long[] revision = new long[1];
        NotebookData data = transaction(connection -> {
            DatabaseSchema.check(connection);
            AttachmentRetirement.recover(connection, file.getParent());
            DatabaseSchema.checkIntegrity(connection);
            NotebookData loaded = read(connection);
            NotebookValidation.validate(loaded);
            String initialized = meta(connection, "initialized");
            if (!initialized.equals("0") && !initialized.equals("1")) throw new SQLException("初期化状態が不正です。");
            if (initialized.equals("0") && (!loaded.getPages().isEmpty() || !loaded.getNotes().isEmpty() || !loaded.getTrash().isEmpty())) throw new SQLException("未初期化DBにデータがあります。");
            revision[0] = revision(connection);
            return new NotebookData(loaded.getPages(), loaded.getNotes(), loaded.getTrash(), initialized.equals("0"));
        });
        expectedRevision = revision[0];
        return data;
    }

    @Override
    public synchronized void save(NotebookData data) throws IOException {
        NotebookValidation.validate(data);
        if (expectedRevision == null) throw new IOException("保存前にDBを読み込んでください。");
        AttachmentRetirement retirement = new AttachmentRetirement(file.getParent());
        long nextRevision;
        try {
        nextRevision = transaction(connection -> {
            DatabaseSchema.check(connection);
            long currentRevision = revision(connection);
            if (currentRevision != expectedRevision) throw new IOException("別の起動中のアプリがDBを更新しました。再起動してからやり直してください。");
            NotebookData before = read(connection);
            writeChanges(connection, before, data);
            Set<String> candidates = attachmentIds(before.getTrash());
            candidates.removeAll(attachmentIds(data.getTrash()));
            retirement.stage(connection, candidates);
            putMeta(connection, "initialized", "1");
            putMeta(connection, "revision", Long.toString(Math.addExact(currentRevision, 1)));
            NotebookValidation.requireSame(data, read(connection));
            DatabaseSchema.checkIntegrity(connection);
            return currentRevision + 1;
        });
        } catch (IOException exception) {
            try { retirement.rollback(); } catch (IOException rollback) { exception.addSuppressed(rollback); }
            throw exception;
        }
        expectedRevision = nextRevision;
        retirement.finish();
    }

    /** 移行用の新規一時ファイルだけに構造を作る。既存DBには呼ばない。 */
    void initialize(NotebookData data, Map<String, String> metadata, boolean initialized) throws IOException {
        NotebookValidation.validate(data);
        transaction(connection -> {
            try (Statement sql = connection.createStatement()) {
                sql.execute("PRAGMA journal_mode = DELETE");
            }
            DatabaseSchema.create(connection);
            writeChanges(connection, new NotebookData(new ArrayList<>(), new ArrayList<>()), data);
            for (Map.Entry<String, String> entry : metadata.entrySet()) putMeta(connection, entry.getKey(), entry.getValue());
            putMeta(connection, "initialized", initialized ? "1" : "0");
            NotebookValidation.requireSame(data, read(connection));
            DatabaseSchema.checkIntegrity(connection);
            return null;
        });
    }

    static NotebookData read(Connection connection) throws SQLException, IOException { return read(connection, true); }

    static NotebookData read(Connection connection, boolean includeTrash) throws SQLException, IOException {
        List<Page> pages = new ArrayList<>();
        List<Note> notes = new ArrayList<>();
        Map<String, List<NoteBlock>> blocks = new HashMap<>();
        int version;
        try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("PRAGMA user_version")) { version = rows.getInt(1); }
        try (Statement sql = connection.createStatement()) {
            try (ResultSet rows = sql.executeQuery("SELECT note_id,id,type,heading,content,attachment_id," + (version >= 5 ? "background" : "''") + " FROM note_blocks ORDER BY list_order,id")) {
                while (rows.next()) blocks.computeIfAbsent(rows.getString(1), key -> new ArrayList<>()).add(
                        new NoteBlock(rows.getString(2), rows.getString(3), rows.getString(4), rows.getString(5), rows.getString(6), rows.getString(7)));
            }
            try (ResultSet rows = sql.executeQuery("SELECT id, name, parent_id FROM pages ORDER BY list_order, id")) {
                while (rows.next()) pages.add(new Page(rows.getString(1), rows.getString(2), rows.getString(3)));
            }
            try (ResultSet rows = sql.executeQuery("SELECT id, page_id, title, body, memo, reflection, updated_at, blocks_initialized FROM notes ORDER BY list_order, id")) {
                while (rows.next()) notes.add(new Note(rows.getString(1), rows.getString(2), rows.getString(3),
                        rows.getString(4), rows.getString(5), rows.getString(6), rows.getLong(7), blocks.getOrDefault(rows.getString(1), new ArrayList<>()), rows.getBoolean(8)));
            }
        }
        List<TrashEntry> trash = new ArrayList<>();
        if (includeTrash) try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("SELECT id,deleted_at,payload FROM trash_entries ORDER BY rowid")) {
            while (rows.next()) {
                TrashEntry entry = TrashCodec.decode(rows.getBytes(3));
                if (!entry.getId().equals(rows.getString(1)) || entry.getDeletedAt() != rows.getLong(2)) throw new IOException("ゴミ箱の管理情報が一致しません。");
                trash.add(entry);
            }
        }
        if (includeTrash) try (PreparedStatement sql = connection.prepareStatement("SELECT attachment_id FROM trash_attachment_refs WHERE entry_id=?")) {
            for (TrashEntry entry : trash) {
                Set<String> actual = new HashSet<>(); sql.setString(1, entry.getId());
                try (ResultSet rows = sql.executeQuery()) { while (rows.next()) actual.add(rows.getString(1)); }
                if (!actual.equals(attachmentIds(java.util.List.of(entry)))) throw new IOException("ゴミ箱の添付情報が一致しません。削除せず停止します。");
            }
        }
        return new NotebookData(pages, notes, trash, false);
    }

    private static void writeChanges(Connection connection, NotebookData before, NotebookData after) throws SQLException, IOException {
        Map<String, TrashEntry> oldTrash = new HashMap<>();
        for (TrashEntry entry : before.getTrash()) oldTrash.put(entry.getId(), entry);
        Set<String> remainingTrash = new HashSet<>();
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO trash_entries(id,deleted_at,payload) VALUES (?,?,?) ON CONFLICT(id) DO UPDATE SET deleted_at=excluded.deleted_at,payload=excluded.payload");
             PreparedStatement clear = connection.prepareStatement("DELETE FROM trash_attachment_refs WHERE entry_id=?");
             PreparedStatement reference = connection.prepareStatement("INSERT INTO trash_attachment_refs VALUES (?,?)");
             PreparedStatement delete = connection.prepareStatement("DELETE FROM trash_entries WHERE id=?")) {
            for (TrashEntry entry : after.getTrash()) {
                remainingTrash.add(entry.getId());
                byte[] payload = TrashCodec.encode(entry);
                if (oldTrash.containsKey(entry.getId()) && java.util.Arrays.equals(payload, TrashCodec.encode(oldTrash.get(entry.getId())))) continue;
                insert.setString(1, entry.getId()); insert.setLong(2, entry.getDeletedAt()); insert.setBytes(3, payload); insert.executeUpdate();
                clear.setString(1, entry.getId()); clear.executeUpdate();
                for (String id : attachmentIds(java.util.List.of(entry))) {
                    reference.setString(1, entry.getId()); reference.setString(2, id); reference.executeUpdate();
                }
            }
            for (TrashEntry entry : before.getTrash()) if (!remainingTrash.contains(entry.getId())) { delete.setString(1, entry.getId()); delete.executeUpdate(); }
        }
        Map<String, List<String>> old = new HashMap<>();
        List<List<String>> beforeValues = NotebookValidation.values(before);
        for (int i = 0; i < beforeValues.size(); i++) {
            List<String> row = new ArrayList<>(beforeValues.get(i));
            row.add(Integer.toString(i));
            old.put(row.get(0) + row.get(1), row);
        }
        List<List<String>> values = NotebookValidation.values(after);
        Set<String> pageIds = new HashSet<>();
        Set<String> noteIds = new HashSet<>();
        try (PreparedStatement insertPage = connection.prepareStatement("INSERT INTO pages (name,parent_id,list_order,id) VALUES (?,?,?,?)");
             PreparedStatement updatePage = connection.prepareStatement("UPDATE pages SET name=?,parent_id=?,list_order=? WHERE id=?");
             PreparedStatement insertNote = connection.prepareStatement("INSERT INTO notes (page_id,title,body,memo,reflection,updated_at,list_order,id) VALUES (?,?,?,?,?,?,?,?)");
             PreparedStatement updateNote = connection.prepareStatement("UPDATE notes SET page_id=?,title=?,body=?,memo=?,reflection=?,updated_at=?,list_order=? WHERE id=?")) {
            for (int i = 0; i < values.size(); i++) {
                List<String> row = new ArrayList<>(values.get(i));
                row.add(Integer.toString(i));
                String key = row.get(0) + row.get(1);
                boolean exists = old.containsKey(key);
                if (row.get(0).equals("P")) pageIds.add(row.get(1)); else noteIds.add(row.get(1));
                if (row.equals(old.get(key))) continue;
                if (row.get(0).equals("P")) {
                    PreparedStatement sql = exists ? updatePage : insertPage;
                    sql.setString(1, row.get(2));
                    sql.setString(2, row.get(3));
                    sql.setInt(3, i);
                    sql.setString(4, row.get(1));
                    sql.executeUpdate();
                } else {
                    PreparedStatement sql = exists ? updateNote : insertNote;
                    for (int field = 1; field <= 5; field++) sql.setString(field, row.get(field + 1));
                    sql.setLong(6, Long.parseLong(row.get(7)));
                    sql.setInt(7, i);
                    sql.setString(8, row.get(1));
                    sql.executeUpdate();
                }
            }
        }
        // ブロックは変更されたノートだけ置き換え、本文と同じトランザクションで確定する。
        Map<String, Note> oldNotes = new HashMap<>();
        for (Note note : before.getNotes()) oldNotes.put(note.getId(), note);
        try (PreparedStatement marker = connection.prepareStatement("UPDATE notes SET blocks_initialized=? WHERE id=?");
             PreparedStatement delete = connection.prepareStatement("DELETE FROM note_blocks WHERE note_id=?");
             PreparedStatement insert = connection.prepareStatement("INSERT INTO note_blocks(note_id,id,type,heading,content,attachment_id,list_order,background) VALUES (?,?,?,?,?,?,?,?)")) {
            for (Note note : after.getNotes()) {
                Note previous = oldNotes.get(note.getId());
                if (previous != null && NotebookValidation.blockValues(new NotebookData(new ArrayList<>(), java.util.List.of(previous))).equals(
                        NotebookValidation.blockValues(new NotebookData(new ArrayList<>(), java.util.List.of(note))))) continue;
                delete.setString(1, note.getId()); delete.executeUpdate();
                marker.setBoolean(1, note.hasBlocks()); marker.setString(2, note.getId()); marker.executeUpdate();
                int order = 0;
                for (NoteBlock block : note.getBlocks()) {
                    insert.setString(1, note.getId()); insert.setString(2, block.getId()); insert.setString(3, block.getType());
                    insert.setString(4, block.getHeading()); insert.setString(5, block.getContent()); insert.setString(6, block.getAttachmentId());
                    insert.setInt(7, order++); insert.setString(8, block.getBackground()); insert.executeUpdate();
                }
            }
        }
        // 移動・更新を先に済ませてから削除する。REPLACEや全件削除はしない。
        try (PreparedStatement sql = connection.prepareStatement("DELETE FROM notes WHERE id=?")) {
            for (Note note : before.getNotes()) if (!noteIds.contains(note.getId())) {
                sql.setString(1, note.getId()); sql.executeUpdate();
            }
        }
        try (PreparedStatement sql = connection.prepareStatement("DELETE FROM pages WHERE id=?")) {
            for (Page page : before.getPages()) if (!pageIds.contains(page.getId())) {
                sql.setString(1, page.getId()); sql.executeUpdate();
            }
        }
    }

    public static Set<String> attachmentIds(List<TrashEntry> entries) {
        Set<String> result = new HashSet<>();
        for (TrashEntry entry : entries) for (Note note : entry.getNotes()) for (NoteBlock block : note.getBlocks())
            if (block.getAttachmentId() != null) result.add(block.getAttachmentId());
        return result;
    }

    private static long revision(Connection connection) throws SQLException {
        try {
            long value = Long.parseLong(meta(connection, "revision"));
            if (value < 0) throw new NumberFormatException();
            return value;
        } catch (NumberFormatException exception) { throw new SQLException("DB更新番号が不正です。", exception); }
    }

    private static String meta(Connection connection, String key) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement("SELECT value FROM app_meta WHERE key=?")) {
            sql.setString(1, key);
            try (ResultSet rows = sql.executeQuery()) {
                if (!rows.next()) throw new SQLException("DB管理情報が欠落しています: " + key);
                return rows.getString(1);
            }
        }
    }

    private static void putMeta(Connection connection, String key, String value) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement("INSERT INTO app_meta(key,value) VALUES (?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            sql.setString(1, key); sql.setString(2, value); sql.executeUpdate();
        }
    }
}
