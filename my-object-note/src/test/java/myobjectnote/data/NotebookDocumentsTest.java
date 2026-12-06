package myobjectnote.data;

import myobjectnote.model.*;
import myobjectnote.service.NotebookService;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import static myobjectnote.data.TestSupport.*;

/** Synthetic documents only. Source files and downloaded copies are compared byte-for-byte. */
public final class NotebookDocumentsTest {
    public static byte[] pdf() throws Exception {
        String[] objects = {"<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>", ""};
        String text = "BT /F1 18 Tf 30 130 Td (My Object Note document test) Tj ET\n";
        objects[4] = "<< /Length " + text.length() + " >>\nstream\n" + text + "endstream";
        var content = new StringBuilder("%PDF-1.4\n"); var offsets = new ArrayList<Integer>();
        for (int i = 0; i < objects.length; i++) { offsets.add(content.length()); content.append(i + 1).append(" 0 obj\n").append(objects[i]).append("\nendobj\n"); }
        int xref = content.length(); content.append("xref\n0 6\n0000000000 65535 f \n");
        for (int offset : offsets) content.append(String.format(Locale.ROOT, "%010d 00000 n \n", offset));
        return content.append("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n").toString().getBytes(StandardCharsets.US_ASCII);
    }
    public static byte[] packageFile(String... entries) throws Exception {
        var output = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(output)) {
            for (String name : entries) { zip.putNextEntry(new ZipEntry(name)); zip.write("<document>test</document>".getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); }
        }
        return output.toByteArray();
    }
    private static byte[] fixture(String extension) throws Exception {
        if (extension.equals("pdf")) return pdf();
        if (List.of("doc", "xls", "ppt").contains(extension)) return new byte[] {(byte)0xd0,(byte)0xcf,0x11,(byte)0xe0,(byte)0xa1,(byte)0xb1,0x1a,(byte)0xe1};
        if (extension.equals("rtf")) return "{\\rtf1 Hello}".getBytes(StandardCharsets.US_ASCII);
        if (extension.equals("docx")) return packageFile("[Content_Types].xml", "word/document.xml");
        if (extension.equals("xlsx")) return packageFile("[Content_Types].xml", "xl/workbook.xml");
        if (extension.equals("pptx")) return packageFile("[Content_Types].xml", "ppt/presentation.xml");
        if (extension.startsWith("od") || List.of("ott", "ots", "otp").contains(extension)) return packageFile("mimetype", "content.xml");
        if (extension.equals("epub")) return packageFile("mimetype", "META-INF/container.xml");
        if (List.of("pages", "numbers", "key").contains(extension)) return packageFile("Index/Document.iwa");
        return "資料,日本語 🐦\n1,2".getBytes(StandardCharsets.UTF_8);
    }
    private static void rejects(TestSupport.Action action) throws Exception {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("unsupported or dangerous document accepted");
    }
    private static NotebookService seeded(Path folder) throws Exception {
        var repository = NotebookMigrator.open(folder); repository.save(seed()); return new NotebookService(repository);
    }

    public static void main(String[] args) throws Exception {
        test("all supported document formats / original name and bytes / safe text previews", folder -> {
            seeded(folder); var store = new AttachmentStore(folder);
            for (String extension : DocumentFormats.extensions()) {
                byte[] bytes = fixture(extension); String name = "../資料テスト." + extension.toUpperCase(Locale.ROOT);
                var saved = store.saveDocument(name, bytes);
                check(saved.name.equals(name.substring(3)) && saved.storedName.endsWith("." + extension), "name or format changed");
                check(Arrays.equals(bytes, store.read(store.find(saved.id))), "document bytes changed: " + extension);
            }
            check(new String(DocumentFormats.textPreview("日本語,表\n1,2".getBytes(Charset.forName("windows-31j"))), StandardCharsets.UTF_8).contains("日本語,表"), "Shift-JIS preview failed");
            byte[] utf16 = "\ufeff日本語".getBytes(StandardCharsets.UTF_16LE);
            check(new String(DocumentFormats.textPreview(utf16), StandardCharsets.UTF_8).equals("日本語"), "UTF16 preview failed");
            check(DocumentFormats.textPreview(new byte[250_000]).length > 200_000, "long preview should include truncation notice");
        });
        test("dangerous extensions / disguised executable / mismatched files / macro and package limits / size and quota", folder -> {
            seeded(folder); var store = new AttachmentStore(folder);
            for (String extension : List.of("exe", "msi", "app", "com", "bat", "cmd", "sh", "ps1", "py", "js", "vbs", "jar", "lnk", "url", "html", "svg", "zip", "docm", "xlsm", "pptm"))
                rejects(() -> store.saveDocument("test." + extension, "data".getBytes()));
            rejects(() -> store.saveDocument("fake.pdf", "MZ program".getBytes()));
            rejects(() -> store.saveDocument("fake.txt", new byte[] {0x7f,0x45,0x4c,0x46}));
            rejects(() -> store.saveDocument("fake.pdf", "not pdf".getBytes()));
            rejects(() -> store.saveDocument("bad.docx", packageFile("unrelated.xml")));
            rejects(() -> store.saveDocument("macro.docx", packageFile("word/document.xml", "word/vbaProject.bin")));
            rejects(() -> store.saveDocument("program.docx", packageFile("word/document.xml", "data/run.exe")));
            var oversizedPackage = new ByteArrayOutputStream();
            try (var zip = new ZipOutputStream(oversizedPackage)) {
                zip.putNextEntry(new ZipEntry("word/document.xml")); byte[] chunk = new byte[8192];
                for (int i = 0; i <= 100 * 1024 * 1024 / chunk.length; i++) zip.write(chunk);
                zip.closeEntry();
            }
            rejects(() -> store.saveDocument("expanded.docx", oversizedPackage.toByteArray()));
            rejects(() -> store.saveDocument("large.txt", new byte[AttachmentStore.MAX_DOCUMENT_BYTES + 1]));
            rejects(() -> store.saveDocument("empty.txt", new byte[0]));
            if (Files.exists(folder.resolve("attachments")))
                try (var files = Files.list(folder.resolve("attachments"))) { check(files.count() == 0, "rejected uploads left files"); }
            var saved = store.saveDocument("small.txt", "small".getBytes());
            sql(folder, "UPDATE attachments SET byte_size=" + AttachmentStore.MAX_TOTAL_BYTES);
            rejects(() -> store.saveDocument("next.txt", "next".getBytes()));
            sql(folder, "UPDATE attachments SET byte_size=5");
            check(Arrays.equals("small".getBytes(), store.read(store.find(saved.id))), "quota failure changed existing file");
        });
        test("document save failures / retry / original bytes / backup including document trash", folder -> {
            var service = seeded(folder); var store = new AttachmentStore(folder);
            Path original = folder.resolve("original.pdf"); Files.write(original, pdf());
            sql(folder, "CREATE TRIGGER fail_doc BEFORE INSERT ON attachments BEGIN SELECT RAISE(ABORT,'test'); END");
            fails(() -> store.saveDocument("資料.pdf", Files.readAllBytes(original)));
            try (var files = Files.list(folder.resolve("attachments"))) { check(files.count() == 0, "failed upload left file"); }
            sql(folder, "DROP TRIGGER fail_doc");
            var saved = store.saveDocument("資料.pdf", Files.readAllBytes(original));
            var block = new NoteBlock("document", "document", "授業資料", saved.name, saved.id);
            var note = service.addNote("child", "Documents", "", "", "", List.of(block));
            var before = disk(folder);
            sql(folder, "CREATE TRIGGER fail_doc_save BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
            fails(() -> service.updateNote(note.getId(), "child", note.getTitle(), "", "", "", List.of()));
            NotebookValidation.requireSame(before, disk(folder));
            sql(folder, "DROP TRIGGER fail_doc_save");
            service.updateNote(note.getId(), "child", note.getTitle(), "", "", "", List.of());
            var backup = NotebookBackup.create(folder);
            NotebookValidation.requireSame(disk(folder), new SqliteNotebookRepository(backup.resolve("notebook.db")).load());
            check(Arrays.equals(pdf(), new AttachmentStore(backup).read(new AttachmentStore(backup).find(saved.id))), "backup lost document");
            var reopened = new NotebookService(NotebookMigrator.open(folder));
            reopened.restoreTrash(reopened.getTrash().get(0).getId(), null);
            check(reopened.getNotes().stream().anyMatch(n -> n.getId().equals(note.getId()) && n.getBlocks().get(0).getAttachmentId().equals(saved.id)), "restart restore lost reference");
            reopened.updateNote(note.getId(), "other", "Moved", "", "", "", List.of(block));
            check(Arrays.equals(Files.readAllBytes(original), store.read(store.find(saved.id))), "move changed file");
        });
        test("30-day document retention / shared reference / expiry rollback / source preserved", folder -> {
            var repository = NotebookMigrator.open(folder); repository.save(seed());
            Instant now = Instant.parse("2026-12-06T00:00:00Z");
            var service = new NotebookService(repository, Clock.fixed(now, ZoneOffset.UTC));
            var store = new AttachmentStore(folder); Path original = folder.resolve("original.csv"); Files.writeString(original, "a,b\n1,2");
            var saved = store.saveDocument("table.csv", Files.readAllBytes(original));
            var block = new NoteBlock("doc", "document", "表", saved.name, saved.id);
            var first = service.addNote("child", "First", "", "", "", List.of(block));
            var second = service.addNote("other", "Second", "", "", "", List.of(block));
            service.updateNote(first.getId(), "child", "First", "", "", "", List.of());
            service.permanentlyDelete(service.getTrash().get(0).getId());
            check(store.find(saved.id) != null, "shared document deleted");
            service.deleteNote(second.getId());
            check(new NotebookService(NotebookMigrator.open(folder), Clock.fixed(now.plusMillis(TrashEntry.RETENTION_MILLIS - 1), ZoneOffset.UTC)).getTrash().size() == 1, "premature expiry");
            sql(folder, "CREATE TRIGGER fail_expiry_doc BEFORE UPDATE ON app_meta WHEN NEW.key='revision' BEGIN SELECT RAISE(ABORT,'test'); END");
            var before = disk(folder);
            new NotebookService(NotebookMigrator.open(folder), Clock.fixed(now.plusMillis(TrashEntry.RETENTION_MILLIS), ZoneOffset.UTC));
            NotebookValidation.requireSame(before, disk(folder)); check(store.find(saved.id) != null, "expiry rollback lost document");
            sql(folder, "DROP TRIGGER fail_expiry_doc");
            check(new NotebookService(NotebookMigrator.open(folder), Clock.fixed(now.plusMillis(TrashEntry.RETENTION_MILLIS), ZoneOffset.UTC)).getTrash().isEmpty(), "expiry retry failed");
            check(store.find(saved.id) == null && Files.readString(original).equals("a,b\n1,2"), "expiry damaged source or kept unused copy");
        });
    }
}
