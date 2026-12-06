package myobjectnote.data;

import myobjectnote.model.*;
import myobjectnote.service.NotebookService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static myobjectnote.data.TestSupport.*;

public final class NotebookTrashTest {
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static Clock at(long millis) { return Clock.fixed(NOW.plusMillis(millis), ZoneOffset.UTC); }
    private static NotebookService service(Path folder) throws Exception { return new NotebookService(NotebookMigrator.open(folder), at(0)); }
    private static NotebookService seeded(Path folder) throws Exception {
        var repository = NotebookMigrator.open(folder); repository.save(seed()); return new NotebookService(repository, at(0));
    }
    private static String picture(Path folder, NotebookService service, String noteId) throws Exception {
        var attachment = new AttachmentStore(folder).save("photo.png", NotebookBlocksTest.image());
        attach(service, noteId, attachment.id); return attachment.id;
    }
    private static void attach(NotebookService service, String noteId, String attachment) throws Exception {
        Note note = service.getNotesInListOrder().stream().filter(item -> item.getId().equals(noteId)).findFirst().orElseThrow();
        service.updateNote(noteId, note.getPageId(), note.getTitle(), note.getBody(), note.getMemo(), note.getReflection(),
                List.of(new NoteBlock("text", "text", "見出し 🐦", note.getBody(), null), new NoteBlock("picture", "image", "写真", "", attachment)));
        service.emptyTrash(); // Fixture setup replaces legacy fields; test whole-note trash independently.
    }
    private static void failSaves(Path folder) throws Exception { sql(folder, "CREATE TRIGGER fail_trash BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END"); }
    private static void allowSaves(Path folder) throws Exception { sql(folder, "DROP TRIGGER fail_trash"); }

