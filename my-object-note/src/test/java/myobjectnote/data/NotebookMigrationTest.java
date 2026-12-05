package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.Page;
import myobjectnote.service.NotebookService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import static myobjectnote.data.TestSupport.*;

public final class NotebookMigrationTest {
    public static void main(String[] args) throws Exception {
        test("TSV backup / every field / order / repeat migration / DB takes priority", folder -> {
            Path tsv = folder.resolve("notebook.tsv");
            new FileNotebookRepository(tsv).save(seed());
            byte[] original = Files.readAllBytes(tsv);
            NotebookData loaded = NotebookMigrator.open(folder).load();
            NotebookValidation.requireSame(seed(), loaded);
            check(!loaded.isFirstRun(), "migrated data marked first run");
            try (var connection = connect(folder); var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT key,value FROM app_meta WHERE key LIKE 'migration_%' ORDER BY key")) {
                check(rows.next() && rows.getString(1).equals("migration_completed_at"), "missing migration timestamp");
                java.time.Instant.parse(rows.getString(2));
                check(rows.next() && rows.getString(1).equals("migration_source_sha256")
                        && rows.getString(2).matches("[0-9a-f]{64}") && !rows.next(), "missing source checksum");
            }
            check(Arrays.equals(original, Files.readAllBytes(tsv)), "original TSV changed");
            try (var backups = Files.list(folder.resolve("backups"))) {
                Path[] files = backups.toArray(Path[]::new);
                check(files.length == 1 && Arrays.equals(original, Files.readAllBytes(files[0])), "backup bytes differ");
            }
            NotebookValidation.requireSame(seed(), NotebookMigrator.open(folder).load());
            try (var backups = Files.list(folder.resolve("backups"))) { check(backups.count() == 1, "migration repeated"); }
            // DBができた後に古いTSVが変わっても、DBに再取り込みしない。
            Files.writeString(tsv, "broken TSV", StandardCharsets.UTF_8);
            NotebookValidation.requireSame(seed(), NotebookMigrator.open(folder).load());
        });
        test("empty TSV remains empty without samples", folder -> {
            Files.writeString(folder.resolve("notebook.tsv"), "# empty notebook\n");
            NotebookService service = new NotebookService(NotebookMigrator.open(folder));
            check(service.getPages().isEmpty() && service.getNotes().isEmpty(), "empty TSV got sample data");
        });
        invalid("duplicate page IDs", new NotebookData(Arrays.asList(new Page("p", "a", null), new Page("p", "b", null)), new ArrayList<>()));
        invalid("missing parent", new NotebookData(Arrays.asList(new Page("p", "a", "missing")), new ArrayList<>()));
        invalid("parent cycle", new NotebookData(Arrays.asList(new Page("p", "a", "q"), new Page("q", "b", "p")), new ArrayList<>()));
        invalid("duplicate note IDs", new NotebookData(Arrays.asList(new Page("p", "a", null)),
                Arrays.asList(new Note("n", "p", "", "", "", "", 1), new Note("n", "p", "", "", "", "", 2))));
        invalid("orphan note", new NotebookData(new ArrayList<>(), Arrays.asList(new Note("n", "missing", "", "", "", "", 1))));
        test("malformed TSV stops without modification", folder -> {
            byte[] bytes = "P\t%%%\t\t%%%\n".getBytes(StandardCharsets.UTF_8);
            Files.write(folder.resolve("notebook.tsv"), bytes);
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(bytes, Files.readAllBytes(folder.resolve("notebook.tsv"))), "malformed TSV changed");
            check(!Files.exists(folder.resolve("notebook.db")), "invalid TSV created production DB");
        });
        test("backup failure stops before creating DB", folder -> {
            new FileNotebookRepository(folder.resolve("notebook.tsv")).save(seed());
            byte[] original = Files.readAllBytes(folder.resolve("notebook.tsv"));
            Files.writeString(folder.resolve("backups"), "blocking file");
            fails(() -> NotebookMigrator.open(folder));
            check(!Files.exists(folder.resolve("notebook.db")), "DB created despite backup failure");
            check(Arrays.equals(original, Files.readAllBytes(folder.resolve("notebook.tsv"))), "TSV changed");
        });
        test("migration SQL failure rolls back tables and rows together", folder -> {
            Path tsv = folder.resolve("notebook.tsv");
            new FileNotebookRepository(tsv).save(seed());
            byte[] original = Files.readAllBytes(tsv);
            Path staging = Files.createTempFile(folder, "migration-test-", ".tmp");
            var metadata = new java.util.HashMap<String, String>();
            metadata.put("intentional_not_null_failure", null);
            // データ登録後の管理情報登録でエラーを起こし、DDLも含めて取り消されるか確認。
            fails(() -> new SqliteNotebookRepository(staging).initialize(seed(), metadata, true));
            try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + staging);
                 var sql = connection.createStatement();
                 var rows = sql.executeQuery("SELECT count(*) FROM sqlite_master WHERE type='table'")) {
                check(rows.next() && rows.getInt(1) == 0, "partial migration tables remained");
            }
            check(!Files.exists(folder.resolve("notebook.db")), "failed migration adopted a DB");
            check(Arrays.equals(original, Files.readAllBytes(tsv)), "failed migration changed TSV");
            NotebookValidation.requireSame(seed(), NotebookMigrator.open(folder).load());
        });
        for (String kind : Arrays.asList("corrupt", "empty", "unknown SQLite", "future schema")) {
            test("existing " + kind + " DB is preserved", folder -> {
                new FileNotebookRepository(folder.resolve("notebook.tsv")).save(seed());
                Path db = folder.resolve("notebook.db");
                if (kind.equals("future schema")) {
                    Files.delete(folder.resolve("notebook.tsv"));
                    NotebookMigrator.open(folder);
                    sql(folder, "PRAGMA user_version=999");
                    new FileNotebookRepository(folder.resolve("notebook.tsv")).save(seed());
                } else if (kind.equals("unknown SQLite")) {
                    sql(folder, "CREATE TABLE other (id INTEGER)");
                } else {
                    Files.write(db, kind.equals("empty") ? new byte[0] : "not a database".getBytes(StandardCharsets.UTF_8));
                }
                byte[] original = Files.readAllBytes(db);
                fails(() -> NotebookMigrator.open(folder));
                check(Arrays.equals(original, Files.readAllBytes(db)), "existing DB modified");
                check(!Files.exists(folder.resolve("backups")), "existing DB triggered TSV reimport");
            });
        }
        test("simultaneous migration is rejected", folder -> {
            try (var channel = java.nio.channels.FileChannel.open(folder.resolve("migration.lock"),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
                 var lock = channel.lock()) {
                fails(() -> NotebookMigrator.open(folder));
                check(!Files.exists(folder.resolve("notebook.db")), "second migration created DB");
            }
        });
    }

    private static void invalid(String name, NotebookData data) throws Exception {
        test("invalid migration: " + name, folder -> {
            Path tsv = folder.resolve("notebook.tsv");
            new FileNotebookRepository(tsv).save(data);
            byte[] bytes = Files.readAllBytes(tsv);
            fails(() -> NotebookMigrator.open(folder));
            check(Arrays.equals(bytes, Files.readAllBytes(tsv)), "invalid data changed");
            check(!Files.exists(folder.resolve("notebook.db")), "invalid data became production DB");
        });
    }
}
