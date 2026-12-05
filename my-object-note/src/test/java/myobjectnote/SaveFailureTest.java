package myobjectnote;

import myobjectnote.data.FileNotebookRepository;
import myobjectnote.data.NotebookData;
import myobjectnote.data.NotebookRepository;
import myobjectnote.model.Note;
import myobjectnote.model.Page;
import myobjectnote.service.NotebookService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 外部ライブラリ不要。実際の保存データには触れず、一時フォルダで確認する。 */
public final class SaveFailureTest {
    private interface Change { void run(NotebookService service) throws IOException; }
    private interface IoAction { void run() throws IOException; }

    public static void main(String[] args) throws Exception {
        Change[] changes = {
            s -> s.addPage("new page", "child"),
            s -> s.renamePage("child", "renamed"),
            s -> s.deletePage("root"),
            s -> s.addNote("child", "new note", "body", "memo", "reflection"),
            s -> s.updateNote("note", "other", "updated", "new body", "new memo", "new reflection"),
            s -> s.deleteNote("note")
        };
        String[] names = {"addPage", "renamePage", "deletePage (including descendants)",
                "addNote", "updateNote", "deleteNote"};
        for (int i = 0; i < changes.length; i++) {
            checkChange(changes[i], i, false);
            System.out.println("PASS simulated save failure / retry / reload: " + names[i]);
            if (System.getProperty("os.name").startsWith("Windows")) {
                checkChange(changes[i], i, true);
                System.out.println("PASS real read-only file failure / retry / reload: " + names[i]);
            }
        }
        checkFirstRun();
        checkWriteFailure();
        if (!System.getProperty("os.name").startsWith("Windows")) {
            System.out.println("SKIP Windows read-only file checks on this OS");
        }
    }

    private static void checkChange(Change change, int operation, boolean realFailure) throws Exception {
        Path directory = Files.createTempDirectory("notebook-save-test-");
        Path file = directory.resolve("notebook.tsv");
        try {
            FileNotebookRepository storage = new FileNotebookRepository(file);
            storage.save(seed());
            FailingRepository repository = new FailingRepository(storage);
            NotebookService service = new NotebookService(repository);
            List<String> before = snapshot(service);
            byte[] savedBefore = Files.readAllBytes(file);
            if (realFailure) {
                check(file.toFile().setReadOnly(), "could not make test file read-only");
            } else {
                repository.fail = true;
            }
            try {
                expectIOException(() -> change.run(service));
                check(before.equals(snapshot(service)), "memory changed after failure");
                check(Arrays.equals(savedBefore, Files.readAllBytes(file)), "saved bytes changed after failure");
                check(before.equals(snapshot(new NotebookService(storage))), "reload changed after failure");
                checkNoTemporaryFiles(directory);
            } finally {
                if (realFailure) check(file.toFile().setWritable(true), "could not restore test file permissions");
                repository.fail = false;
            }
            // 同じ操作を再実行し、失敗した変更が後の保存に紛れ込まないことも確認する。
            change.run(service);
            verifySuccess(service, operation);
            check(snapshot(service).equals(snapshot(new NotebookService(storage))), "saved state differs from memory");
            checkNoTemporaryFiles(directory);
        } finally {
            file.toFile().setWritable(true);
            deleteTestDirectory(directory);
        }
    }

    private static NotebookData seed() {
        return new NotebookData(Arrays.asList(new Page("root", "仕事", null),
                new Page("child", "学び", "root"), new Page("grandchild", "孫", "child"),
                new Page("other", "その他", null)),
                Arrays.asList(new Note("note", "child", "タイトル", "本文\n2行目", "メモ", "感想", 100),
                        new Note("grandnote", "grandchild", "孫ノート", "", "", "", 200),
                        new Note("othernote", "other", "保持する", "", "", "", 300)));
    }

