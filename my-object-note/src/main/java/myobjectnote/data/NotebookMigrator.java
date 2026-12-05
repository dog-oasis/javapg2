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
