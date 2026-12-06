package myobjectnote.data;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** TSVは読み取り専用で扱い、バックアップと全項目照合後にDBを採用する。 */
public final class NotebookMigrator {
    private NotebookMigrator() {}

    public static SqliteNotebookRepository open(Path directory) throws IOException {
        Path folder = directory.toAbsolutePath();
        Files.createDirectories(folder);
        // 同時起動による二重移行を防ぐ。ロックファイル自体は削除しない。
        try (FileChannel channel = FileChannel.open(folder.resolve("migration.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock;
            try { lock = channel.tryLock(); }
            catch (OverlappingFileLockException exception) { throw new IOException("別の移行処理が動作しています。", exception); }
            if (lock == null) throw new IOException("別の移行処理が動作しています。");
            try (FileLock acquired = lock) { return openLocked(folder); }
        }
    }

    private static SqliteNotebookRepository openLocked(Path directory) throws IOException {
        Path database = directory.resolve("notebook.db");
        if (Files.exists(database)) {
            upgradeBlocks(database);
            upgradeTrash(database);
            upgradeBlockTrash(database);
            upgradePlanner(database);
            SqliteNotebookRepository repository = new SqliteNotebookRepository(database);
            repository.load(); // 破損・未知のDBなら停止。TSVで上書きしない。
            return repository;
        }

        Path source = directory.resolve("notebook.tsv");
        NotebookData data = new NotebookData(new ArrayList<>(), new ArrayList<>());
        Map<String, String> metadata = new HashMap<>();
        byte[] original = null;
        Path backup = null;
        if (Files.exists(source)) {
            original = Files.readAllBytes(source);
            Path backups = directory.resolve("backups");
            Files.createDirectories(backups);
            backup = Files.createTempFile(backups, "notebook-" + Instant.now().toString().replace(':', '-') + "-", ".tsv");
            Files.write(backup, original);
            if (!Arrays.equals(original, Files.readAllBytes(backup))) throw new IOException("TSVバックアップの照合に失敗しました。");
            data = new FileNotebookRepository(backup).load();
            NotebookValidation.validate(data);
            metadata.put("migration_source_sha256", sha256(original));
            metadata.put("migration_completed_at", Instant.now().toString());
        }

        Path staging = Files.createTempFile(directory, "notebook-migration-", ".tmp");
        SqliteNotebookRepository temporary = new SqliteNotebookRepository(staging);
        // 失敗した一時DBは診断用に残す。既存TSVや既存DBを削除・上書きしない。
        temporary.initialize(data, metadata, original != null);
        NotebookValidation.requireSame(data, temporary.load());
        if (original != null && !Arrays.equals(original, Files.readAllBytes(source))) throw new IOException("移行中にTSVが変更されました。元アプリを終了してから再実行してください。");
        // REPLACE_EXISTINGを指定しない。途中でDBが現れた場合も上書きしない。
        Files.move(staging, database);
        SqliteNotebookRepository repository = new SqliteNotebookRepository(database);
        NotebookValidation.requireSame(data, repository.load());
        if (backup != null) System.out.println("TSVのバックアップとSQLiteへの移行が完了しました: " + backup);
        return repository;
    }

    private static void upgradePlanner(Path database) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE); config.enforceForeignKeys(true); config.setBusyTimeout(1500);
        config.setTransactionMode(org.sqlite.SQLiteConfig.TransactionMode.IMMEDIATE);
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties()); var sql = connection.createStatement()) {
            try (var rows = sql.executeQuery("PRAGMA user_version")) { if (!rows.next() || rows.getInt(1) != 4) return; }
            DatabaseSchema.check(connection, 4); DatabaseSchema.checkIntegrity(connection);
            long revision = checkedRevision(connection);
            NotebookData before = SqliteNotebookRepository.read(connection);
            NotebookValidation.validate(before);
            try (var rows = sql.executeQuery("SELECT value FROM app_meta WHERE key='initialized'")) {
                if (!rows.next() || !(rows.getString(1).equals("0") || rows.getString(1).equals("1"))
                        || (rows.getString(1).equals("0") && (!before.getPages().isEmpty() || !before.getNotes().isEmpty() || !before.getTrash().isEmpty())))
                    throw new IOException("DBの初期化状態が不正です。変更せず停止します。");
            }
            NotebookBackup.beforePlannerUpgrade(database.getParent());
            connection.setAutoCommit(false);
            try {
                DatabaseSchema.check(connection, 4);
                if (checkedRevision(connection) != revision) throw new IOException("バックアップ中にDBが変更されました。別のアプリを終了してから再起動してください。");
                DatabaseSchema.createPlanner(connection);
                sql.executeUpdate("PRAGMA user_version=5");
                NotebookValidation.requireSame(before, SqliteNotebookRepository.read(connection));
                DatabaseSchema.checkIntegrity(connection); connection.setAutoCommit(true);
            } catch (Exception exception) { try { sql.executeUpdate("ROLLBACK"); } catch (Exception rollback) { exception.addSuppressed(rollback); } throw exception; }
        } catch (java.sql.SQLException exception) { throw new IOException("チェックリストと背景色の保存準備に失敗しました。元データとバックアップを保持しています。空き容量や保存先を確認して再起動してください。", exception); }
    }

    private static void upgradeBlockTrash(Path database) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE); config.enforceForeignKeys(true); config.setBusyTimeout(1500);
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties()); var sql = connection.createStatement()) {
            try (var rows = sql.executeQuery("PRAGMA user_version")) { if (!rows.next() || rows.getInt(1) != 3) return; }
            DatabaseSchema.check(connection, 3); DatabaseSchema.checkIntegrity(connection);
            long revision = checkedRevision(connection);
            NotebookData existing = SqliteNotebookRepository.read(connection);
            NotebookValidation.validate(existing);
            try (var rows = sql.executeQuery("SELECT value FROM app_meta WHERE key='initialized'")) {
                if (!rows.next() || !(rows.getString(1).equals("0") || rows.getString(1).equals("1"))
                        || (rows.getString(1).equals("0") && (!existing.getPages().isEmpty() || !existing.getNotes().isEmpty() || !existing.getTrash().isEmpty())))
                    throw new IOException("DBの初期化状態が不正です。変更せず停止します。");
            }
            NotebookBackup.beforeBlockTrashUpgrade(database.getParent());
            connection.setAutoCommit(false);
            try {
                DatabaseSchema.check(connection, 3);
                if (checkedRevision(connection) != revision) throw new IOException("バックアップ中にDBが変更されました。別のアプリを終了してから再起動してください。");
                NotebookData before = SqliteNotebookRepository.read(connection);
                try (var update = connection.prepareStatement("UPDATE app_meta SET value=? WHERE key='revision'")) {
                    update.setString(1, Long.toString(checkedRevision(connection))); update.executeUpdate();
                }
                sql.executeUpdate("PRAGMA user_version=4");
                NotebookValidation.requireSame(before, SqliteNotebookRepository.read(connection));
                DatabaseSchema.checkIntegrity(connection); connection.commit();
            } catch (Exception exception) { connection.rollback(); throw exception; }
        } catch (java.sql.SQLException exception) { throw new IOException("個別項目のゴミ箱用DBへの更新に失敗しました。元データとバックアップを保持しています。", exception); }
    }

    private static void upgradeTrash(Path database) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE); config.enforceForeignKeys(true); config.setBusyTimeout(1500);
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties()); var sql = connection.createStatement()) {
            try (var rows = sql.executeQuery("PRAGMA user_version")) { if (!rows.next() || rows.getInt(1) != 2) return; }
            DatabaseSchema.check(connection, 2); DatabaseSchema.checkIntegrity(connection); checkedRevision(connection);
            NotebookData existing = SqliteNotebookRepository.read(connection, false);
            NotebookValidation.validate(existing);
            try (var rows = sql.executeQuery("SELECT value FROM app_meta WHERE key='initialized'")) {
                if (!rows.next() || !(rows.getString(1).equals("0") || rows.getString(1).equals("1"))
                        || (rows.getString(1).equals("0") && (!existing.getPages().isEmpty() || !existing.getNotes().isEmpty())))
                    throw new IOException("DBの初期化状態が不正です。変更せず停止します。");
            }
            NotebookBackup.beforeTrashUpgrade(database.getParent()); // 画像も含めて照合できた場合だけDBを変更する。
            connection.setAutoCommit(false);
            try {
                DatabaseSchema.check(connection, 2);
                NotebookData before = SqliteNotebookRepository.read(connection, false);
                DatabaseSchema.createTrash(connection);
                try (var update = connection.prepareStatement("UPDATE app_meta SET value=? WHERE key='revision'")) {
                    update.setString(1, Long.toString(checkedRevision(connection))); update.executeUpdate();
                }
                sql.executeUpdate("PRAGMA user_version=3");
                NotebookValidation.requireSame(before, SqliteNotebookRepository.read(connection));
                DatabaseSchema.checkIntegrity(connection); connection.commit();
            } catch (Exception exception) { connection.rollback(); throw exception; }
        } catch (java.sql.SQLException exception) { throw new IOException("ゴミ箱用DBへの更新に失敗しました。元データとバックアップを保持しています。", exception); }
    }

    /** v1は整合性検査とSQLite自身による一貫したバックアップ後、1トランザクションで拡張する。 */
    private static void upgradeBlocks(Path database) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(1500);
        try (java.sql.Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties());
             java.sql.Statement sql = connection.createStatement()) {
            int version;
            try (java.sql.ResultSet rows = sql.executeQuery("PRAGMA user_version")) { version = rows.getInt(1); }
            if (version != 1) return; // 現行・未知のDBの検査は通常のloadに任せる。
            try (java.sql.ResultSet rows = sql.executeQuery("PRAGMA application_id")) {
                if (rows.getInt(1) != 1297043028) throw new IOException("My Object NoteのDBではありません。");
            }
            DatabaseSchema.checkIntegrity(connection);
            try (java.sql.ResultSet rows = sql.executeQuery("SELECT value FROM app_meta WHERE key='initialized'")) {
                if (!rows.next() || !(rows.getString(1).equals("0") || rows.getString(1).equals("1"))) throw new IOException("DBの初期化状態が不正です。");
            }
            checkedRevision(connection);
            Path backups = database.getParent().resolve("backups");
            Files.createDirectories(backups);
            Path backup = backups.resolve("before-blocks-" + java.util.UUID.randomUUID() + ".db");
            sql.execute("VACUUM INTO '" + backup.toString().replace("'", "''") + "'");
            try (java.sql.Connection copy = java.sql.DriverManager.getConnection("jdbc:sqlite:" + backup, config.toProperties())) {
                DatabaseSchema.checkIntegrity(copy);
            }
            connection.setAutoCommit(false);
            try {
                try (java.sql.ResultSet rows = sql.executeQuery("PRAGMA user_version")) {
                    if (rows.getInt(1) != 1) throw new IOException("移行中にDBが更新されました。");
                }
                DatabaseSchema.createBlocks(connection);
                long nextRevision = checkedRevision(connection);
                try (java.sql.PreparedStatement update = connection.prepareStatement("UPDATE app_meta SET value=? WHERE key='revision'")) {
                    update.setString(1, Long.toString(nextRevision)); update.executeUpdate();
                }
                sql.executeUpdate("PRAGMA user_version = 2");
                DatabaseSchema.checkIntegrity(connection);
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        } catch (java.sql.SQLException exception) { throw new IOException("ブロック用DBへの更新に失敗しました。元データとバックアップを保持しています。", exception); }
    }

    private static long checkedRevision(java.sql.Connection connection) throws java.sql.SQLException, IOException {
        try (java.sql.Statement sql = connection.createStatement();
             java.sql.ResultSet rows = sql.executeQuery("SELECT value FROM app_meta WHERE key='revision'")) {
            if (!rows.next()) throw new IOException("DB更新番号がありません。");
            try {
                long revision = Long.parseLong(rows.getString(1));
                if (revision < 0) throw new NumberFormatException();
                return Math.addExact(revision, 1);
            } catch (NumberFormatException | ArithmeticException exception) { throw new IOException("DB更新番号が不正です。上書きせず停止します。", exception); }
        }
    }

    private static String sha256(byte[] bytes) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder result = new StringBuilder();
            for (byte part : hash) result.append(String.format("%02x", part & 255));
            return result.toString();
        } catch (NoSuchAlgorithmException exception) { throw new IOException(exception); }
    }

    /** サーバーを起動せず、移行と再読み込みだけを実行できる。 */
    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IllegalArgumentException("データフォルダを1つ指定してください。");
        NotebookData data = open(Path.of(args[0])).load();
        System.out.println("DB照合完了: pages=" + data.getPages().size() + ", notes=" + data.getNotes().size()
                + ", firstRun=" + data.isFirstRun());
    }
}
