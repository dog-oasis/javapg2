package myobjectnote.data;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.regex.Pattern;
import static myobjectnote.data.TestSupport.*;

/** 実際の起動スクリプトを、空白を含むテスト専用フォルダで実行する。 */
public final class NotebookHttpTest {
    public static void main(String[] args) throws Exception {
        test("startup script / HTTP CRUD / HTTP failure / restart / unchanged static files", folder -> {
            Path project = folder.resolve("project with spaces");
            Files.createDirectories(project);
            copyTree(Path.of("src/main"), project.resolve("src/main"));
            copyTree(Path.of("lib"), project.resolve("lib"));
            Files.copy(Path.of("run.bat"), project.resolve("run.bat"));
            Files.copy(Path.of("run.sh"), project.resolve("run.sh"));
            Path dataFolder = project.resolve("data");
            new FileNotebookRepository(dataFolder.resolve("notebook.tsv")).save(seed());
            int port;
            try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            Process process = start(project, port);
            try {
                waitForStartup(process, client, port, project);
                for (String resource : Arrays.asList("index.html", "styles.css", "app.js", "images/shimaenaga.svg")) {
                    HttpResponse<byte[]> response = client.send(HttpRequest.newBuilder(uri(port, "/" + resource)).build(), HttpResponse.BodyHandlers.ofByteArray());
                    check(response.statusCode() == 200 && Arrays.equals(response.body(),
                            Files.readAllBytes(project.resolve("src/main/resources/public").resolve(resource))), "static file changed: " + resource);
                }
                String page = id(post(client, port, "/api/pages", 201, "name", "HTTP 日本語"));
                String beforeOrderFailure = get(client, port, "/api/bootstrap");
                post(client, port, "/api/pages/reorder", 400, "id", "child", "targetId", "other", "position", "before");
                check(beforeOrderFailure.equals(get(client, port, "/api/bootstrap")), "cross-level reorder changed data");
                sql(dataFolder, "CREATE TRIGGER order_fail BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
                post(client, port, "/api/pages/reorder", 500, "id", page, "targetId", "root", "position", "before");
                check(beforeOrderFailure.equals(get(client, port, "/api/bootstrap")), "failed reorder changed memory");
                sql(dataFolder, "DROP TRIGGER order_fail");
                post(client, port, "/api/pages/reorder", 200, "id", page, "targetId", "root", "position", "before");
                check(disk(dataFolder).getPages().stream().filter(p -> p.getParentId() == null).findFirst().orElseThrow().getId().equals(page), "HTTP order not persisted");
                String child = id(post(client, port, "/api/pages", 201, "name", "child", "parentId", page));
                post(client, port, "/api/pages/rename", 200, "id", page, "name", "renamed via HTTP");
                String note = id(post(client, port, "/api/notes", 201, "pageId", child, "title", "HTTP note", "body", "本文\n🐦", "memo", "メモ", "reflection", "感想"));
                HttpResponse<String> uploaded = client.send(HttpRequest.newBuilder(uri(port, "/api/attachments?name=screen.png"))
                        .header("Content-Type", "image/png").POST(HttpRequest.BodyPublishers.ofByteArray(NotebookBlocksTest.image())).build(), HttpResponse.BodyHandlers.ofString());
                check(uploaded.statusCode() == 201, "image upload failed");
                String attachment = id(uploaded.body());
                var imageResponse = client.send(HttpRequest.newBuilder(uri(port, "/attachments/" + attachment)).build(), HttpResponse.BodyHandlers.ofByteArray());
                check(imageResponse.statusCode() == 200 && Arrays.equals(imageResponse.body(), NotebookBlocksTest.image()), "image preview changed bytes");
                post(client, port, "/api/notes/update", 200, "id", note, "pageId", child, "title", "HTTP note", "body", "本文\n🐦", "memo", "メモ", "reflection", "感想",
                        "blockCount", "3", "block.0.id", "legacy-body", "block.0.type", "text", "block.0.heading", "自由な本文", "block.0.content", "本文\n🐦",
                        "block.1.id", "picture", "block.1.type", "image", "block.1.heading", "スクリーンショット", "block.1.attachmentId", attachment,
                        "block.2.id", "url", "block.2.type", "url", "block.2.content", "https://example.com");
                String beforeInvalidBlock = get(client, port, "/api/bootstrap");
                post(client, port, "/api/notes/update", 400, "id", note, "pageId", child, "blockCount", "1", "block.0.id", "url", "block.0.type", "url", "block.0.content", "javascript:alert(1)");
                post(client, port, "/api/notes/update", 400, "id", note, "pageId", child, "blockCount", "1", "block.0.id", "picture", "block.0.type", "image", "block.0.attachmentId", "missing");
                check(beforeInvalidBlock.equals(get(client, port, "/api/bootstrap")), "invalid blocks changed saved note");
                String secondNote = id(post(client, port, "/api/notes", 201, "pageId", child, "title", "second HTTP note"));
                String noteOrderBefore = get(client, port, "/api/bootstrap");
                post(client, port, "/api/notes/reorder", 400, "id", note, "targetId", "othernote", "position", "before");
                post(client, port, "/api/notes/reorder", 404, "id", "missing", "targetId", note, "position", "before");
                post(client, port, "/api/notes/reorder", 400, "id", secondNote, "targetId", note, "position", "wrong");
                check(noteOrderBefore.equals(get(client, port, "/api/bootstrap")), "invalid note reorder changed data");
                sql(dataFolder, "CREATE TRIGGER note_order_fail BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
                post(client, port, "/api/notes/reorder", 500, "id", secondNote, "targetId", note, "position", "before");
                check(noteOrderBefore.equals(get(client, port, "/api/bootstrap")), "failed note reorder changed order");
                sql(dataFolder, "DROP TRIGGER note_order_fail");
                post(client, port, "/api/notes/reorder", 200, "id", secondNote, "targetId", note, "position", "before");
                check(disk(dataFolder).getNotes().stream().filter(n -> n.getPageId().equals(child)).findFirst().orElseThrow().getId().equals(secondNote), "HTTP note order not persisted");
                String reordered = get(client, port, "/api/bootstrap");
                stop(process);
                process = start(project, port);
                waitForStartup(process, client, port, project);
                check(reordered.equals(get(client, port, "/api/bootstrap")), "restart lost note order");
                post(client, port, "/api/notes/delete", 200, "id", secondNote);
                // 同じIDの所属先を変更する。別ページ・孫ページも選べ、内容と件数を保つ。
                int noteCount = disk(dataFolder).getNotes().size();
                for (String destination : Arrays.asList("other", "grandchild", child)) {
                    post(client, port, "/api/notes/update", 200, "id", note, "pageId", destination,
                            "title", "HTTP note", "body", "本文\n🐦", "memo", "メモ", "reflection", "感想");
                    NotebookData moved = disk(dataFolder);
                    check(moved.getNotes().size() == noteCount, "move duplicated a note");
                    var movedNote = moved.getNotes().stream().filter(n -> n.getId().equals(note)).findFirst().orElseThrow();
                    check(movedNote.getPageId().equals(destination) && movedNote.getTitle().equals("HTTP note")
                            && movedNote.getBody().equals("本文\n🐦") && movedNote.getMemo().equals("メモ")
                            && movedNote.getReflection().equals("感想"), "move changed contents");
                }
                String beforeInvalid = get(client, port, "/api/bootstrap");
                post(client, port, "/api/notes/update", 400, "id", note, "pageId", "missing-page", "title", "invalid");
                check(beforeInvalid.equals(get(client, port, "/api/bootstrap")), "invalid move changed memory");
                post(client, port, "/api/notes/update", 200, "id", note, "pageId", child, "title", "updated HTTP note", "body", "new body", "memo", "new memo", "reflection", "new reflection");
                String before = get(client, port, "/api/bootstrap");
                check(before.contains("updated HTTP note") && before.contains("renamed via HTTP"), "CRUD did not reach bootstrap");
                NotebookData saved = disk(dataFolder);
                sql(dataFolder, "CREATE TRIGGER http_fail BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
                post(client, port, "/api/notes/update", 500, "id", note, "pageId", "other", "title", "must not remain", "body", "failed");
                check(before.equals(get(client, port, "/api/bootstrap")), "failed HTTP save changed memory");
                NotebookValidation.requireSame(saved, disk(dataFolder));
                sql(dataFolder, "DROP TRIGGER http_fail");
                post(client, port, "/api/notes/update", 200, "id", note, "pageId", "grandchild",
                        "title", "updated HTTP note", "body", "new body", "memo", "new memo", "reflection", "new reflection");
                String afterMove = get(client, port, "/api/bootstrap");
                stop(process);
                process = start(project, port);
                waitForStartup(process, client, port, project);
                check(afterMove.equals(get(client, port, "/api/bootstrap")), "move was lost after server restart");
                Process backupProcess = System.getProperty("os.name").startsWith("Windows")
                        ? new ProcessBuilder("cmd.exe", "/d", "/c", "run.bat", "--backup").directory(project.toFile()).redirectErrorStream(true).redirectOutput(project.resolve("test-backup.log").toFile()).start()
                        : new ProcessBuilder("sh", "run.sh", "--backup").directory(project.toFile()).redirectErrorStream(true).redirectOutput(project.resolve("test-backup.log").toFile()).start();
                try {
                    check(backupProcess.waitFor(60, java.util.concurrent.TimeUnit.SECONDS) && backupProcess.exitValue() == 0,
                            "backup command failed: " + new String(Files.readAllBytes(project.resolve("test-backup.log")), StandardCharsets.UTF_8));
                    try (var backups = Files.list(dataFolder.resolve("backups"))) {
                        var complete = backups.filter(path -> Files.exists(path.resolve("COMPLETE.txt"))).findFirst().orElseThrow();
                        NotebookValidation.requireSame(disk(dataFolder), new SqliteNotebookRepository(complete.resolve("notebook.db")).load());
                        check(Arrays.equals(new AttachmentStore(complete).read(new AttachmentStore(complete).find(attachment)), NotebookBlocksTest.image()), "backup command lost image");
                    }
                } finally { if (backupProcess.isAlive()) stop(backupProcess); }
                post(client, port, "/api/notes/delete", 200, "id", note);
                String cascadeNote = id(post(client, port, "/api/notes", 201, "pageId", child, "title", "cascade note"));
                post(client, port, "/api/pages/delete", 200, "id", page);
                String after = get(client, port, "/api/bootstrap");
                check(!after.contains(page) && !after.contains(child) && !after.contains(note) && !after.contains(cascadeNote), "cascade delete failed");
                var currentData = disk(dataFolder);
                NotebookValidation.requireSame(seed(), new NotebookData(currentData.getPages(), currentData.getNotes()));
                check(!currentData.getTrash().isEmpty(), "deleted notes/pages were not retained in trash");
                stop(process);
                process = start(project, port);
                waitForStartup(process, client, port, project);
                check(after.equals(get(client, port, "/api/bootstrap")), "restart changed saved data");
                String trashNote = id(post(client, port, "/api/notes", 201, "pageId", "other", "title", "trash HTTP", "body", "saved body"));
                post(client, port, "/api/notes/delete", 200, "id", trashNote, "title", "unsaved title", "body", "unsaved body");
                String trashId = disk(dataFolder).getTrash().stream().filter(entry -> entry.getRootId().equals(trashNote)).findFirst().orElseThrow().getId();
                String trashJson = get(client, port, "/api/trash");
                check(trashJson.contains("unsaved title") && trashJson.contains("remainingDays\":30") && trashJson.contains("\"bytes\":"), "trash summary missing");
                check(trashJson.contains("\"location\":\"その他 ＞ unsaved title\"") && trashJson.contains("unsaved body")
                        && trashJson.contains("\"attachments\":[") && trashJson.contains("screen.png")
                        && trashJson.contains("https://example.com") && trashJson.contains("\"pages\":[{"), "trash preview content or ownership missing");
                NotebookData beforeViewing = disk(dataFolder);
                byte[] beforeViewingDatabase = Files.readAllBytes(dataFolder.resolve("notebook.db"));
                check(trashJson.equals(get(client, port, "/api/trash")), "preview changed on repeated view");
                NotebookValidation.requireSame(beforeViewing, disk(dataFolder));
                check(Arrays.equals(beforeViewingDatabase, Files.readAllBytes(dataFolder.resolve("notebook.db"))), "viewing trash changed SQLite");
                post(client, port, "/api/trash/delete", 400, "id", trashId);
                check(trashJson.equals(get(client, port, "/api/trash")), "unconfirmed purge changed trash");
                post(client, port, "/api/trash/restore", 400, "id", trashId, "destination", "missing");
                post(client, port, "/api/trash/restore", 200, "id", trashId);
                check(get(client, port, "/api/bootstrap").contains("unsaved body"), "restored note lost editing");
                post(client, port, "/api/notes/delete", 200, "id", trashNote);
                trashId = disk(dataFolder).getTrash().stream().filter(entry -> entry.getRootId().equals(trashNote)).findFirst().orElseThrow().getId();
                post(client, port, "/api/trash/delete", 200, "id", trashId, "confirm", "permanent");
                post(client, port, "/api/trash/empty", 400);
                post(client, port, "/api/trash/empty", 200, "confirm", "empty");
                check(get(client, port, "/api/trash").contains("\"entries\":[],\"bytes\":0"), "empty trash failed");
                stop(process); process = start(project, port); waitForStartup(process, client, port, project);
                check(get(client, port, "/api/trash").contains("\"entries\":[],\"bytes\":0"), "restart resurrected purged items");
                byte[] pdfBytes = NotebookDocumentsTest.pdf();
                var uploadedPdf = client.send(HttpRequest.newBuilder(uri(port, "/api/documents?name=lesson.pdf"))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(pdfBytes)).build(), HttpResponse.BodyHandlers.ofString());
                check(uploadedPdf.statusCode() == 201, "PDF upload failed: " + uploadedPdf.body());
                String pdfId = id(uploadedPdf.body());
                var pdfView = client.send(HttpRequest.newBuilder(uri(port, "/attachments/" + pdfId + "?view=1")).build(), HttpResponse.BodyHandlers.ofByteArray());
                check(pdfView.statusCode() == 200 && pdfView.headers().firstValue("Content-Type").orElse("").equals("application/pdf")
                        && pdfView.headers().firstValue("Content-Disposition").orElse("").startsWith("inline") && Arrays.equals(pdfView.body(), pdfBytes), "PDF preview failed");
                var pdfDownload = client.send(HttpRequest.newBuilder(uri(port, "/attachments/" + pdfId + "?download=1")).build(), HttpResponse.BodyHandlers.ofByteArray());
                check(pdfDownload.headers().firstValue("Content-Disposition").orElse("").startsWith("attachment") && Arrays.equals(pdfDownload.body(), pdfBytes), "PDF download changed bytes");
                byte[] csv = "項目,値\nJava,100".getBytes(java.nio.charset.Charset.forName("windows-31j"));
                var uploadedCsv = client.send(HttpRequest.newBuilder(uri(port, "/api/documents?name=table.csv"))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(csv)).build(), HttpResponse.BodyHandlers.ofString());
                check(uploadedCsv.statusCode() == 201, "CSV upload failed");
                String csvId = id(uploadedCsv.body());
                check(get(client, port, "/attachments/" + csvId + "?view=1").contains("項目,値"), "Shift-JIS browser preview failed");
                var csvDownload = client.send(HttpRequest.newBuilder(uri(port, "/attachments/" + csvId + "?download=1")).build(), HttpResponse.BodyHandlers.ofByteArray());
                check(Arrays.equals(csv, csvDownload.body()), "CSV download changed encoding");
                var badUpload = client.send(HttpRequest.newBuilder(uri(port, "/api/documents?name=fake.pdf"))
                        .POST(HttpRequest.BodyPublishers.ofString("MZ program")).build(), HttpResponse.BodyHandlers.ofString());
                check(badUpload.statusCode() == 400, "disguised executable accepted");
                String documentNote = id(post(client, port, "/api/notes", 201, "pageId", "other", "title", "資料のノート", "blockCount", "2",
                        "block.0.id", "pdf", "block.0.type", "document", "block.0.heading", "授業の資料", "block.0.content", "lesson.pdf", "block.0.attachmentId", pdfId,
                        "block.1.id", "csv", "block.1.type", "document", "block.1.heading", "成績の表", "block.1.content", "table.csv", "block.1.attachmentId", csvId));
                check(get(client, port, "/api/attachments/" + pdfId).contains("\"previewable\":true"), "document metadata missing");
                post(client, port, "/api/notes/update", 400, "id", documentNote, "pageId", "other", "blockCount", "1", "block.0.id", "bad", "block.0.type", "image", "block.0.attachmentId", pdfId);
                post(client, port, "/api/notes/update", 200, "id", documentNote, "pageId", "root", "title", "Moved documents");
                post(client, port, "/api/notes/update", 200, "id", documentNote, "pageId", "root", "title", "Moved documents", "blockCount", "1",
                        "block.0.id", "csv", "block.0.type", "document", "block.0.heading", "成績の表", "block.0.content", "table.csv", "block.0.attachmentId", csvId);
                String pdfTrash = disk(dataFolder).getTrash().stream().filter(entry -> entry.getRootId().equals("pdf")).findFirst().orElseThrow().getId();
                check(get(client, port, "/api/trash").contains("lesson.pdf"), "trash lost document metadata");
                stop(process); process = start(project, port); waitForStartup(process, client, port, project);
                post(client, port, "/api/trash/restore", 200, "id", pdfTrash);
                var restoredDocuments = disk(dataFolder).getNotes().stream().filter(n -> n.getId().equals(documentNote)).findFirst().orElseThrow();
                check(restoredDocuments.getBlocks().get(0).getId().equals("pdf") && restoredDocuments.getBlocks().get(1).getId().equals("csv"), "document restore lost order");
                String clientNoteId = java.util.UUID.randomUUID().toString();
                int beforeCreation = disk(dataFolder).getNotes().size();
                String firstCreate = post(client, port, "/api/notes", 201, "clientNoteId", clientNoteId, "pageId", "other", "title", "Autosave", "body", "initial");
                post(client, port, "/api/notes", 200, "clientNoteId", clientNoteId, "pageId", "other", "title", "Autosave", "body", "initial");
                check(disk(dataFolder).getNotes().size() == beforeCreation + 1, "retry duplicated a new note");
                post(client, port, "/api/notes", 409, "clientNoteId", clientNoteId, "pageId", "other", "title", "Do not overwrite", "body", "different");
                var versionMatch = Pattern.compile("\"version\":\"([0-9a-f]+)\"").matcher(firstCreate);
                check(versionMatch.find(), "note version missing"); String version = versionMatch.group(1);
                post(client, port, "/api/notes/update", 200, "id", clientNoteId, "baseVersion", version, "pageId", "other", "title", "Autosave", "body", "newest");
                var beforeStaleSave = disk(dataFolder);
                post(client, port, "/api/notes/update", 409, "id", clientNoteId, "baseVersion", version, "pageId", "other", "title", "Old tab", "body", "stale");
                post(client, port, "/api/notes", 409, "clientNoteId", clientNoteId, "pageId", "other", "title", "Autosave", "body", "initial");
                NotebookValidation.requireSame(beforeStaleSave, disk(dataFolder));
            } finally { stop(process); }
        });
    }

    private static Process start(Path project, int port) throws IOException {
        ProcessBuilder command = System.getProperty("os.name").startsWith("Windows")
                ? new ProcessBuilder("cmd.exe", "/d", "/c", "run.bat", Integer.toString(port))
                : new ProcessBuilder("/bin/sh", "run.sh", Integer.toString(port));
        return command.directory(project.toFile()).redirectErrorStream(true)
                .redirectOutput(project.resolve("test-server.log").toFile()).start();
    }

    private static void waitForStartup(Process process, HttpClient client, int port, Path project) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline && process.isAlive()) {
            try { get(client, port, "/api/bootstrap"); return; } catch (IOException expected) { /* compilation/startup */ }
            process.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        throw new AssertionError("server did not start: " + Files.readString(project.resolve("test-server.log")));
    }

