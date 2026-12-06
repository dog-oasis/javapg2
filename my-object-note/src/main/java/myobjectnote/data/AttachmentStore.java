package myobjectnote.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** 内容を確かめた画像を不変のファイルとして保存する。完全削除は参照確認後にAttachmentRetirementが行う。 */
public final class AttachmentStore {
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    public static final int MAX_DOCUMENT_BYTES = 25 * 1024 * 1024;
    public static final long MAX_TOTAL_BYTES = 1024L * 1024 * 1024;
    private final Path directory;

    public AttachmentStore(Path dataDirectory) { directory = dataDirectory.toAbsolutePath(); }

    private Connection connect() throws SQLException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE);
        config.enforceForeignKeys(true);
        config.setBusyTimeout(1500);
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.FULL);
        return DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("notebook.db"), config.toProperties());
    }

    public static final class Attachment {
        public final String id, name, mediaType, storedName, sha256;
        public final long size;
        Attachment(String id, String name, String mediaType, String storedName, long size, String sha256) {
            this.id = id; this.name = name; this.mediaType = mediaType; this.storedName = storedName; this.size = size; this.sha256 = sha256;
        }
    }

    public synchronized Attachment save(String name, byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IllegalArgumentException("画像は1枚10MB以下で追加してください。");
        String format;
        // ImageIOで実際の画像ヘッダー・サイズを調べる（拡張子や申告されたMIMEは信用しない）。
        try (var input = javax.imageio.ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
            var readers = javax.imageio.ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("PNG・JPEG・GIFの画像を選んでください。");
            var reader = readers.next();
            try {
                reader.setInput(input);
                format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= 0 || pixels > 40_000_000) throw new IllegalArgumentException("画像が大きすぎます（最大4000万画素）。画像を小さく保存してから、もう一度追加してください。");
                if (!java.util.List.of("png", "jpeg", "gif").contains(format)) throw new IllegalArgumentException("PNG・JPEG・GIFの画像を選んでください。");
                if (reader.read(0) == null) throw new IllegalArgumentException("画像を読み込めません。");
            } finally { reader.dispose(); }
        }
        return persist(cleanName(name), "image/" + format, format.equals("jpeg") ? "jpg" : format, bytes);
    }

    public synchronized Attachment saveDocument(String name, byte[] bytes) throws IOException {
        if (bytes.length == 0) throw new IllegalArgumentException("空の資料は追加できません。内容を保存したファイルを選んでください。");
        if (bytes.length > MAX_DOCUMENT_BYTES) throw new IllegalArgumentException("資料は1ファイル25MBまでです。内容を分けるか、小さく保存してから追加してください。");
        String clean = cleanName(name);
        String type = DocumentFormats.validate(clean, bytes);
        return persist(clean, type, DocumentFormats.extension(clean), bytes);
    }

    private static String cleanName(String name) {
        String clean = name == null || name.isBlank() ? "画像" : name.replace('\\', '/');
        clean = clean.substring(clean.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\\u202A-\\u202E\\u2066-\\u2069]", "");
        if (clean.length() > 255) {
            String extension = DocumentFormats.extension(clean);
            clean = extension.length() > 16 ? clean.substring(0, 255) : clean.substring(0, 254 - extension.length()) + "." + extension;
        }
        return clean;
    }

    private Attachment persist(String cleanName, String mediaType, String extension, byte[] bytes) throws IOException {
        try (Connection connection = connect()) {
            DatabaseSchema.check(connection);
            try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT COALESCE(SUM(byte_size),0) FROM attachments")) {
                if (!rows.next()) throw new SQLException("Attachment size unavailable");
                if (rows.getLong(1) > MAX_TOTAL_BYTES - bytes.length)
                    throw new IllegalArgumentException("添付ファイルの合計が1GBを超えます。不要な添付をゴミ箱から完全に削除してから、もう一度追加してください。バックアップの容量は別です。");
            }
        } catch (SQLException exception) { throw new IOException("添付ファイルの保存先を確認できません。アプリを再起動してからお試しください。", exception); }
        String id = UUID.randomUUID().toString();
        String storedName = id + "." + extension;
        Attachment attachment = new Attachment(id, cleanName, mediaType, storedName, bytes.length, hash(bytes));
        Path files = directory.resolve("attachments");
        Files.createDirectories(files);
        Path temporary = Files.createTempFile(files, "upload-", ".tmp");
        Path destination = files.resolve(storedName);
        boolean committed = false;
        try {
            // データをディスクへ送ってから、同じフォルダ内で名前を確定する。
            try (var channel = java.nio.channels.FileChannel.open(temporary, java.nio.file.StandardOpenOption.WRITE)) {
                java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            try (Connection connection = connect()) {
                DatabaseSchema.check(connection);
                try (PreparedStatement sql = connection.prepareStatement("INSERT INTO attachments SELECT ?,?,?,?,?,?,? WHERE (SELECT COALESCE(SUM(byte_size),0) FROM attachments) <= ?")) {
                    sql.setString(1, id); sql.setString(2, cleanName); sql.setString(3, storedName); sql.setString(4, attachment.mediaType);
                    sql.setLong(5, bytes.length); sql.setString(6, attachment.sha256); sql.setLong(7, System.currentTimeMillis());
                    sql.setLong(8, MAX_TOTAL_BYTES - bytes.length);
                    if (sql.executeUpdate() != 1) throw new IllegalArgumentException("添付ファイルの合計が1GBを超えます。不要な添付をゴミ箱から完全に削除してから、もう一度追加してください。");
                    committed = true;
                }
            } catch (SQLException exception) {
                // INSERTの確定後のclose失敗をアップロード失敗として扱わない。
                if (!committed) throw new IOException("添付ファイルを記録できませんでした。空き容量や保存先への書き込みを確認し、もう一度追加してください。", exception);
            }
            return attachment;
        } finally {
            Files.deleteIfExists(temporary);
            if (!committed) Files.deleteIfExists(destination);
        }
    }

    public Attachment find(String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f-]{36}")) return null;
        try (Connection connection = connect(); PreparedStatement sql = connection.prepareStatement(
                "SELECT original_name,media_type,stored_name,byte_size,sha256 FROM attachments WHERE id=?")) {
            sql.setString(1, id);
            try (ResultSet rows = sql.executeQuery()) {
                return rows.next() ? new Attachment(id, rows.getString(1), rows.getString(2), rows.getString(3), rows.getLong(4), rows.getString(5)) : null;
            }
        } catch (SQLException exception) { throw new IOException("添付ファイルの情報を読み込めません。アプリを再起動してからお試しください。", exception); }
    }

    public byte[] read(Attachment attachment) throws IOException {
        if (!attachment.storedName.matches("[0-9a-f-]{36}\\.[a-z0-9]{1,10}")) throw new IOException("添付ファイルの保存情報を確認できません。バックアップと保存先を確認してください。");
        Path files = directory.resolve("attachments");
        Path path = files.resolve(attachment.storedName).normalize();
        if (!path.getParent().equals(files) || Files.isSymbolicLink(path)) throw new IOException("添付ファイルの保存先を確認できません。元の保存フォルダーに戻してからお試しください。");
        if (Files.size(path) != attachment.size || attachment.size > (attachment.mediaType.startsWith("image/") ? MAX_BYTES : MAX_DOCUMENT_BYTES)) throw new IOException("添付ファイルが移動または変更されています。保存フォルダーとバックアップを確認してください。");
        byte[] bytes = Files.readAllBytes(path);
        if (!hash(bytes).equals(attachment.sha256)) throw new IOException("添付ファイルの内容が保存時と異なります。バックアップからの復元を確認してください。");
        return bytes;
    }

    static String hash(byte[] bytes) throws IOException {
        try {
            StringBuilder hash = new StringBuilder();
            for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes)) hash.append(String.format("%02x", value & 255));
            return hash.toString();
        } catch (java.security.NoSuchAlgorithmException exception) { throw new IOException(exception); }
    }
}
