package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.service.NotebookService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static myobjectnote.data.TestSupport.*;

public final class SqliteNotebookRepositoryTest {
    private interface Change { void run(NotebookService service) throws Exception; }
    private static final Change[] CHANGES = {
        s -> s.addPage("new page", "child"),
        s -> s.renamePage("child", "renamed"),
        s -> s.deletePage("root"),
        s -> s.addNote("child", "new note", "body", "memo", "reflection"),
        s -> s.updateNote("note", "other", "updated", "new body", "new memo", "new reflection"),
        s -> s.deleteNote("note"),
        s -> s.reorderPage("other", "root", "before"),
        s -> s.reorderNote(s.getNotesInListOrder().get(3).getId(), "note", "before")
    };
    private static final String[] NAMES = {"addPage", "renamePage", "deletePage+descendants", "addNote", "updateNote+move", "deleteNote", "reorderPage", "reorderNote"};

    public static void main(String[] args) throws Exception {
        test("note order / up and down / append / content / recent / restart / invalid and no-op", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            repository.save(seed());
            NotebookService service = new NotebookService(repository);
            String second = service.addNote("child", "second", "body", "memo", "reflection").getId();
            String third = service.addNote("child", "third", "", "", "").getId();
            var original = service.getNotes();
            var originalPages = service.getPages();
            check(noteIds(service, "child").equals(Arrays.asList("note", second, third)), "new notes not appended");
            service.reorderNote(third, "note", "before");
            check(noteIds(service, "child").equals(Arrays.asList(third, "note", second)), "upward reorder failed");
            service.reorderNote(third, second, "after");
            check(noteIds(service, "child").equals(Arrays.asList("note", second, third)), "downward reorder failed");
            service.reorderNote(second, "note", "before");
            var current = service.getNotes();
            for (int i = 1; i < current.size(); i++) check(current.get(i - 1).getUpdatedAt() >= current.get(i).getUpdatedAt(), "recent order changed");
            original.sort(java.util.Comparator.comparing(Note::getId));
            current.sort(java.util.Comparator.comparing(Note::getId));
            NotebookValidation.requireSame(new NotebookData(originalPages, original), new NotebookData(service.getPages(), current));
            var reopened = new NotebookService(NotebookMigrator.open(folder));
            check(noteIds(reopened, "child").equals(Arrays.asList(second, "note", third)), "restart lost order");
            String last = reopened.addNote("child", "last", "", "", "").getId();
            check(noteIds(reopened, "child").equals(Arrays.asList(second, "note", third, last)), "append after restart failed");
            NotebookData before = disk(folder);
            for (String[] args2 : Arrays.asList(new String[]{"note", "othernote", "before"},
                    new String[]{"missing", "note", "after"}, new String[]{"note", second, "wrong"})) {
                boolean rejected = false;
                try { reopened.reorderNote(args2[0], args2[1], args2[2]); }
                catch (IllegalArgumentException | NotebookService.NotFoundException expected) { rejected = true; }
                check(rejected, "invalid note reorder accepted");
            }
            sql(folder, "CREATE TRIGGER no_save BEFORE UPDATE ON app_meta BEGIN SELECT RAISE(ABORT,'no-op must not save'); END");
            reopened.reorderNote("note", "note", "before");
            reopened.reorderNote(second, "note", "before");
            NotebookValidation.requireSame(before, disk(folder));
        });
        for (int i = 0; i < CHANGES.length; i++) {
            final int operation = i;
            test("SQL rollback / retry / reload " + NAMES[i], folder -> failureAndRetry(folder, operation, "trigger"));
            test("DB lock / retry / reload " + NAMES[i], folder -> failureAndRetry(folder, operation, "lock"));
            test("COMMIT lock / rollback / retry " + NAMES[i], folder -> failureAndRetry(folder, operation, "commitlock"));
            if (System.getProperty("os.name").startsWith("Windows")) {
                test("read-only DB / retry / reload " + NAMES[i], folder -> failureAndRetry(folder, operation, "readonly"));
            }
        }
        test("page order / children / append / restart / unchanged relationships and notes", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            repository.save(seed());
            NotebookService service = new NotebookService(repository);
            String second = service.addPage("second child", "root").getId();
            String third = service.addPage("third child", "root").getId();
            check(siblingIds(service, "root").equals(Arrays.asList("child", second, third)), "new child was not appended");
            service.reorderPage(third, "child", "before");
            check(siblingIds(service, "root").equals(Arrays.asList(third, "child", second)), "upward child reorder failed");
            service.reorderPage(third, second, "after");
            check(siblingIds(service, "root").equals(Arrays.asList("child", second, third)), "downward child reorder failed");
            service.reorderPage("other", "root", "before");
            check(siblingIds(service, null).equals(Arrays.asList("other", "root")), "root reorder failed");
            service.reorderPage("other", "root", "after");
            check(siblingIds(service, null).equals(Arrays.asList("root", "other")), "root downward reorder failed");
            String last = service.addPage("last root", null).getId();
            check(siblingIds(service, null).equals(Arrays.asList("root", "other", last)), "new root was not appended");
            NotebookService reopened = new NotebookService(NotebookMigrator.open(folder));
            check(snapshot(service).equals(snapshot(reopened)), "order did not survive restart");
            check(siblingIds(reopened, "child").equals(Arrays.asList("grandchild")), "grandchild relationship changed");
            NotebookValidation.requireSame(new NotebookData(new ArrayList<>(), seed().getNotes()),
                    new NotebookData(new ArrayList<>(), disk(folder).getNotes()));
            for (var original : seed().getPages()) {
                var current = reopened.getPages().stream().filter(p -> p.getId().equals(original.getId())).findFirst().orElseThrow();
                check(java.util.Objects.equals(current.getParentId(), original.getParentId()) && current.getName().equals(original.getName()), "page content or parent changed");
            }
        });
        test("invalid reorders / no-op never change saved state", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            repository.save(seed());
            NotebookService service = new NotebookService(repository);
            var before = snapshot(service);
            for (String[] values : Arrays.asList(new String[]{"root", "child", "before"},
                    new String[]{"child", "other", "after"}, new String[]{"root", "other", "wrong"},
                    new String[]{"missing", "root", "before"})) {
                boolean rejected = false;
                try { service.reorderPage(values[0], values[1], values[2]); }
                catch (IllegalArgumentException | NotebookService.NotFoundException expected) { rejected = true; }
                check(rejected, "invalid reorder accepted");
                check(before.equals(snapshot(service)), "invalid reorder changed memory");
            }
            sql(folder, "CREATE TRIGGER prevent_save BEFORE UPDATE ON app_meta BEGIN SELECT RAISE(ABORT,'no-op must not save'); END");
            service.reorderPage("root", "root", "before");
            service.reorderPage("root", "other", "before");
            NotebookValidation.requireSame(seed(), disk(folder));
        });
        test("first run / empty state / no sample resurrection", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            check(repository.load().isFirstRun(), "new DB not marked first run");
            NotebookService service = new NotebookService(repository);
            check(service.getPages().size() == 2 && service.getNotes().size() == 1, "samples changed");
            for (var page : service.getPages()) service.deletePage(page.getId());
            NotebookService reopened = new NotebookService(NotebookMigrator.open(folder));
            check(reopened.getPages().isEmpty() && reopened.getNotes().isEmpty(), "empty DB resurrected samples");
        });
        test("failed first initialization / retry without duplicates", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            sql(folder, "CREATE TRIGGER fail_initial BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
            fails(() -> new NotebookService(repository));
            NotebookData empty = disk(folder);
            check(empty.isFirstRun() && empty.getPages().isEmpty() && empty.getNotes().isEmpty(), "partial initial data remained");
            sql(folder, "DROP TRIGGER fail_initial");
            NotebookService service = new NotebookService(repository);
            check(service.getPages().size() == 2 && service.getNotes().size() == 1, "retry duplicated initial data");
        });
        test("stale app cannot overwrite another app's save", folder -> {
            SqliteNotebookRepository first = NotebookMigrator.open(folder);
            first.save(seed());
            NotebookService a = new NotebookService(first);
            NotebookService b = new NotebookService(NotebookMigrator.open(folder));
            var beforeB = snapshot(b);
            a.renamePage("child", "saved by A");
            NotebookData savedByA = disk(folder);
            fails(() -> b.renamePage("child", "stale B"));
            check(beforeB.equals(snapshot(b)), "stale app changed memory");
            NotebookValidation.requireSame(savedByA, disk(folder));
        });
        test("missing DB is not silently recreated", folder -> {
            fails(() -> new SqliteNotebookRepository(folder.resolve("missing.db")).load());
            check(!Files.exists(folder.resolve("missing.db")), "missing DB recreated");
        });
        test("integrity / foreign keys / schema / settings", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            repository.save(seed());
            try (Connection connection = connect(folder); Statement sql = connection.createStatement()) {
                DatabaseSchema.check(connection);
                DatabaseSchema.checkIntegrity(connection);
                try (ResultSet rows = sql.executeQuery("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")) {
                    List<String> tables = new ArrayList<>();
                    while (rows.next()) tables.add(rows.getString(1));
                    check(tables.equals(Arrays.asList("app_meta", "attachments", "home_tasks_state", "note_blocks", "notes", "pages", "trash_attachment_refs", "trash_entries")), "unexpected tables");
                }
                try (ResultSet rows = sql.executeQuery("PRAGMA journal_mode")) {
                    check(rows.next() && rows.getString(1).equals("delete"), "journal mode is not DELETE");
                }
                sql.execute("PRAGMA foreign_keys=ON");
                boolean rejected = false;
                try { sql.executeUpdate("INSERT INTO notes(id,page_id,title,body,memo,reflection,updated_at,list_order) VALUES ('bad','missing','','','','',0,0)"); }
                catch (java.sql.SQLException expected) { rejected = true; }
                check(rejected, "invalid foreign key was accepted");
            }
            // 外部ツールが制約を無効にして壊した場合も、通常起動は停止する。
            sql(folder, "INSERT INTO notes(id,page_id,title,body,memo,reflection,updated_at,list_order) VALUES ('bad','missing','','','','',0,0)");
            fails(() -> NotebookMigrator.open(folder));
        });
        test("deleted DB on save / memory unchanged", folder -> {
            SqliteNotebookRepository repository = NotebookMigrator.open(folder);
            repository.save(seed());
            NotebookService service = new NotebookService(repository);
            var before = snapshot(service);
            Files.move(folder.resolve("notebook.db"), folder.resolve("preserved.db"));
            fails(() -> service.renamePage("child", "fail"));
            check(before.equals(snapshot(service)), "memory changed after missing DB");
            check(!Files.exists(folder.resolve("notebook.db")), "save recreated DB");
        });
        if (!System.getProperty("os.name").startsWith("Windows")) {
            System.out.println("SKIP Windows read-only file checks on this OS; SQL and lock failure checks still run");
        }
    }

    private static void failureAndRetry(Path folder, int operation, String failure) throws Exception {
        SqliteNotebookRepository repository = NotebookMigrator.open(folder);
        repository.save(seed());
        NotebookService service = new NotebookService(repository);
        if (operation == 7) service.addNote("child", "second", "body", "memo", "reflection");
        var beforeOrder = service.getNotesInListOrder();
        var before = snapshot(service);
        NotebookData savedBefore = disk(folder);
        Connection blocker = null;
        Path file = folder.resolve("notebook.db");
        try {
            if (failure.equals("trigger")) {
                sql(folder, "CREATE TRIGGER fail_save BEFORE UPDATE ON app_meta WHEN NEW.key='revision' "
                        + "BEGIN SELECT RAISE(ABORT,'intentional test failure after CRUD'); END");
            } else if (failure.equals("lock") || failure.equals("commitlock")) {
                blocker = connect(folder);
                blocker.setAutoCommit(false);
                try (Statement sql = blocker.createStatement()) {
                    if (failure.equals("lock")) sql.executeUpdate("UPDATE app_meta SET value=value WHERE key='revision'");
                    else try (ResultSet rows = sql.executeQuery("SELECT * FROM app_meta")) { check(rows.next(), "no metadata"); }
                }
            } else {
                check(file.toFile().setReadOnly(), "could not set read-only test DB");
            }
            fails(() -> CHANGES[operation].run(service));
            check(before.equals(snapshot(service)), "memory changed after failed save");
            check(beforeOrder.equals(service.getNotesInListOrder()), "note order changed after failed save");
            // ロック解除後に別接続で読み直して、DBの全項目を比較する。
        } finally {
            if (blocker != null) { blocker.rollback(); blocker.close(); }
            if (failure.equals("readonly")) check(file.toFile().setWritable(true), "could not restore permissions");
        }
        NotebookValidation.requireSame(savedBefore, disk(folder));
        if (failure.equals("trigger")) sql(folder, "DROP TRIGGER fail_save");
        CHANGES[operation].run(service);
        verifySuccess(service, operation);
        check(snapshot(service).equals(snapshot(new NotebookService(NotebookMigrator.open(folder)))), "reload differs");
    }

    private static void verifySuccess(NotebookService service, int operation) {
        check(service.getPages().size() == (operation == 0 ? 5 : operation == 2 ? 1 : 4), "wrong page count after retry");
        check(service.getNotes().size() == (operation == 3 || operation == 7 ? 4 : operation == 5 ? 2 : operation == 2 ? 1 : 3), "wrong note count after retry");
        if (operation == 0) check(service.getPages().stream().anyMatch(p -> p.getName().equals("new page") && "child".equals(p.getParentId())), "page not added");
        if (operation == 1) check(service.getPages().stream().anyMatch(p -> p.getId().equals("child") && p.getName().equals("renamed")), "page not renamed");
        if (operation == 2) {
            check(service.getPages().get(0).getId().equals("other"), "wrong page deleted");
            check(service.getNotes().get(0).getId().equals("othernote"), "wrong note deleted");
        }
        if (operation == 3) check(service.getNotes().stream().anyMatch(n -> n.getTitle().equals("new note") && n.getPageId().equals("child")
                && n.getBody().equals("body") && n.getMemo().equals("memo") && n.getReflection().equals("reflection")), "note not added");
        if (operation == 4) {
            Note n = service.getNotes().stream().filter(note -> note.getId().equals("note")).findFirst().orElseThrow();
            check(n.getPageId().equals("other") && n.getTitle().equals("updated") && n.getBody().equals("new body")
                    && n.getMemo().equals("new memo") && n.getReflection().equals("new reflection") && n.getUpdatedAt() > 100, "note not updated");
        }
        if (operation == 5) check(service.getNotes().stream().noneMatch(n -> n.getId().equals("note")), "note not deleted");
        if (operation == 6) check(siblingIds(service, null).equals(Arrays.asList("other", "root")), "order not saved after retry");
        if (operation == 7) check(service.getNotesInListOrder().get(0).getTitle().equals("second"), "note order not saved after retry");
    }

    private static List<String> noteIds(NotebookService service, String pageId) {
        List<String> ids = new ArrayList<>();
        for (Note note : service.getNotesInListOrder()) if (note.getPageId().equals(pageId)) ids.add(note.getId());
        return ids;
    }

    private static List<String> siblingIds(NotebookService service, String parent) {
        List<String> ids = new ArrayList<>();
        for (var page : service.getPages()) if (java.util.Objects.equals(parent, page.getParentId())) ids.add(page.getId());
        return ids;
    }
}