    private static void stop(Process process) throws Exception {
        if (process == null) return;
        // 自分が起動したテスト用プロセスとその子だけを終了する。
        ProcessHandle[] children = process.descendants().toArray(ProcessHandle[]::new);
        for (int i = children.length - 1; i >= 0; i--) children[i].destroy();
        process.destroy();
        process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        for (ProcessHandle child : children) if (child.isAlive()) child.destroyForcibly();
        if (process.isAlive()) process.destroyForcibly();
        process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS);
        for (ProcessHandle child : children) {
            try { child.onExit().get(5, java.util.concurrent.TimeUnit.SECONDS); }
            catch (java.util.concurrent.TimeoutException exception) { throw new IOException("test child did not stop", exception); }
        }
    }

    private static URI uri(int port, String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private static String get(HttpClient client, int port, String path) throws Exception {
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri(port, path)).timeout(Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString());
        check(response.statusCode() == 200, "GET status " + response.statusCode());
        return response.body();
    }

    private static String post(HttpClient client, int port, String path, int expected, String... fields) throws Exception {
        StringBuilder form = new StringBuilder();
        for (int i = 0; i < fields.length; i += 2) {
            if (form.length() > 0) form.append('&');
            form.append(URLEncoder.encode(fields[i], StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(fields[i + 1], StandardCharsets.UTF_8));
        }
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri(port, path)).timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(form.toString())).build(), HttpResponse.BodyHandlers.ofString());
        check(response.statusCode() == expected, "POST " + path + " expected " + expected + " got " + response.statusCode());
        return response.body();
    }

    private static String id(String json) {
        var match = Pattern.compile("\"id\":\"([^\"]+)\"").matcher(json);
        check(match.find(), "response has no id");
        return match.group(1);
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        try (var paths = Files.walk(source)) {
            for (Path path : paths.toArray(Path[]::new)) {
                Path target = destination.resolve(source.relativize(path));
                if (Files.isDirectory(path)) Files.createDirectories(target); else Files.copy(path, target);
            }
        }
    }
}