    private static void verifySuccess(NotebookService service, int operation) {
        List<Page> pages = service.getPages();
        List<Note> notes = service.getNotes();
        check(pages.size() == (operation == 0 ? 5 : operation == 2 ? 1 : 4), "unexpected page count");
        check(notes.size() == (operation == 3 ? 4 : operation == 5 ? 2 : operation == 2 ? 1 : 3), "unexpected note count");
        if (operation == 0) check(pages.stream().anyMatch(p -> p.getName().equals("new page") && "child".equals(p.getParentId())), "page not added");
        if (operation == 1) check(pages.stream().anyMatch(p -> p.getId().equals("child") && p.getName().equals("renamed")), "page not renamed");
        if (operation == 2) {
            check(pages.get(0).getId().equals("other"), "wrong page deleted");
            check(notes.get(0).getId().equals("othernote"), "wrong note deleted");
        }
        if (operation == 3) check(notes.stream().anyMatch(n -> n.getTitle().equals("new note") && n.getPageId().equals("child")), "note not added");
        if (operation == 4) check(notes.stream().anyMatch(n -> n.getId().equals("note") && n.getPageId().equals("other")
                && n.getTitle().equals("updated") && n.getBody().equals("new body")
                && n.getMemo().equals("new memo") && n.getReflection().equals("new reflection")
                && n.getUpdatedAt() > 100), "note not updated");
        if (operation == 5) check(notes.stream().noneMatch(n -> n.getId().equals("note")), "note not deleted");
    }

    private static void checkFirstRun() throws Exception {
        Path directory = Files.createTempDirectory("notebook-first-run-test-");
        try {
            FileNotebookRepository storage = new FileNotebookRepository(directory.resolve("notebook.tsv"));
            FailingRepository repository = new FailingRepository(storage);
            repository.fail = true;
            expectIOException(() -> new NotebookService(repository));
            check(!Files.exists(directory.resolve("notebook.tsv")), "failed first run created saved data");
            repository.fail = false;
            NotebookService service = new NotebookService(repository);
            check(service.getPages().size() == 2 && service.getNotes().size() == 1, "initial data changed");
            check(snapshot(service).equals(snapshot(new NotebookService(storage))), "initial data not saved");
            System.out.println("PASS first-run failure / success / reload");
        } finally {
            deleteTestDirectory(directory);
        }
    }

    private static void checkWriteFailure() throws Exception {
        Path directory = Files.createTempDirectory("notebook-write-test-");
        try {
            Path blocker = directory.resolve("blocked");
            byte[] original = {1, 2, 3};
            Files.write(blocker, original);
            FileNotebookRepository storage = new FileNotebookRepository(blocker.resolve("notebook.tsv"));
            expectIOException(() -> storage.save(seed()));
            check(Arrays.equals(original, Files.readAllBytes(blocker)), "blocking file changed");
            System.out.println("PASS unwritable destination preserves existing file");
        } finally {
            deleteTestDirectory(directory);
        }
    }

    private static List<String> snapshot(NotebookService service) {
        List<String> result = new ArrayList<>();
        result.add("pages=" + service.getPages().size());
        for (Page p : service.getPages()) result.addAll(Arrays.asList(p.getId(), p.getName(), p.getParentId()));
        result.add("notes=" + service.getNotes().size());
        for (Note n : service.getNotes()) result.addAll(Arrays.asList(n.getId(), n.getPageId(), n.getTitle(),
                n.getBody(), n.getMemo(), n.getReflection(), Long.toString(n.getUpdatedAt())));
        return result;
    }

    private static void expectIOException(IoAction action) throws IOException {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("save unexpectedly succeeded");
    }

    private static void checkNoTemporaryFiles(Path directory) throws IOException {
        try (var paths = Files.list(directory)) {
            check(paths.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), "temporary file left behind");
        }
    }

    private static void deleteTestDirectory(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            Path[] files = paths.sorted(java.util.Comparator.reverseOrder()).toArray(Path[]::new);
            for (Path path : files) Files.delete(path);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class FailingRepository implements NotebookRepository {
        private final NotebookRepository delegate;
        private boolean fail;
        private FailingRepository(NotebookRepository delegate) { this.delegate = delegate; }
        public NotebookData load() throws IOException { return delegate.load(); }
        public void save(NotebookData data) throws IOException {
            if (fail) throw new IOException("intentional test failure");
            delegate.save(data);
        }
    }
}
