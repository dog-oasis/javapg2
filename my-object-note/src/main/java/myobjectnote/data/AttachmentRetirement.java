package myobjectnote.data;

import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** 削除対象を一時退避し、SQL失敗時は戻す。中断時もDBの参照有無を見て起動時に回復する。 */
final class AttachmentRetirement {
    private final Path files;
    private Path batch;
    private final List<String> moved = new ArrayList<>();

    AttachmentRetirement(Path directory) { files = directory.resolve("attachments"); }

    void stage(Connection connection, Set<String> candidates) throws IOException, SQLException {
        if (candidates.isEmpty()) return;
        if (Files.isSymbolicLink(files)) throw new IOException("画像フォルダがリンクのため削除を中止しました。");
        for (String id : candidates) {
            String name;
            try (PreparedStatement sql = connection.prepareStatement("SELECT stored_name FROM attachments WHERE id=? "
                    + "AND NOT EXISTS(SELECT 1 FROM note_blocks WHERE attachment_id=?) "
                    + "AND NOT EXISTS(SELECT 1 FROM trash_attachment_refs WHERE attachment_id=?) "
                    + "AND NOT EXISTS(SELECT 1 FROM app_meta WHERE key='appearance.image' AND value='attachment:' || ?)")) {
                sql.setString(1, id); sql.setString(2, id); sql.setString(3, id); sql.setString(4, id);
                try (ResultSet rows = sql.executeQuery()) { if (!rows.next()) continue; name = rows.getString(1); }
            }
            checkName(name);
            Path original = files.resolve(name);
            if (Files.isSymbolicLink(original)) throw new IOException("添付ファイルがリンクのため削除を中止しました。");
            if (Files.exists(original)) {
                if (!Files.isRegularFile(original)) throw new IOException("添付ファイルの状態が不正です。");
                Path retired = files.resolve(".retired");
                if (Files.isSymbolicLink(retired)) throw new IOException("画像の一時退避先が不正です。");
                if (batch == null) { Files.createDirectories(retired); batch = Files.createTempDirectory(retired, "batch-"); }
                Files.move(original, batch.resolve(name), StandardCopyOption.ATOMIC_MOVE);
                moved.add(name);
            }
            try (PreparedStatement sql = connection.prepareStatement("DELETE FROM attachments WHERE id=?")) { sql.setString(1, id); sql.executeUpdate(); }
        }
    }

    void rollback() throws IOException {
        IOException failure = null;
        for (int i = moved.size() - 1; i >= 0; i--) {
            String name = moved.get(i);
            try {
                if (Files.exists(files.resolve(name))) throw new IOException("画像の回復先に別ファイルがあります。両方を保持します。");
                Files.move(batch.resolve(name), files.resolve(name), StandardCopyOption.ATOMIC_MOVE);
            }
            catch (IOException exception) { if (failure == null) failure = exception; else failure.addSuppressed(exception); }
        }
        if (failure != null) throw failure;
        if (batch != null) Files.delete(batch);
    }

    void finish() {
        if (batch == null) return;
        try { for (String name : moved) Files.deleteIfExists(batch.resolve(name)); Files.delete(batch); }
        catch (IOException exception) { System.err.println("完全削除した画像の一時ファイルは、次回起動時に整理します: " + exception.getMessage()); }
    }

    static void recover(Connection connection, Path directory) throws IOException, SQLException {
        Path files = directory.resolve("attachments"), retired = files.resolve(".retired");
        if (!Files.exists(retired)) return;
        if (Files.isSymbolicLink(files) || Files.isSymbolicLink(retired)) throw new IOException("画像の一時退避先が不正です。");
        try (var batches = Files.newDirectoryStream(retired)) {
            for (Path batch : batches) {
                if (Files.isSymbolicLink(batch) || !Files.isDirectory(batch) || !batch.getFileName().toString().startsWith("batch-"))
                    throw new IOException("画像の一時退避先を確認してください。");
                try (var entries = Files.newDirectoryStream(batch)) {
                    for (Path entry : entries) {
                        String name = entry.getFileName().toString(); checkName(name);
                        if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) throw new IOException("画像の一時ファイルが不正です。");
                        boolean retained;
                        try (PreparedStatement sql = connection.prepareStatement("SELECT 1 FROM attachments WHERE stored_name=?")) {
                            sql.setString(1, name); try (ResultSet rows = sql.executeQuery()) { retained = rows.next(); }
                        }
                        if (retained) {
                            Path original = files.resolve(name);
                            if (Files.exists(original)) throw new IOException("画像の回復先に別ファイルがあります。両方を保持して停止します。");
                            Files.move(entry, original, StandardCopyOption.ATOMIC_MOVE);
                        } else {
                            try { Files.delete(entry); }
                            catch (IOException exception) { System.err.println("一時画像の整理を次回起動へ延期しました: " + exception.getMessage()); }
                        }
                    }
                }
                try { Files.delete(batch); } catch (DirectoryNotEmptyException exception) { /* 次回も再試行する。 */ }
            }
        }
    }

    private static void checkName(String name) throws IOException {
        if (name == null || !name.matches("[0-9a-f-]{36}\\.[a-z0-9]{1,10}")) throw new IOException("添付ファイル名が不正です。削除を中止しました。");
    }
}
