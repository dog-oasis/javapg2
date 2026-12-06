package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.Page;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** UTF-8のテキストファイルを使う、標準Javaだけの保存実装です。 */
public final class FileNotebookRepository implements NotebookRepository {
    private final Path file;

    public FileNotebookRepository(Path file) {
        this.file = file;
    }

    @Override
    public NotebookData load() throws IOException {
        if (!Files.exists(file)) return new NotebookData(new ArrayList<>(), new ArrayList<>(), true);
        List<Page> pages = new ArrayList<>();
        List<Note> notes = new ArrayList<>();
        List<myobjectnote.model.TrashEntry> trash = new ArrayList<>();
        int lineNumber = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            lineNumber++;
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = line.split("\\t", -1);
            try {
                if (fields[0].equals("P") && fields.length == 4) {
                    pages.add(new Page(decode(fields[1]), decode(fields[3]), decode(fields[2]).isEmpty() ? null : decode(fields[2])));
                } else if (fields[0].equals("N") && fields.length == 8) {
                    notes.add(new Note(decode(fields[1]), decode(fields[2]), decode(fields[3]), decode(fields[4]),
                            decode(fields[5]), decode(fields[6]), Long.parseLong(fields[7])));
                } else if (fields[0].equals("T") && fields.length == 2) {
                    trash.add(TrashCodec.decode(Base64.getDecoder().decode(fields[1])));
                } else {
                    throw new IOException("形式が正しくありません");
                }
            } catch (RuntimeException | IOException exception) {
                throw new IOException("保存データの " + lineNumber + " 行目を読み込めません: " + exception.getMessage(), exception);
            }
        }
        return new NotebookData(pages, notes, trash, false);
    }

    @Override
    public void save(NotebookData data) throws IOException {
        for (Note note : data.getNotes()) if (note.hasBlocks()) throw new IOException("ブロックはSQLiteに保存してください。TSVには上書きしません。");
        Path parent = file.getParent();
        if (parent != null) Files.createDirectories(parent);
        List<String> lines = new ArrayList<>();
        lines.add("# My Object Note data v1 (tab-separated, Base64 UTF-8 fields)");
        for (Page page : data.getPages()) {
            lines.add(String.join("\t", "P", encode(page.getId()), encode(page.getParentId() == null ? "" : page.getParentId()), encode(page.getName())));
        }
        for (Note note : data.getNotes()) {
            lines.add(String.join("\t", "N", encode(note.getId()), encode(note.getPageId()), encode(note.getTitle()),
                    encode(note.getBody()), encode(note.getMemo()), encode(note.getReflection()), Long.toString(note.getUpdatedAt())));
        }
        for (var entry : data.getTrash()) lines.add("T\t" + Base64.getEncoder().encodeToString(TrashCodec.encode(entry)));
        Path temp = Files.createTempFile(file.toAbsolutePath().getParent(), "notebook-", ".tmp");
        try {
            Files.write(temp, lines, StandardCharsets.UTF_8);
            // 一括置換が使えない場合も、既存ファイルを通常の上書きで危険にさらさない。
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }
}
