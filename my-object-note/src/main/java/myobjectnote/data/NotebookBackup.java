package myobjectnote.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/** SQLiteの一貫したスナップショットと、そこで参照する全画像をまとめて保存する。 */
public final class NotebookBackup {
    private NotebookBackup() {}

    public static Path create(Path directory) throws IOException {
        return create(directory, 5);
    }

    static Path beforePlannerUpgrade(Path directory) throws IOException { return create(directory, 4); }

    static Path beforeBlockTrashUpgrade(Path directory) throws IOException { return create(directory, 3); }

    static Path beforeTrashUpgrade(Path directory) throws IOException { return create(directory, 2); }

    private static Path create(Path directory, int version) throws IOException {
        Path source = directory.toAbsolutePath();
        Path database = source.resolve("notebook.db");
        if (!Files.isRegularFile(database)) throw new IOException("バックアップするDBがありません。");
        Path backups = source.resolve("backups");
        Files.createDirectories(backups);
        Path staging = Files.createTempDirectory(backups, "snapshot-");
        Path copy = staging.resolve("notebook.db");
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE);
        config.setBusyTimeout(1500);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties());
             var sql = connection.createStatement()) {
            DatabaseSchema.check(connection, version);
            DatabaseSchema.checkIntegrity(connection);
            sql.execute("VACUUM INTO '" + copy.toString().replace("'", "''") + "'");
        } catch (SQLException exception) { throw new IOException("DBをバックアップできませんでした。元データは変更していません。", exception); }
        AttachmentStore originals = new AttachmentStore(source);
        Files.createDirectories(staging.resolve("attachments"));
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + copy, config.toProperties());
             var sql = connection.createStatement();
             var rows = sql.executeQuery("SELECT id,original_name,media_type,stored_name,byte_size,sha256 FROM attachments")) {
            while (rows.next()) {
                var attachment = new AttachmentStore.Attachment(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4), rows.getLong(5), rows.getString(6));
                byte[] bytes = originals.read(attachment);
                Path target = staging.resolve("attachments").resolve(attachment.storedName);
                Files.write(target, bytes);
                if (!attachment.sha256.equals(AttachmentStore.hash(Files.readAllBytes(target)))) throw new IOException("画像バックアップの照合に失敗しました。");
            }
        } catch (SQLException exception) { throw new IOException("画像のバックアップに失敗しました。元データは変更していません。", exception); }
        // 完了印は全画像・DBの再読み込みを検証してから作る。失敗したフォルダには作らない。
        if (version == 5) { new SqliteNotebookRepository(copy).load(); new HomeTaskStore(copy).read(); new AppearanceStore(copy).read(); }
        else try (var connection = DriverManager.getConnection("jdbc:sqlite:" + copy, config.toProperties())) {
            DatabaseSchema.check(connection, version); DatabaseSchema.checkIntegrity(connection);
            NotebookValidation.validate(SqliteNotebookRepository.read(connection, version >= 3));
        } catch (SQLException exception) { throw new IOException("バックアップの照合に失敗しました。", exception); }
        Files.writeString(staging.resolve("COMPLETE.txt"), "My Object Note backup: notebook.db + attachments/\n"
                + "schema_version=" + version + "\ncreated_at=" + java.time.Instant.now() + "\npurpose=" + (version == 2 ? "before-trash-upgrade" : version == 3 ? "before-block-trash-upgrade" : version == 4 ? "before-planner-upgrade" : "manual") + "\n");
        Path completed = backups.resolve("complete-" + UUID.randomUUID());
        Files.move(staging, completed, StandardCopyOption.ATOMIC_MOVE);
        return completed;
    }
}