    public static void main(String[] args) throws Exception {
        test("trash page tree / blocks and image / exact order / restart / backup restore", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note");
            var before = disk(folder); byte[] bytes = new AttachmentStore(folder).read(new AttachmentStore(folder).find(image));
            service.deletePage("root");
            check(service.getPages().size() == 1 && service.getNotes().size() == 1 && service.getTrash().size() == 1, "tree not moved together");
            var entry = service.getTrash().get(0);
            check(entry.getPages().size() == 3 && entry.getNotes().size() == 2, "descendants lost");
            var reopened = service(folder);
            check(Arrays.equals(TrashCodec.encode(entry), TrashCodec.encode(reopened.getTrash().get(0))), "restart changed trash");
            Path backup = NotebookBackup.create(folder);
            NotebookValidation.requireSame(disk(folder), new SqliteNotebookRepository(backup.resolve("notebook.db")).load());
            check(Arrays.equals(bytes, new AttachmentStore(backup).read(new AttachmentStore(backup).find(image))), "backup lost trash image");
            reopened.restoreTrash(entry.getId(), null);
            NotebookValidation.requireSame(before, disk(folder));
            check(Arrays.equals(bytes, new AttachmentStore(folder).read(new AttachmentStore(folder).find(image))), "restore changed image");
        });
        test("missing original page / choose destination / independent child and note restores", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note");
            service.deleteNote("note"); String noteTrash = service.getTrash().get(0).getId();
            service.deletePage("child"); String childTrash = service.getTrash().get(1).getId();
            service.deletePage("root"); String rootTrash = service.getTrash().get(2).getId();
            service.permanentlyDelete(rootTrash);
            boolean rejected = false;
            try { service.restoreTrash(noteTrash, null); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected && service.getTrash().size() == 2, "missing destination accepted");
            service.restoreTrash(noteTrash, "other");
            check(service.getNotes().stream().anyMatch(note -> note.getId().equals("note") && note.getPageId().equals("other") && note.getBlocks().size() == 2), "note fallback lost content");
            service.restoreTrash(childTrash, "@root");
            check(service.getPages().stream().anyMatch(page -> page.getId().equals("child") && page.getParentId() == null), "page fallback failed");
            check(service.getPages().stream().anyMatch(page -> page.getId().equals("grandchild") && page.getParentId().equals("child")), "child relationships lost");
            check(new AttachmentStore(folder).find(image) != null, "fallback lost image");
        });
        test("shared image in active and other trash / permanent deletion / original photo untouched", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note"); attach(service, "othernote", image);
            Path original = folder.resolve("original-photo.png"); Files.write(original, NotebookBlocksTest.image());
            service.deleteNote("note"); service.permanentlyDelete(service.getTrash().get(0).getId());
            check(new AttachmentStore(folder).find(image) != null, "active shared image deleted");
            String second = service.addNote("child", "second", "", "", "").getId(); attach(service, second, image);
            service.deleteNote("othernote"); service.deleteNote(second);
            String firstTrash = service.getTrash().get(0).getId(), lastTrash = service.getTrash().get(1).getId();
            var attachment = new AttachmentStore(folder).find(image);
            service.permanentlyDelete(firstTrash);
            check(Files.exists(folder.resolve("attachments").resolve(attachment.storedName)), "other trash image deleted");
            service.permanentlyDelete(lastTrash);
            check(new AttachmentStore(folder).find(image) == null && !Files.exists(folder.resolve("attachments").resolve(attachment.storedName)), "unused image not deleted");
            check(Arrays.equals(Files.readAllBytes(original), NotebookBlocksTest.image()), "original photo changed");
        });
        test("delete / restore / purge / empty save failures preserve complete DB, memory and images", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note");
            var before = disk(folder); failSaves(folder);
            fails(() -> service.deletePage("root")); NotebookValidation.requireSame(before, disk(folder));
            check(service.getTrash().isEmpty() && service.getPages().size() == 4, "failed delete changed memory"); allowSaves(folder);
            service.deleteNote("note"); String id = service.getTrash().get(0).getId(); before = disk(folder);
            failSaves(folder);
            fails(() -> service.restoreTrash(id, null)); NotebookValidation.requireSame(before, disk(folder));
            fails(() -> service.permanentlyDelete(id)); NotebookValidation.requireSame(before, disk(folder));
            fails(service::emptyTrash); NotebookValidation.requireSame(before, disk(folder));
            check(service.getTrash().size() == 1, "failed purge changed memory");
            check(Arrays.equals(new AttachmentStore(folder).read(new AttachmentStore(folder).find(image)), NotebookBlocksTest.image()), "rollback did not restore image");
            allowSaves(folder); service.emptyTrash(); check(service.getTrash().isEmpty(), "retry failed");
        });
        test("image removal failure / retry / retained trash and image", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note"); service.deleteNote("note");
            var before = disk(folder); Path blocker = folder.resolve("attachments/.retired"); Files.writeString(blocker, "block staging");
            fails(service::emptyTrash);
            check(service.getTrash().size() == 1 && new AttachmentStore(folder).find(image) != null, "failed file deletion changed state");
            Files.delete(blocker); NotebookValidation.requireSame(before, disk(folder)); service.emptyTrash(); check(new AttachmentStore(folder).find(image) == null, "file retry failed");
        });
        test("30 day boundary / startup auto purge / recent trash retained / no resurrection", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note"); service.deleteNote("note");
            var justBefore = new NotebookService(NotebookMigrator.open(folder), at(TrashEntry.RETENTION_MILLIS - 1));
            check(justBefore.getTrash().size() == 1, "deleted before 30 days");
            justBefore.deleteNote("othernote");
            var expired = new NotebookService(NotebookMigrator.open(folder), at(TrashEntry.RETENTION_MILLIS));
            check(expired.getTrash().size() == 1 && expired.getTrash().get(0).getRootId().equals("othernote"), "wrong expiry selection");
            check(expired.getStartupNotice().contains("1件") && new AttachmentStore(folder).find(image) == null, "startup purge missing");
            check(new NotebookService(NotebookMigrator.open(folder), at(TrashEntry.RETENTION_MILLIS)).getTrash().size() == 1, "restart resurrected expired item");
        });
        test("startup purge failure keeps expired data / notice / retry on next startup", folder -> {
            var service = seeded(folder); picture(folder, service, "note"); service.deleteNote("note"); var before = disk(folder);
            failSaves(folder);
            var failed = new NotebookService(NotebookMigrator.open(folder), at(TrashEntry.RETENTION_MILLIS));
            check(failed.getTrash().size() == 1 && failed.getStartupNotice().contains("削除できません"), "startup failure not reported");
            NotebookValidation.requireSame(before, disk(folder)); allowSaves(folder);
            check(new NotebookService(NotebookMigrator.open(folder), at(TrashEntry.RETENTION_MILLIS)).getTrash().isEmpty(), "startup retry failed");
        });
        test("interrupted image retirement / rollback recovery / committed cleanup", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note");
            var store = new AttachmentStore(folder); var attachment = store.find(image);
            Path original = folder.resolve("attachments").resolve(attachment.storedName);
            Path staging = folder.resolve("attachments/.retired/batch-interrupted"); Files.createDirectories(staging);
            Files.move(original, staging.resolve(attachment.storedName));
            service = service(folder); check(Files.exists(original) && !Files.exists(staging), "rollback recovery failed");
            service.deleteNote("note"); service.emptyTrash();
            Files.createDirectories(staging); Files.write(staging.resolve(attachment.storedName), NotebookBlocksTest.image());
            service(folder); check(!Files.exists(staging) && !Files.exists(original), "committed cleanup failed");
        });
        test("v2 upgrade backs up images before schema changes / repeat / failure", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note"); var before = disk(folder);
            sql(folder, "DROP TABLE trash_attachment_refs"); sql(folder, "DROP TABLE trash_entries"); sql(folder, "PRAGMA user_version=2");
            NotebookValidation.requireSame(before, NotebookMigrator.open(folder).load());
            try (var files = Files.list(folder.resolve("backups"))) {
                Path backup = files.filter(path -> { try { return Files.readString(path.resolve("COMPLETE.txt")).contains("purpose=before-trash-upgrade"); } catch (Exception exception) { return false; } }).findFirst().orElseThrow();
                check(Files.exists(backup.resolve("COMPLETE.txt")), "migration backup incomplete");
                check(Files.readString(backup.resolve("COMPLETE.txt")).contains("purpose=before-trash-upgrade"), "migration backup purpose missing");
                check(Arrays.equals(new AttachmentStore(backup).read(new AttachmentStore(backup).find(image)), NotebookBlocksTest.image()), "migration backup lost image");
            }
            NotebookMigrator.open(folder);
            try (var files = Files.list(folder.resolve("backups"))) { check(files.count() == 2, "migration backup repeated"); }
        });
        test("v2 backup failure leaves schema, notes and images untouched", folder -> {
            var service = seeded(folder); String image = picture(folder, service, "note");
            sql(folder, "DROP TABLE trash_attachment_refs"); sql(folder, "DROP TABLE trash_entries"); sql(folder, "PRAGMA user_version=2");
            byte[] original = Files.readAllBytes(folder.resolve("notebook.db")); Files.writeString(folder.resolve("backups"), "blocked");
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(original, Files.readAllBytes(folder.resolve("notebook.db"))), "failed migration changed DB");
            check(Arrays.equals(new AttachmentStore(folder).read(new AttachmentStore(folder).find(image)), NotebookBlocksTest.image()), "failed migration changed image");
        });
    }
}
