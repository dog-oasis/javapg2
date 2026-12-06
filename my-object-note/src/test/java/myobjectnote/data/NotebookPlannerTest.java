package myobjectnote.data;

import myobjectnote.model.*;
import myobjectnote.service.NotebookService;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static myobjectnote.data.TestSupport.*;

public final class NotebookPlannerTest {
    private static final Clock DAY = Clock.fixed(Instant.parse("2026-12-06T14:59:59.999Z"), ZoneId.of("Asia/Tokyo"));
    private static final Clock NEXT = Clock.fixed(Instant.parse("2026-12-06T15:00:00Z"), ZoneId.of("Asia/Tokyo"));
    private static String list() { return Checklist.encode(List.of(new Checklist.Item("a", "日本語 🐦\t引用\"\n次の行", true), new Checklist.Item("b", "未完了", false))); }
    private static HomeTaskStore store(Path folder, Clock clock) { return new HomeTaskStore(folder.resolve("notebook.db"), clock); }
    private static void oldSchema(Path folder) throws Exception {
        sql(folder, "ALTER TABLE note_blocks DROP COLUMN background"); sql(folder, "DROP TABLE home_tasks_state"); sql(folder, "PRAGMA user_version=4");
    }
    public static void main(String[] args) throws Exception {
        test("planner v4 backup before migration / exact old data and attachments / repeat", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed());
            var service = new NotebookService(repo);
            var image = new AttachmentStore(folder).save("元の写真.png", NotebookBlocksTest.image());
            var note = service.addNote("child", "写真ノート", "", "", "", List.of(new NoteBlock("img", "image", "画像", "", image.id)));
            service.deleteNote(note.getId()); var before = disk(folder);
            oldSchema(folder); byte[] original = Files.readAllBytes(folder.resolve("notebook.db"));
            NotebookValidation.requireSame(before, NotebookMigrator.open(folder).load());
            NotebookMigrator.open(folder);
            try (var files = Files.list(folder.resolve("backups"))) {
                Path[] backups = files.toArray(Path[]::new); check(backups.length == 1, "migration backup repeated");
                Path backup = backups[0]; check(Files.readString(backup.resolve("COMPLETE.txt")).contains("purpose=before-planner-upgrade"), "wrong backup purpose");
                try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + backup.resolve("notebook.db"))) { DatabaseSchema.check(connection, 4); NotebookValidation.requireSame(before, SqliteNotebookRepository.read(connection)); }
                check(Arrays.equals(NotebookBlocksTest.image(), new AttachmentStore(backup).read(new AttachmentStore(backup).find(image.id))), "backup lost picture");
            }
        });
        test("planner failed backup / invalid metadata never changes old database", folder -> {
            NotebookMigrator.open(folder).save(seed()); oldSchema(folder);
            sql(folder, "UPDATE app_meta SET value='invalid' WHERE key='initialized'");
            byte[] invalid = Files.readAllBytes(folder.resolve("notebook.db")); fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(invalid, Files.readAllBytes(folder.resolve("notebook.db"))), "invalid database modified");
            sql(folder, "UPDATE app_meta SET value='1' WHERE key='initialized'");
            Files.writeString(folder.resolve("backups"), "blocked"); byte[] original = Files.readAllBytes(folder.resolve("notebook.db"));
            fails(() -> NotebookMigrator.open(folder)); check(Arrays.equals(original, Files.readAllBytes(folder.resolve("notebook.db"))), "backup failure changed database");
        });
        test("checklist and all colors / note move / item and whole note trash / restart / backup", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var service = new NotebookService(repo);
            List<NoteBlock> blocks = new ArrayList<>();
            for (String color : List.of("", "white", "yellow", "pink", "green", "blue", "purple", "beige", "gray"))
                blocks.add(new NoteBlock("c" + blocks.size(), "checklist", "やること", list(), null, color));
            var note = service.addNote("child", "一覧", "", "", "", blocks);
            service.updateNote(note.getId(), "other", "一覧", "", "", "", blocks);
            var before = disk(folder);
            sql(folder, "CREATE TRIGGER fail_planner BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'failure'); END");
            fails(() -> service.updateNote(note.getId(), "other", "一覧", "", "", "", List.of())); NotebookValidation.requireSame(before, disk(folder));
            sql(folder, "DROP TRIGGER fail_planner");
            service.updateNote(note.getId(), "other", "一覧", "", "", "", blocks.subList(1, blocks.size()));
            var deleted = service.getTrash().get(0); check(deleted.getKindLabel().equals("チェックリスト"), "kind label missing");
            service.restoreTrash(deleted.getId(), null); check(NotebookValidation.blockValues(before).equals(NotebookValidation.blockValues(disk(folder))), "checklist/color/order lost on item restore");
            before = disk(folder);
            service.deleteNote(note.getId()); String trashId = service.getTrash().get(0).getId();
            var restarted = new NotebookService(NotebookMigrator.open(folder)); restarted.restoreTrash(trashId, null);
            NotebookValidation.requireSame(before, disk(folder));
            Path backup = NotebookBackup.create(folder); NotebookValidation.requireSame(before, new SqliteNotebookRepository(backup.resolve("notebook.db")).load());
            try { Checklist.parse("v1\nbad\t2\ttext"); throw new AssertionError("invalid checklist accepted"); } catch (IllegalArgumentException expected) {}
        });
        test("home tasks and routines / same-day restart / midnight only resets routine checks / manual editing", folder -> {
            NotebookMigrator.open(folder).save(seed()); var store = store(folder, DAY);
            var initial = store.load(); var saved = store.save(list(), list(), initial.version, initial.date);
            check(store(folder, DAY).load().routines.equals(list()), "same-day restart lost checks");
            var next = store(folder, NEXT).load();
            check(next.tasks.equals(list()) && next.routines.equals(Checklist.reset(list())) && next.date.equals("2026-12-07"), "midnight lost tasks or routine registration");
            check(store(folder, NEXT).load().version == next.version, "daily reset repeated");
            // A save typed before midnight retains its text/order and clears old checks.
            var edit = store(folder, NEXT).save(Checklist.EMPTY, list(), next.version, saved.date);
            check(edit.tasks.equals(Checklist.EMPTY) && edit.routines.equals(Checklist.reset(list())), "cross-midnight save kept yesterday's checks");
            var finished = store(folder, NEXT).save(list(), list(), edit.version, edit.date);
            check(finished.routines.equals(list()), "today's checks not kept");
        });
        test("home save and rollover failures / rollback / retry / stale tab / notebook saves independent", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var store = store(folder, DAY); var initial = store.load();
            var saved = store.save(list(), list(), initial.version, initial.date);
            sql(folder, "CREATE TRIGGER fail_home BEFORE UPDATE ON home_tasks_state BEGIN SELECT RAISE(ABORT,'failure'); END");
            fails(() -> store.save(Checklist.EMPTY, Checklist.EMPTY, saved.version, saved.date));
            fails(() -> store(folder, NEXT).load());
            check(store.read().routines.equals(list()) && store.read().version == saved.version, "failed operation changed state");
            sql(folder, "DROP TRIGGER fail_home"); var next = store.save(Checklist.EMPTY, list(), saved.version, saved.date);
            fails(() -> store.save(list(), Checklist.EMPTY, saved.version, saved.date));
            repo.save(seed()); check(store.read().tasks.equals(Checklist.EMPTY) && store.read().routines.equals(list()), "notebook save changed home tasks");
            var repeated = store.save(Checklist.EMPTY, list(), saved.version, saved.date); check(repeated.version == next.version, "lost-response retry not idempotent");
            Path backup = NotebookBackup.create(folder); check(new HomeTaskStore(backup.resolve("notebook.db"), DAY).read().routines.equals(list()), "backup lost home state");
        });
    }
}
