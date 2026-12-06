package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.Page;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** TSV移行とDB保存に共通する検査。ID・全項目・順序を保護する。 */
final class NotebookValidation {
    private NotebookValidation() {}

    static void validate(NotebookData data) throws IOException {
        Map<String, Page> pages = new HashMap<>();
        for (Page page : data.getPages()) {
            if (page == null || page.getId() == null || page.getId().isEmpty() || page.getName() == null
                    || pages.putIfAbsent(page.getId(), page) != null) throw new IOException("ページIDの重複または必須項目の欠落があります。");
        }
        for (Page page : pages.values()) {
            Set<String> visited = new HashSet<>();
            Page current = page;
            while (current != null) {
                if (!visited.add(current.getId())) throw new IOException("親ページの関係が循環しています。");
                String parent = current.getParentId();
                if (parent != null && !pages.containsKey(parent)) throw new IOException("親ページが存在しません。");
                current = parent == null ? null : pages.get(parent);
            }
        }
        Set<String> ids = new HashSet<>();
        for (Note note : data.getNotes()) {
            if (note == null || note.getId() == null || note.getId().isEmpty() || !ids.add(note.getId())
                    || !pages.containsKey(note.getPageId()) || note.getTitle() == null || note.getBody() == null
                    || note.getMemo() == null || note.getReflection() == null) throw new IOException("ノートIDの重複、所属先の不正、必須項目の欠落があります。");
            Set<String> blockIds = new HashSet<>();
            if (!note.hasBlocks() && !note.getBlocks().isEmpty()) throw new IOException("項目の初期化状態が不正です。");
            for (var block : note.getBlocks()) {
                if (block == null || block.getId() == null || block.getId().isEmpty() || !blockIds.add(block.getId())
                        || block.getType() == null || block.getType().isEmpty() || block.getHeading() == null || block.getContent() == null)
                    throw new IOException("項目IDの重複または必須項目の欠落があります。");
            }
        }
    }

    static List<List<String>> values(NotebookData data) {
        List<List<String>> result = new ArrayList<>();
        for (Page p : data.getPages()) result.add(Arrays.asList("P", p.getId(), p.getName(), p.getParentId()));
        for (Note n : data.getNotes()) result.add(Arrays.asList("N", n.getId(), n.getPageId(), n.getTitle(),
                n.getBody(), n.getMemo(), n.getReflection(), Long.toString(n.getUpdatedAt())));
        return result;
    }

    static void requireSame(NotebookData expected, NotebookData actual) throws IOException {
        if (!values(expected).equals(values(actual)) || !blockValues(expected).equals(blockValues(actual))) throw new IOException("保存前後のデータが一致しません。処理を中止します。");
    }

    static List<List<String>> blockValues(NotebookData data) {
        List<List<String>> result = new ArrayList<>();
        for (Note note : data.getNotes()) {
            result.add(Arrays.asList(note.getId(), Boolean.toString(note.hasBlocks())));
            for (var block : note.getBlocks()) result.add(Arrays.asList(note.getId(), block.getId(), block.getType(), block.getHeading(), block.getContent(), block.getAttachmentId()));
        }
        return result;
    }
}
