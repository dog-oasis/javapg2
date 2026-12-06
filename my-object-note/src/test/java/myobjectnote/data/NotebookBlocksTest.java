package myobjectnote.data;

import myobjectnote.model.NoteBlock;
import myobjectnote.service.NotebookService;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import static myobjectnote.data.TestSupport.*;

public final class NotebookBlocksTest {
    public static byte[] image() throws Exception {
        var image = new java.awt.image.BufferedImage(12, 8, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        test("v1 upgrade / backup / old content and order / no repeated migration", folder -> {
            var repository = NotebookMigrator.open(folder); repository.save(seed());
            sql(folder, "DROP TABLE trash_attachment_refs"); sql(folder, "DROP TABLE trash_entries");
            sql(folder, "DROP TABLE note_blocks"); sql(folder, "DROP TABLE attachments");
            sql(folder, "ALTER TABLE notes DROP COLUMN blocks_initialized"); sql(folder, "PRAGMA user_version=1");
            NotebookValidation.requireSame(seed(), NotebookMigrator.open(folder).load());
            try (var files = Files.list(folder.resolve("backups"))) {
                var backup = files.filter(path -> path.getFileName().toString().startsWith("before-blocks-")).findFirst().orElseThrow();
                try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + backup); var statement = connection.createStatement();
                     var rows = statement.executeQuery("PRAGMA user_version")) {
                    check(rows.next() && rows.getInt(1) == 1, "backup is not the original schema");
                }
            }
            NotebookMigrator.open(folder);
            try (var files = Files.list(folder.resolve("backups"))) { check(files.count() == 3, "migration repeated"); }
        });
        test("v1 backup failure preserves original DB", folder -> {
            var repository = NotebookMigrator.open(folder); repository.save(seed());
            sql(folder, "DROP TABLE trash_attachment_refs"); sql(folder, "DROP TABLE trash_entries");
            sql(folder, "DROP TABLE note_blocks"); sql(folder, "DROP TABLE attachments");
            sql(folder, "ALTER TABLE notes DROP COLUMN blocks_initialized"); sql(folder, "PRAGMA user_version=1");
            Files.writeString(folder.resolve("backups"), "block backup directory");
            byte[] before = Files.readAllBytes(folder.resolve("notebook.db"));
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(before, Files.readAllBytes(folder.resolve("notebook.db"))), "failed upgrade changed original DB");
            Files.delete(folder.resolve("backups"));
            sql(folder, "UPDATE app_meta SET value='broken' WHERE key='revision'");
            before = Files.readAllBytes(folder.resolve("notebook.db"));
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(before, Files.readAllBytes(folder.resolve("notebook.db"))), "upgrade overwrote invalid metadata");
        });
        test("image metadata / file / blocks / rollback / order / move / backup restore / deletion", folder -> {
            var repository = NotebookMigrator.open(folder); repository.save(seed());
            var service = new NotebookService(repository);
            var store = new AttachmentStore(folder);
            var attachment = store.save("../日本語 screen.png", image());
            check(attachment.name.equals("日本語 screen.png"), "filename not sanitized");
            check(Arrays.equals(image(), store.read(store.find(attachment.id))), "image changed");
            var text = new NoteBlock("legacy-body", "text", "自由な見出し 🐦", "文章\n2行目", null);
            var picture = new NoteBlock("picture", "image", "スクリーンショット", "", attachment.id);
            var link = new NoteBlock("link", "url", "参考サイト", "https://example.com/a?q=1", null);
            var blocks = List.of(text, picture, link);
            service.updateNote("note", "child", "title", text.getContent(), "memo", "reflection", blocks);
            var before = repository.load();
            sql(folder, "CREATE TRIGGER fail_blocks BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
            fails(() -> service.updateNote("note", "child", "changed", "changed", "", "", List.of(link, picture)));
            NotebookValidation.requireSame(before, disk(folder));
            check(service.getNotesInListOrder().get(0).getBlocks().get(0).getHeading().equals(text.getHeading()), "failure changed memory");
            sql(folder, "DROP TRIGGER fail_blocks");
            service.updateNote("note", "other", "title", text.getContent(), "memo", "reflection", List.of(link, picture, text));
            service.reorderNote("note", "othernote", "after");
            var reopened = new NotebookService(NotebookMigrator.open(folder));
            check(reopened.getNotesInListOrder().get(2).getBlocks().get(0).getId().equals("link"), "block or note order lost on restart");
            // 古いAPIでの編集・移動も追加した画像や項目を落とさない。
            reopened.updateNote("note", "child", "legacy API", "updated body", "memo", "reflection");
            check(reopened.getNotesInListOrder().get(2).getBlocks().size() == 3, "legacy update erased blocks");
            check(reopened.getNotesInListOrder().get(2).getBlocks().get(2).getContent().equals("updated body"), "legacy body not synchronized");
            var backup = NotebookBackup.create(folder);
            NotebookValidation.requireSame(disk(folder), new SqliteNotebookRepository(backup.resolve("notebook.db")).load());
            check(Arrays.equals(image(), new AttachmentStore(backup).read(new AttachmentStore(backup).find(attachment.id))), "backup lost image");
            reopened.deleteNote("note");
            check(Files.exists(folder.resolve("attachments").resolve(attachment.storedName)), "note deletion deleted backup's image");
            var empty = reopened.addNote("child", "empty blocks", "", "", "", List.of());
            var loadedEmpty = disk(folder).getNotes().stream().filter(n -> n.getId().equals(empty.getId())).findFirst().orElseThrow();
            check(loadedEmpty.hasBlocks() && loadedEmpty.getBlocks().isEmpty(), "deleted blocks reappeared");
        });
        test("attachment save failure / invalid image / read-only storage / no dangling metadata", folder -> {
            NotebookMigrator.open(folder);
            var store = new AttachmentStore(folder);
            boolean rejected = false;
            try { store.save("fake.png", "not an image".getBytes()); }
            catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected, "invalid image accepted");
            sql(folder, "CREATE TRIGGER fail_attachment BEFORE INSERT ON attachments BEGIN SELECT RAISE(ABORT,'test'); END");
            fails(() -> store.save("valid.png", image()));
            try (var files = Files.list(folder.resolve("attachments"))) { check(files.count() == 0, "failed upload left files"); }
            sql(folder, "DROP TRIGGER fail_attachment");
            if (System.getProperty("os.name").startsWith("Windows")) {
                var database = folder.resolve("notebook.db").toFile();
                check(database.setReadOnly(), "could not set test DB read-only");
                try { fails(() -> store.save("read-only.png", image())); }
                finally { check(database.setWritable(true), "could not restore test DB permissions"); }
                try (var files = Files.list(folder.resolve("attachments"))) { check(files.count() == 0, "read-only upload left files"); }
            }
            var saved = store.save("valid.png", image());
            var absoluteName = new AttachmentStore.Attachment(saved.id, saved.name, saved.mediaType,
                    folder.resolve("attachments").resolve(saved.storedName).toString(), saved.size, saved.sha256);
            fails(() -> store.read(absoluteName));
            Files.writeString(folder.resolve("attachments").resolve(saved.storedName), "changed");
            fails(() -> store.read(saved));
            fails(() -> NotebookBackup.create(folder));
            try (var backups = Files.list(folder.resolve("backups"))) {
                for (var backup : backups.toArray(java.nio.file.Path[]::new)) check(!Files.exists(backup.resolve("COMPLETE.txt")), "failed backup marked complete");
            }
        });
        test("unwritable attachments directory preserves DB / retry", folder -> {
            NotebookMigrator.open(folder);
            Files.writeString(folder.resolve("attachments"), "blocking test file");
            byte[] before = Files.readAllBytes(folder.resolve("notebook.db"));
            fails(() -> new AttachmentStore(folder).save("image.png", image()));
            check(Arrays.equals(before, Files.readAllBytes(folder.resolve("notebook.db"))), "blocked upload changed DB");
            Files.delete(folder.resolve("attachments"));
            new AttachmentStore(folder).save("image.png", image());
        });
    }
}
