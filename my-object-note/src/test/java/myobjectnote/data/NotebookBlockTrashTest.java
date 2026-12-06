package myobjectnote.data;

import myobjectnote.model.*;
import myobjectnote.service.NotebookService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static myobjectnote.data.TestSupport.*;

/** Tests use isolated temporary databases and synthetic images only. */
public final class NotebookBlockTrashTest {
    private static final Instant NOW = Instant.parse("2026-12-06T00:00:00Z");
    private static Clock clock(long offset) { return Clock.fixed(NOW.plusMillis(offset), ZoneOffset.UTC); }
    private static NotebookService seeded(Path folder) throws Exception {
        var repository = NotebookMigrator.open(folder); repository.save(seed());
        return new NotebookService(repository, clock(0));
    }
    private static NoteBlock text(String id) { return new NoteBlock(id, "text", id, "saved " + id, null); }
    private static Note add(NotebookService service, List<NoteBlock> blocks) throws Exception {
        return service.addNote("child", "Block trash", "", "", "", blocks);
    }
    private static void update(NotebookService service, Note note, List<NoteBlock> blocks) throws Exception {
        service.updateNote(note.getId(), note.getPageId(), note.getTitle(), "", "", "", blocks);
    }
    private static Note note(NotebookService service, String id) {
        return service.getNotes().stream().filter(n -> n.getId().equals(id)).findFirst().orElseThrow();
    }
    private static TrashEntry entry(NotebookService service, String blockId) {
        return service.getTrash().stream().filter(e -> e.getType().equals("block") && e.getRootId().equals(blockId)).findFirst().orElseThrow();
    }
    private static List<String> ids(Note note) {
        var ids = new ArrayList<String>(); for (NoteBlock block : note.getBlocks()) ids.add(block.getId()); return ids;
    }
    private static void fail(Path folder) throws Exception {
        sql(folder, "CREATE TRIGGER fail_block_trash BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
    }
    private static void allow(Path folder) throws Exception { sql(folder, "DROP TRIGGER fail_block_trash"); }

    public static void main(String[] args) throws Exception {
        test("individual text/image/URL / atomic save / restart / arbitrary restoration order", folder -> {
            var service = seeded(folder); var store = new AttachmentStore(folder);
            var attachment = store.save("screenshot.png", NotebookBlocksTest.image());
            var original = List.of(text("a"), new NoteBlock("image", "image", "写真", "", attachment.id),
                    new NoteBlock("url", "url", "参考URL", "https://example.com", null), text("d"));
            Note note = add(service, original);
            update(service, note, List.of(text("d")));
            check(service.getTrash().size() == 3, "not separately retained");
            check(entry(service, "a").getKindLabel().equals("文章") && entry(service, "image").getKindLabel().equals("画像")
                    && entry(service, "url").getKindLabel().equals("URL"), "item kinds missing");
            var before = disk(folder);
            service = new NotebookService(NotebookMigrator.open(folder), clock(0));
            NotebookValidation.requireSame(before, disk(folder));
            service.restoreTrash(entry(service, "url").getId(), null);
            service.restoreTrash(entry(service, "a").getId(), null);
            service.restoreTrash(entry(service, "image").getId(), null);
            check(ids(note(service, note.getId())).equals(List.of("a", "image", "url", "d")), "original order lost");
            check(Arrays.equals(store.read(store.find(attachment.id)), NotebookBlocksTest.image()), "image content changed");
            check(service.getTrash().isEmpty(), "restored item remains in trash");
        });
        test("edited deleted snapshot / new unsaved deletions excluded / retry and restore rollback", folder -> {
            var service = seeded(folder); Note note = add(service, List.of(text("a"), text("b")));
            var edited = new NoteBlock("a", "text", "変更した見出し", "削除する直前の編集内容", null);
            var before = disk(folder); fail(folder);
            fails(() -> service.updateNote(note.getId(), "child", "Changed", "", "", "", List.of(text("b")), List.of(edited, text("unsaved"))));
            NotebookValidation.requireSame(before, disk(folder));
            check(service.getTrash().isEmpty() && ids(note(service, note.getId())).equals(List.of("a", "b")), "failed save changed memory");
            allow(folder);
            service.updateNote(note.getId(), "child", "Changed", "", "", "", List.of(text("b")), List.of(edited, text("unsaved")));
            check(service.getTrash().size() == 1 && entry(service, "a").getBlock().getContent().equals(edited.getContent()), "snapshot lost or unsaved item trashed");
            String id = entry(service, "a").getId(); before = disk(folder); fail(folder);
            fails(() -> service.restoreTrash(id, null)); NotebookValidation.requireSame(before, disk(folder));
            check(service.getTrash().size() == 1 && note(service, note.getId()).getBlocks().size() == 1, "failed restore changed memory");
            allow(folder); service.restoreTrash(id, null);
            check(note(service, note.getId()).getBlocks().get(0).getContent().equals(edited.getContent()), "retry lost edited text");
        });
        test("missing source note / destination selection / ID collision / source whole-note restoration", folder -> {
            var service = seeded(folder); Note source = add(service, List.of(text("same"), text("tail")));
            Note destination = add(service, List.of(text("same")));
            update(service, source, List.of(text("tail"))); String item = entry(service, "same").getId();
            service.deleteNote(source.getId());
            String whole = service.getTrash().stream().filter(e -> e.getType().equals("note")).findFirst().orElseThrow().getId();
            boolean rejected = false;
            try { service.restoreTrash(item, null); } catch (IllegalArgumentException expected) { rejected = true; }
            check(rejected && service.getTrash().size() == 2, "missing note accepted");
            service.restoreTrash(item, destination.getId());
            Note restored = note(service, destination.getId());
            check(restored.getBlocks().size() == 2 && restored.getBlocks().get(0).getId().equals("same")
                    && !restored.getBlocks().get(1).getId().equals("same"), "existing destination overwritten");
            service.restoreTrash(whole, null);
            check(ids(note(service, source.getId())).equals(List.of("tail")), "whole-note restore resurrected separately deleted item");
        });
        test("30 day boundary / automatic expiry rollback / shared active and trash attachment refs / original untouched", folder -> {
            var service = seeded(folder); var store = new AttachmentStore(folder);
            Path original = folder.resolve("original.png"); Files.write(original, NotebookBlocksTest.image());
            var attachment = store.save("photo.png", Files.readAllBytes(original));
            NoteBlock image = new NoteBlock("image", "image", "写真", "", attachment.id);
            Note first = add(service, List.of(image)); Note second = add(service, List.of(image));
            update(service, first, List.of()); update(service, second, List.of());
            service.permanentlyDelete(service.getTrash().get(0).getId());
            check(store.find(attachment.id) != null, "other trash attachment deleted");
            new NotebookService(NotebookMigrator.open(folder), clock(TrashEntry.RETENTION_MILLIS - 1));
            check(disk(folder).getTrash().size() == 1, "expired too early");
            fail(folder); var before = disk(folder);
            var failed = new NotebookService(NotebookMigrator.open(folder), clock(TrashEntry.RETENTION_MILLIS));
            check(failed.getStartupNotice().contains("削除できません"), "expiry failure not reported");
            NotebookValidation.requireSame(before, disk(folder)); check(store.find(attachment.id) != null, "rollback lost attachment");
            allow(folder);
            var expired = new NotebookService(NotebookMigrator.open(folder), clock(TrashEntry.RETENTION_MILLIS));
            check(expired.getTrash().isEmpty() && store.find(attachment.id) == null, "expired attachment retained");
            check(Arrays.equals(Files.readAllBytes(original), NotebookBlocksTest.image()), "original PC file changed");
            var shared = store.save("shared.png", NotebookBlocksTest.image());
            NoteBlock sharedImage = new NoteBlock("shared", "image", "共有", "", shared.id);
            Note third = add(expired, List.of(sharedImage)); add(expired, List.of(sharedImage));
            update(expired, third, List.of()); expired.emptyTrash();
            check(store.find(shared.id) != null, "active shared file deleted");
        });
        test("generic future document / legacy text / restore into legacy note preserves its fields", folder -> {
            var service = seeded(folder); var store = new AttachmentStore(folder);
            // Generic metadata reference: upload UI remains image-only until the later document feature.
            var attachment = store.save("document-fixture.png", NotebookBlocksTest.image());
            Note source = add(service, List.of(new NoteBlock("doc", "pdf", "資料", "document metadata", attachment.id)));
            update(service, source, List.of());
            check(entry(service, "doc").getKindLabel().equals("資料"), "future document kind missing");
            service.restoreTrash(entry(service, "doc").getId(), "note");
            check(note(service, "note").getBlocks().size() == 4 && note(service, "note").getBody().equals(seed().getNotes().get(0).getBody()), "legacy destination damaged");
            Note legacy = note(service, "othernote");
            service.updateNote(legacy.getId(), legacy.getPageId(), legacy.getTitle(), "", "", "", List.of());
            check(service.getTrash().size() == 3, "legacy text not retained");
            service.restoreTrash(entry(service, "legacy-body").getId(), null);
            check(note(service, legacy.getId()).getBody().equals(legacy.getBody()), "legacy body field not restored");
        });
        test("v3 upgrade / complete backup including old trash images / repeat / backup failure", folder -> {
            var service = seeded(folder); var attachment = new AttachmentStore(folder).save("photo.png", NotebookBlocksTest.image());
            Note note = add(service, List.of(new NoteBlock("image", "image", "画像", "", attachment.id)));
            service.deleteNote(note.getId()); var before = disk(folder);
            sql(folder, "PRAGMA user_version=3");
            sql(folder, "UPDATE app_meta SET value='invalid' WHERE key='initialized'");
            byte[] invalid = Files.readAllBytes(folder.resolve("notebook.db"));
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(invalid, Files.readAllBytes(folder.resolve("notebook.db"))), "invalid initialized metadata was changed");
            sql(folder, "UPDATE app_meta SET value='1' WHERE key='initialized'");
            byte[] original = Files.readAllBytes(folder.resolve("notebook.db"));
            Files.writeString(folder.resolve("backups"), "block backup");
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(original, Files.readAllBytes(folder.resolve("notebook.db"))), "backup failure changed v3 DB");
            Files.delete(folder.resolve("backups"));
            NotebookValidation.requireSame(before, NotebookMigrator.open(folder).load());
            NotebookMigrator.open(folder);
            try (var files = Files.list(folder.resolve("backups"))) {
                var backups = files.toArray(Path[]::new); check(backups.length == 2, "upgrade backup repeated");
                Path oldBackup = java.util.Arrays.stream(backups).filter(path -> { try { return Files.readString(path.resolve("COMPLETE.txt")).contains("purpose=before-block-trash-upgrade"); } catch (Exception exception) { return false; } }).findFirst().orElseThrow();
                check(Files.readString(oldBackup.resolve("COMPLETE.txt")).contains("purpose=before-block-trash-upgrade"), "backup purpose missing");
                check(Arrays.equals(new AttachmentStore(oldBackup).read(new AttachmentStore(oldBackup).find(attachment.id)), NotebookBlocksTest.image()), "old trash image not backed up");
                try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + oldBackup.resolve("notebook.db"))) {
                    NotebookValidation.requireSame(before, SqliteNotebookRepository.read(connection));
                    DatabaseSchema.check(connection, 3);
                }
            }
        });
    }
}
