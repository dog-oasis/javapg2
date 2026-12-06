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
                        || block.getType() == null || block.getType().isEmpty() || block.getHeading() == null || block.getContent() == null || !myobjectnote.model.NoteBlock.validBackground(block.getBackground()))
                    throw new IOException("項目IDの重複または必須項目の欠落があります。");
                if (block.getType().equals("checklist")) { try { myobjectnote.model.Checklist.parse(block.getContent()); } catch (IllegalArgumentException exception) { throw new IOException("チェックリストを読み込めません。元データを保持します。", exception); } }
            }
        }
        Set<String> trashIds = new HashSet<>();
        Set<String> allPages = new HashSet<>(pages.keySet()), allNotes = new HashSet<>(ids);
        for (var entry : data.getTrash()) {
            if (entry == null || entry.getId() == null || entry.getId().isEmpty() || !trashIds.add(entry.getId()) || entry.getDeletedAt() < 0
                    || !("page".equals(entry.getType()) || "note".equals(entry.getType()) || "block".equals(entry.getType()))
                    || entry.getPages().size() != entry.getPagePositions().size() || entry.getNotes().size() != entry.getNotePositions().size())
                throw new IOException("ゴミ箱の管理情報が不正です。");
            for (int position : entry.getPagePositions()) if (position < 0) throw new IOException("元の位置が不正です。");
            for (int position : entry.getNotePositions()) if (position < 0) throw new IOException("元の位置が不正です。");
            if (entry.getType().equals("block")) {
                if (!entry.getPages().isEmpty() || entry.getNotes().size() != 1 || entry.getNotes().get(0).getBlocks().size() != 1
                        || !entry.getNotes().get(0).getId().equals(entry.getOriginalParentId())
                        || !entry.getBlock().getId().equals(entry.getRootId()) || entry.getBlockOrder().size() > 200
                        || new HashSet<>(entry.getBlockOrder()).size() != entry.getBlockOrder().size()
                        || entry.getBlockOrder().contains(null) || !entry.getBlockOrder().contains(entry.getRootId()))
                    throw new IOException("ゴミ箱の個別項目の管理情報が不正です。");
                Note container = entry.getNotes().get(0);
                validate(new NotebookData(List.of(new Page(container.getPageId(), "元の所属先", null)), entry.getNotes()));
                continue;
            }
            if (entry.getType().equals("page") ? entry.getPages().stream().noneMatch(p -> p.getId().equals(entry.getRootId()))
                    : !entry.getPages().isEmpty() || entry.getNotes().size() != 1 || !entry.getNotes().get(0).getId().equals(entry.getRootId()))
                throw new IOException("ゴミ箱の元の項目が不正です。");
            var snapshotPages = new ArrayList<>(entry.getPages());
            Set<String> snapshotIds = new HashSet<>();
            for (Page page : snapshotPages) {
                if (!allPages.add(page.getId())) throw new IOException("ゴミ箱と通常のページのIDが重複しています。");
                snapshotIds.add(page.getId());
            }
            if (entry.getType().equals("page")) {
                Map<String, Page> tree = new HashMap<>(); for (Page page : entry.getPages()) tree.put(page.getId(), page);
                for (Page page : entry.getPages()) {
                    Page current = page; Set<String> seen = new HashSet<>();
                    while (!current.getId().equals(entry.getRootId())) {
                        if (!seen.add(current.getId()) || !tree.containsKey(current.getParentId())) throw new IOException("ゴミ箱のページ階層が不正です。");
                        current = tree.get(current.getParentId());
                    }
                    if (!java.util.Objects.equals(current.getParentId(), entry.getOriginalParentId())) throw new IOException("ゴミ箱の元の所属先が不正です。");
                }
                for (Note note : entry.getNotes()) if (!snapshotIds.contains(note.getPageId())) throw new IOException("ゴミ箱のノートの所属先が不正です。");
            } else if (!java.util.Objects.equals(entry.getNotes().get(0).getPageId(), entry.getOriginalParentId())) throw new IOException("ゴミ箱の元の所属先が不正です。");
            // 元の親が既に完全削除されていても、保管内容を検査・復元できる。
            Set<String> external = new HashSet<>();
            for (Page page : entry.getPages()) if (page.getParentId() != null && !snapshotIds.contains(page.getParentId())) external.add(page.getParentId());
            for (Note note : entry.getNotes()) {
                if (!allNotes.add(note.getId())) throw new IOException("ゴミ箱と通常のノートのIDが重複しています。");
                if (!snapshotIds.contains(note.getPageId())) external.add(note.getPageId());
            }
            for (String id : external) snapshotPages.add(new Page(id, "元の所属先", null));
            validate(new NotebookData(snapshotPages, entry.getNotes()));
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
        if (expected.getTrash().size() != actual.getTrash().size()) throw new IOException("ゴミ箱の件数が一致しません。");
        for (int i = 0; i < expected.getTrash().size(); i++) if (!Arrays.equals(TrashCodec.encode(expected.getTrash().get(i)), TrashCodec.encode(actual.getTrash().get(i))))
            throw new IOException("ゴミ箱の保存内容が一致しません。");
    }

    static List<List<String>> blockValues(NotebookData data) {
        List<List<String>> result = new ArrayList<>();
        for (Note note : data.getNotes()) {
            result.add(Arrays.asList(note.getId(), Boolean.toString(note.hasBlocks())));
            for (var block : note.getBlocks()) result.add(Arrays.asList(note.getId(), block.getId(), block.getType(), block.getHeading(), block.getContent(), block.getAttachmentId(), block.getBackground()));
        }
        return result;
    }
}
