package myobjectnote.data;

import myobjectnote.model.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;

/** Javaオブジェクトのデシリアライズを使わない、版番号付きの保管形式。 */
public final class TrashCodec {
    private TrashCodec() {}
    private static void text(DataOutputStream out, String value) throws IOException {
        if (value == null) { out.writeInt(-1); return; }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8); out.writeInt(bytes.length); out.write(bytes);
    }
    private static String text(DataInputStream input) throws IOException {
        int size = input.readInt();
        if (size == -1) return null;
        if (size < 0 || size > 16 * 1024 * 1024 || size > input.available()) throw new IOException("ゴミ箱の文字データが不正です。");
        return new String(input.readNBytes(size), StandardCharsets.UTF_8);
    }
    private static int count(DataInputStream input) throws IOException {
        int count = input.readInt();
        if (count < 0 || count > 100_000) throw new IOException("ゴミ箱の項目数が不正です。");
        return count;
    }
    public static byte[] encode(TrashEntry entry) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            boolean colors = entry.getNotes().stream().flatMap(note -> note.getBlocks().stream()).anyMatch(block -> !block.getBackground().isEmpty());
            out.writeInt(colors ? 3 : entry.getType().equals("block") ? 2 : 1); text(out, entry.getId()); text(out, entry.getType()); text(out, entry.getRootId()); text(out, entry.getOriginalParentId()); out.writeLong(entry.getDeletedAt());
            out.writeInt(entry.getPages().size());
            for (int i = 0; i < entry.getPages().size(); i++) {
                Page page = entry.getPages().get(i); out.writeInt(entry.getPagePositions().get(i));
                text(out, page.getId()); text(out, page.getName()); text(out, page.getParentId());
            }
            out.writeInt(entry.getNotes().size());
            for (int i = 0; i < entry.getNotes().size(); i++) {
                Note note = entry.getNotes().get(i); out.writeInt(entry.getNotePositions().get(i));
                text(out, note.getId()); text(out, note.getPageId()); text(out, note.getTitle()); text(out, note.getBody());
                text(out, note.getMemo()); text(out, note.getReflection()); out.writeLong(note.getUpdatedAt()); out.writeBoolean(note.hasBlocks());
                out.writeInt(note.getBlocks().size());
                for (NoteBlock block : note.getBlocks()) {
                    text(out, block.getId()); text(out, block.getType()); text(out, block.getHeading()); text(out, block.getContent()); text(out, block.getAttachmentId());
                    if (colors) text(out, block.getBackground());
                }
            }
            if (entry.getType().equals("block")) {
                out.writeInt(entry.getBlockOrder().size());
                for (String blockId : entry.getBlockOrder()) text(out, blockId);
            }
        }
        return bytes.toByteArray();
    }
    public static TrashEntry decode(byte[] bytes) throws IOException {
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes))) {
            int version = input.readInt();
            if (version != 1 && version != 2 && version != 3) throw new IOException("未対応のゴミ箱データです。");
            String id = text(input), type = text(input), rootId = text(input), parentId = text(input); long deletedAt = input.readLong();
            var pages = new ArrayList<Page>(); var pagePositions = new ArrayList<Integer>();
            int pageCount = count(input);
            for (int i = 0; i < pageCount; i++) { pagePositions.add(input.readInt()); pages.add(new Page(text(input), text(input), text(input))); }
            var notes = new ArrayList<Note>(); var notePositions = new ArrayList<Integer>();
            int noteCount = count(input);
            for (int i = 0; i < noteCount; i++) {
                notePositions.add(input.readInt());
                String noteId = text(input), pageId = text(input), title = text(input), body = text(input), memo = text(input), reflection = text(input);
                long updatedAt = input.readLong(); boolean initialized = input.readBoolean();
                var blocks = new ArrayList<NoteBlock>(); int blockCount = count(input);
                for (int j = 0; j < blockCount; j++) blocks.add(new NoteBlock(text(input), text(input), text(input), text(input), text(input), version == 3 ? text(input) : ""));
                notes.add(new Note(noteId, pageId, title, body, memo, reflection, updatedAt, blocks, initialized));
            }
            var order = new ArrayList<String>();
            if (version == 2 || (version == 3 && type.equals("block"))) { int size = count(input); for (int i = 0; i < size; i++) order.add(text(input)); }
            if (input.available() != 0) throw new IOException("ゴミ箱に余分なデータがあります。");
            return new TrashEntry(id, type, rootId, parentId, deletedAt, pages, notes, pagePositions, notePositions, order);
        } catch (RuntimeException exception) { throw new IOException("ゴミ箱を読み込めません。上書きせず停止します。", exception); }
    }
}
