package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.Page;
import myobjectnote.service.NotebookService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class TestSupport {
    interface Action { void run() throws Exception; }
    interface DirectoryTest { void run(Path folder) throws Exception; }
    private TestSupport() {}

    static NotebookData seed() {
        // 子→親の順序、同じ更新日時、Unicode、空文字、SQLの引用符も検査する。
        return new NotebookData(Arrays.asList(new Page("grandchild", "孫", "child"),
                new Page("child", "学び", "root"), new Page("root", "仕事", null), new Page("other", "その他", null)),
                Arrays.asList(new Note("note", "child", "日本語 🐦 ' \"", "本文\n2行目\tタブ", "", "感想", 100),
                        new Note("grandnote", "grandchild", "孫ノート", "'); DROP TABLE notes; --", "", "", 100),
                        new Note("othernote", "other", "保持する", "", "メモ", "", 300)));
    }

    static void test(String name, DirectoryTest test) throws Exception {
        Path folder = Files.createTempDirectory("my-object-note-test-");
        try {
            test.run(folder);
            System.out.println("PASS " + name);
        } finally {
            // Files.createTempDirectoryが返したテスト専用ディレクトリだけを削除する。
            try (var paths = Files.walk(folder)) {
                Path[] files = paths.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
                for (Path file : files) {
                    file.toFile().setWritable(true);
                    Files.delete(file);
                }
            }
        }
    }

    static void check(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }

    static void fails(Action action) throws Exception {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("IOException was expected");
    }

    static List<List<String>> snapshot(NotebookService service) {
        return NotebookValidation.values(new NotebookData(service.getPages(), service.getNotes()));
    }

    static Connection connect(Path folder) throws SQLException {
        return DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("notebook.db").toAbsolutePath());
    }

    static void sql(Path folder, String command) throws SQLException {
        try (Connection connection = connect(folder); Statement sql = connection.createStatement()) { sql.execute(command); }
    }

    static NotebookData disk(Path folder) throws IOException {
        return new SqliteNotebookRepository(folder.resolve("notebook.db")).load();
    }
}
