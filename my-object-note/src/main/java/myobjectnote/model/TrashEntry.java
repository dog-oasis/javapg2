package myobjectnote.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 一度の削除で取り除いた階層と、その時の位置を保管する。 */
public final class TrashEntry {
    public static final long RETENTION_MILLIS = 30L * 24 * 60 * 60 * 1000;
    private final String id, type, rootId, originalParentId;
    private final long deletedAt;
    private final List<String> blockOrder;
    private final List<Page> pages;
    private final List<Note> notes;
    private final List<Integer> pagePositions, notePositions;

    public TrashEntry(String id, String type, String rootId, String originalParentId, long deletedAt,
                      List<Page> pages, List<Note> notes, List<Integer> pagePositions, List<Integer> notePositions) {
        this(id, type, rootId, originalParentId, deletedAt, pages, notes, pagePositions, notePositions, Collections.emptyList());
    }
    public TrashEntry(String id, String type, String rootId, String originalParentId, long deletedAt,
                      List<Page> pages, List<Note> notes, List<Integer> pagePositions, List<Integer> notePositions, List<String> blockOrder) {
        this.blockOrder = Collections.unmodifiableList(new ArrayList<>(blockOrder));
        this.id = id; this.type = type; this.rootId = rootId; this.originalParentId = originalParentId; this.deletedAt = deletedAt;
        this.pages = Collections.unmodifiableList(new ArrayList<>(pages));
        this.notes = Collections.unmodifiableList(new ArrayList<>(notes));
        this.pagePositions = Collections.unmodifiableList(new ArrayList<>(pagePositions));
        this.notePositions = Collections.unmodifiableList(new ArrayList<>(notePositions));
    }
    public String getId() { return id; }
    public String getType() { return type; }
    public String getRootId() { return rootId; }
    public String getOriginalParentId() { return originalParentId; }
    public long getDeletedAt() { return deletedAt; }
    public List<Page> getPages() { return pages; }
    public List<Note> getNotes() { return notes; }
    public List<Integer> getPagePositions() { return pagePositions; }
    public List<Integer> getNotePositions() { return notePositions; }
    public List<String> getBlockOrder() { return blockOrder; }
    public NoteBlock getBlock() { return notes.get(0).getBlocks().get(0); }
    public String getKindLabel() {
        if (!type.equals("block")) return type.equals("page") ? "ページ" : "ノート";
        switch (getBlock().getType()) {
            case "text": return "文章";
            case "image": return "画像";
            case "url": return "URL";
            case "checklist": return "チェックリスト";
            default: return "資料";
        }
    }
    public String getName() {
        if (type.equals("block")) return getBlock().getHeading().isBlank() ? getKindLabel() : getBlock().getHeading();
        return type.equals("page") ? pages.stream().filter(p -> p.getId().equals(rootId)).findFirst().orElseThrow().getName()
                : notes.stream().filter(n -> n.getId().equals(rootId)).findFirst().orElseThrow().getTitle();
    }
    public boolean isExpired(long now) { return now >= deletedAt && now - deletedAt >= RETENTION_MILLIS; }
}
