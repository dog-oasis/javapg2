package myobjectnote.service;

import myobjectnote.data.NotebookData;
import myobjectnote.data.NotebookRepository;
import myobjectnote.model.Note;
import myobjectnote.model.NoteBlock;
import myobjectnote.model.Page;
import myobjectnote.model.TrashEntry;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** 画面やHTTP通信から独立した、ページとノートの操作です。 */
public final class NotebookService {
    private final NotebookRepository repository;
    private final List<Page> pages;
    private final List<Note> notes;
    private final List<TrashEntry> trash;
    private final java.time.Clock clock;
    private String startupNotice = "";

    public NotebookService(NotebookRepository repository) throws IOException {
        this(repository, java.time.Clock.systemUTC());
    }

    public NotebookService(NotebookRepository repository, java.time.Clock clock) throws IOException {
        this.repository = repository;
        this.clock = clock;
        NotebookData data = repository.load();
        this.pages = data.getPages();
        this.notes = data.getNotes();
        this.trash = data.getTrash();
        if (data.isFirstRun()) {
            pages.add(new Page("work", "仕事", null));
            pages.add(new Page("study", "学び", null));
            notes.add(new Note(UUID.randomUUID().toString(), "study", "Javaの学習メモ",
                    "今日学んだことや、あとで調べたいことを書き留めます。\n\nここから自由に編集してください。",
                    "気になった用語：\n・クラス\n・メソッド", "次は小さなプログラムを書いて試してみる。", System.currentTimeMillis()));
            persist(pages, notes);
        }
        try {
            int count = purgeExpired();
            if (count > 0) startupNotice = "保存期限の30日を過ぎたゴミ箱の項目を" + count + "件、完全に削除しました。";
        } catch (IOException exception) {
            startupNotice = "期限切れの項目を削除できませんでした。ゴミ箱の内容は残しています。空き容量や書き込み権限を確認してください。";
        }
    }

    public synchronized List<TrashEntry> getTrash() { return new ArrayList<>(trash); }
    public synchronized String getStartupNotice() { return startupNotice; }

    public synchronized int purgeExpired() throws IOException {
        List<TrashEntry> next = new ArrayList<>(trash);
        next.removeIf(entry -> entry.isExpired(clock.millis()));
        int count = trash.size() - next.size();
        if (count > 0) persist(pages, notes, next);
        return count;
    }

    public synchronized void permanentlyDelete(String id) throws IOException {
        if (trash.stream().noneMatch(entry -> entry.getId().equals(id))) throw new NotFoundException("ゴミ箱の項目が見つかりません。");
        List<TrashEntry> next = new ArrayList<>(trash); next.removeIf(entry -> entry.getId().equals(id));
        persist(pages, notes, next);
    }

    public synchronized void emptyTrash() throws IOException {
        if (!trash.isEmpty()) persist(pages, notes, new ArrayList<>());
    }

    public synchronized void restoreTrash(String id, String destination) throws IOException {
        TrashEntry entry = trash.stream().filter(item -> item.getId().equals(id)).findFirst().orElseThrow(() -> new NotFoundException("ゴミ箱の項目が見つかりません。"));
        if (entry.getType().equals("block")) { restoreBlock(entry, destination); return; }
        String parent = destination == null ? entry.getOriginalParentId() : destination.equals("@root") ? null : destination;
        if ((parent != null && findPage(parent) == null) || (entry.getType().equals("note") && parent == null))
            throw new IllegalArgumentException("元の所属ページがありません。復元先を選んでください。");
        List<Page> nextPages = new ArrayList<>(pages); List<Note> nextNotes = new ArrayList<>(notes);
        boolean originalPlace = Objects.equals(parent, entry.getOriginalParentId());
        for (int i = 0; i < entry.getPages().size(); i++) {
            Page page = entry.getPages().get(i);
            if (page.getId().equals(entry.getRootId())) page = new Page(page.getId(), page.getName(), parent);
            nextPages.add(originalPlace ? Math.min(entry.getPagePositions().get(i), nextPages.size()) : nextPages.size(), page);
        }
        for (int i = 0; i < entry.getNotes().size(); i++) {
            Note note = entry.getNotes().get(i);
            if (entry.getType().equals("note")) note = new Note(note.getId(), parent, note.getTitle(), note.getBody(), note.getMemo(), note.getReflection(), note.getUpdatedAt(), note.getBlocks(), note.hasBlocks());
            nextNotes.add(originalPlace ? Math.min(entry.getNotePositions().get(i), nextNotes.size()) : nextNotes.size(), note);
        }
        List<TrashEntry> nextTrash = new ArrayList<>(trash); nextTrash.remove(entry);
        persist(nextPages, nextNotes, nextTrash);
    }

    public synchronized List<Page> getPages() { return new ArrayList<>(pages); }

    public synchronized List<Note> getNotes() {
        List<Note> result = new ArrayList<>(notes);
        result.sort(Comparator.comparingLong(Note::getUpdatedAt).reversed());
        return result;
    }

    public synchronized List<Note> getNotesInListOrder() { return new ArrayList<>(notes); }

    /** 同じページのノートが占める位置だけを入れ替え、内容と更新日時は変えない。 */
    public synchronized void reorderNote(String id, String targetId, String position) throws IOException {
        if (!"before".equals(position) && !"after".equals(position)) throw new IllegalArgumentException("並び替え位置が不正です。");
        int from = noteIndex(id), to = noteIndex(targetId);
        if (from < 0 || to < 0) throw new NotFoundException("ノートが見つかりません。");
        Note moving = notes.get(from), target = notes.get(to);
        if (!moving.getPageId().equals(target.getPageId())) throw new IllegalArgumentException("同じページ内で並び替えてください。");
        if (from == to) return;
        List<Note> siblings = new ArrayList<>();
        for (Note note : notes) if (note.getPageId().equals(moving.getPageId())) siblings.add(note);
        siblings.remove(moving);
        siblings.add(siblings.indexOf(target) + (position.equals("after") ? 1 : 0), moving);
        List<Note> nextNotes = new ArrayList<>(notes);
        int index = 0;
        for (int i = 0; i < nextNotes.size(); i++) {
            if (nextNotes.get(i).getPageId().equals(moving.getPageId())) nextNotes.set(i, siblings.get(index++));
        }
        if (!nextNotes.equals(notes)) persist(pages, nextNotes);
    }

    public synchronized Page addPage(String name, String parentId) throws IOException {
        String cleanName = requireText(name, "ページ名");
        if (parentId != null && findPage(parentId) == null) throw new IllegalArgumentException("親ページが見つかりません。");
        Page page = new Page(UUID.randomUUID().toString(), cleanName, parentId);
        List<Page> nextPages = new ArrayList<>(pages);
        nextPages.add(page);
        persist(nextPages, notes);
        return page;
    }

    public synchronized void renamePage(String id, String name) throws IOException {
        String cleanName = requireText(name, "ページ名");
        int index = pageIndex(id);
        if (index < 0) throw new NotFoundException("ページが見つかりません。");
        Page old = pages.get(index);
        List<Page> nextPages = new ArrayList<>(pages);
        nextPages.set(index, new Page(old.getId(), cleanName, old.getParentId()));
        persist(nextPages, notes);
    }

    /** 同じ親のページが占める位置だけを入れ替える。親IDやノートは変更しない。 */
    public synchronized void reorderPage(String id, String targetId, String position) throws IOException {
        if (!"before".equals(position) && !"after".equals(position)) throw new IllegalArgumentException("並び替え位置が不正です。");
        Page moving = findPage(id);
        Page target = findPage(targetId);
        if (moving == null || target == null) throw new NotFoundException("ページが見つかりません。");
        if (!Objects.equals(moving.getParentId(), target.getParentId())) throw new IllegalArgumentException("同じ親のページ同士で並び替えてください。");
        if (id.equals(targetId)) return;
        List<Page> siblings = new ArrayList<>();
        for (Page page : pages) if (Objects.equals(page.getParentId(), moving.getParentId())) siblings.add(page);
        siblings.remove(moving);
        int targetIndex = siblings.indexOf(target);
        siblings.add(targetIndex + (position.equals("after") ? 1 : 0), moving);
        List<Page> nextPages = new ArrayList<>(pages);
        int siblingIndex = 0;
        for (int i = 0; i < nextPages.size(); i++) {
            if (Objects.equals(nextPages.get(i).getParentId(), moving.getParentId())) nextPages.set(i, siblings.get(siblingIndex++));
        }
        if (!nextPages.equals(pages)) persist(nextPages, notes);
    }

    public synchronized void deletePage(String id) throws IOException {
        deletePage(id, null);
    }

    public synchronized void deletePage(String id, Note edited) throws IOException {
        deletePageWithDrafts(id, edited == null ? java.util.Collections.emptyList() : List.of(edited));
    }

    public synchronized void deletePageWithDrafts(String id, List<Note> editedNotes) throws IOException {
        if (pageIndex(id) < 0) throw new NotFoundException("ページが見つかりません。");
        List<String> idsToDelete = new ArrayList<>();
        idsToDelete.add(id);
        for (int i = 0; i < idsToDelete.size(); i++) {
            String parent = idsToDelete.get(i);
            for (Page page : pages) if (parent.equals(page.getParentId())) idsToDelete.add(page.getId());
        }
        List<Page> removedPages = new ArrayList<>(); List<Integer> pagePositions = new ArrayList<>();
        List<Note> removedNotes = new ArrayList<>(); List<Integer> notePositions = new ArrayList<>();
        java.util.Map<String, Note> drafts = new java.util.HashMap<>();
        for (Note edited : editedNotes) if (drafts.put(edited.getId(), edited) != null) throw new IllegalArgumentException("同じノートの下書きが重複しています。");
        for (int i = 0; i < pages.size(); i++) if (idsToDelete.contains(pages.get(i).getId())) { removedPages.add(pages.get(i)); pagePositions.add(i); }
        for (int i = 0; i < notes.size(); i++) if (idsToDelete.contains(notes.get(i).getPageId())) {
            Note note = notes.get(i); Note edited = drafts.remove(note.getId());
            removedNotes.add(edited != null ? checkedDraft(note, edited) : note); notePositions.add(i);
        }
        if (!drafts.isEmpty()) throw new IllegalArgumentException("編集中のノートが削除するページに属していません。");
        List<TrashEntry> nextTrash = new ArrayList<>(trash);
        for (Note removed : removedNotes) {
            Note original = notes.get(noteIndex(removed.getId()));
            if (removed != original && removed.hasBlocks()) collectDeletedBlocks(original, removed.getBlocks(), List.of(), nextTrash);
        }
        nextTrash.add(new TrashEntry(UUID.randomUUID().toString(), "page", id, findPage(id).getParentId(), clock.millis(), removedPages, removedNotes, pagePositions, notePositions));
        List<Page> nextPages = new ArrayList<>(pages);
        List<Note> nextNotes = new ArrayList<>(notes);
        nextPages.removeIf(page -> idsToDelete.contains(page.getId()));
        nextNotes.removeIf(note -> idsToDelete.contains(note.getPageId()));
        persist(nextPages, nextNotes, nextTrash);
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection) throws IOException {
        return addNote(pageId, title, body, memo, reflection, null);
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection, List<NoteBlock> blocks) throws IOException {
        return addNote(pageId, title, body, memo, reflection, blocks, UUID.randomUUID().toString());
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection, List<NoteBlock> blocks, String id) throws IOException {
        requirePage(pageId);
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}") || noteIndex(id) >= 0
                || trash.stream().anyMatch(entry -> entry.getNotes().stream().anyMatch(note -> note.getId().equals(id))))
            throw new IllegalArgumentException("ノートの作成情報を確認できません。入力内容を残したまま、保存を再試行してください。");
        Note note = new Note(id, pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis(),
                blocks == null ? java.util.Collections.emptyList() : blocks, blocks != null);
        List<Note> nextNotes = new ArrayList<>(notes);
        nextNotes.add(note);
        persist(pages, nextNotes);
        return note;
    }

    public synchronized Note updateNote(String id, String pageId, String title, String body, String memo, String reflection) throws IOException {
        return updateNote(id, pageId, title, body, memo, reflection, null);
    }

    public synchronized Note updateNote(String id, String pageId, String title, String body, String memo, String reflection, List<NoteBlock> blocks) throws IOException {
        return updateNote(id, pageId, title, body, memo, reflection, blocks, java.util.Collections.emptyList());
    }

    public synchronized Note updateNote(String id, String pageId, String title, String body, String memo, String reflection,
                                        List<NoteBlock> blocks, List<NoteBlock> deletedSnapshots) throws IOException {
        requirePage(pageId);
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        boolean initialized = blocks != null || notes.get(index).hasBlocks();
        if (blocks == null) {
            blocks = new ArrayList<>();
            for (NoteBlock block : notes.get(index).getBlocks()) {
                String content = block.getId().equals("legacy-body") ? value(body) : block.getId().equals("legacy-memo") ? value(memo)
                        : block.getId().equals("legacy-reflection") ? value(reflection) : block.getContent();
                blocks.add(new NoteBlock(block.getId(), block.getType(), block.getHeading(), content, block.getAttachmentId(), block.getBackground()));
            }
        }
        Note note = new Note(id, pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis(), blocks, initialized);
        List<Note> nextNotes = new ArrayList<>(notes);
        nextNotes.set(index, note);
        List<TrashEntry> nextTrash = new ArrayList<>(trash);
        if (initialized) collectDeletedBlocks(notes.get(index), blocks, deletedSnapshots, nextTrash);
        persist(pages, nextNotes, nextTrash);
        return note;
    }

    public synchronized void deleteNote(String id) throws IOException {
        deleteNote(id, null);
    }

    public synchronized void deleteNote(String id, Note edited) throws IOException {
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        List<Note> nextNotes = new ArrayList<>(notes);
        Note original = notes.get(index);
        Note removed = edited == null ? original : checkedDraft(original, edited);
        List<TrashEntry> nextTrash = new ArrayList<>(trash);
        if (edited != null && edited.hasBlocks()) collectDeletedBlocks(original, removed.getBlocks(), List.of(), nextTrash);
        nextTrash.add(new TrashEntry(UUID.randomUUID().toString(), "note", id, original.getPageId(), clock.millis(), new ArrayList<>(), List.of(removed), new ArrayList<>(), List.of(index)));
        nextNotes.remove(index);
        persist(pages, nextNotes, nextTrash);
    }

    private static List<NoteBlock> effectiveBlocks(Note note) {
        if (note.hasBlocks()) return note.getBlocks();
        return List.of(new NoteBlock("legacy-body", "text", "本文", note.getBody(), null),
                new NoteBlock("legacy-memo", "text", "メモ", note.getMemo(), null),
                new NoteBlock("legacy-reflection", "text", "感想・ふりかえり", note.getReflection(), null));
    }

    private void collectDeletedBlocks(Note original, List<NoteBlock> remaining, List<NoteBlock> snapshots, List<TrashEntry> nextTrash) {
        List<NoteBlock> before = effectiveBlocks(original);
        List<String> order = new ArrayList<>(); for (NoteBlock block : before) order.add(block.getId());
        for (int i = 0; i < before.size(); i++) {
            NoteBlock saved = before.get(i);
            if (remaining.stream().anyMatch(block -> block.getId().equals(saved.getId()))) continue;
            // Only saved IDs qualify; a newly added then removed item has no persisted content to retire.
            NoteBlock removed = snapshots.stream().filter(block -> block.getId().equals(saved.getId())).findFirst().orElse(saved);
            Note container = new Note(original.getId(), original.getPageId(), original.getTitle(), "", "", "", original.getUpdatedAt(), List.of(removed));
            nextTrash.add(new TrashEntry(UUID.randomUUID().toString(), "block", saved.getId(), original.getId(), clock.millis(),
                    List.of(), List.of(container), List.of(), List.of(i), order));
        }
    }

    private void restoreBlock(TrashEntry entry, String destination) throws IOException {
        String noteId = destination == null ? entry.getOriginalParentId() : destination;
        int index = noteIndex(noteId);
        if (index < 0) throw new IllegalArgumentException("元のノートがありません。復元先のノートを選んでください。");
        Note target = notes.get(index);
        List<NoteBlock> blocks = new ArrayList<>(effectiveBlocks(target));
        if (blocks.size() >= 200) throw new IllegalArgumentException("復元先の項目が200個に達しています。別のノートを選んでください。");
        NoteBlock block = entry.getBlock();
        int position = blocks.size();
        if (noteId.equals(entry.getOriginalParentId())) {
            List<String> order = entry.getBlockOrder(); int at = order.indexOf(entry.getRootId());
            position = Math.min(entry.getNotePositions().get(0), blocks.size());
            boolean following = false;
            for (int i = at + 1; i < order.size() && !following; i++) {
                for (int j = 0; j < blocks.size(); j++) if (blocks.get(j).getId().equals(order.get(i))) { position = j; following = true; break; }
            }
            if (!following) {
                outer: for (int i = at - 1; i >= 0; i--) for (int j = 0; j < blocks.size(); j++)
                    if (blocks.get(j).getId().equals(order.get(i))) { position = j + 1; break outer; }
            }
        }
        String restoredId = block.getId();
        if (blocks.stream().anyMatch(item -> item.getId().equals(restoredId)))
            block = new NoteBlock(UUID.randomUUID().toString(), block.getType(), block.getHeading(), block.getContent(), block.getAttachmentId(), block.getBackground());
        blocks.add(position, block);
        String body = target.getBody(), memo = target.getMemo(), reflection = target.getReflection();
        if (block.getId().equals("legacy-body")) body = block.getContent();
        if (block.getId().equals("legacy-memo")) memo = block.getContent();
        if (block.getId().equals("legacy-reflection")) reflection = block.getContent();
        Note updated = new Note(target.getId(), target.getPageId(), target.getTitle(), body, memo, reflection, clock.millis(), blocks);
        List<Note> nextNotes = new ArrayList<>(notes); nextNotes.set(index, updated);
        List<TrashEntry> nextTrash = new ArrayList<>(trash); nextTrash.remove(entry);
        persist(pages, nextNotes, nextTrash);
    }

    private Note checkedDraft(Note original, Note edited) {
        if (!original.getId().equals(edited.getId()) || !original.getPageId().equals(edited.getPageId())) throw new IllegalArgumentException("編集中のノートの所属先が不正です。");
        return new Note(original.getId(), original.getPageId(), normalizeTitle(edited.getTitle()), value(edited.getBody()), value(edited.getMemo()), value(edited.getReflection()),
                clock.millis(), edited.getBlocks(), edited.hasBlocks());
    }

    private void requirePage(String id) {
        if (id == null || findPage(id) == null) throw new IllegalArgumentException("ページが見つかりません。");
    }
    private Page findPage(String id) { for (Page page : pages) if (page.getId().equals(id)) return page; return null; }
    private int pageIndex(String id) { for (int i = 0; i < pages.size(); i++) if (pages.get(i).getId().equals(id)) return i; return -1; }
    private int noteIndex(String id) { for (int i = 0; i < notes.size(); i++) if (notes.get(i).getId().equals(id)) return i; return -1; }
    private void persist(List<Page> nextPages, List<Note> nextNotes) throws IOException {
        persist(nextPages, nextNotes, trash);
    }

    private void persist(List<Page> nextPages, List<Note> nextNotes, List<TrashEntry> nextTrash) throws IOException {
        NotebookData next = new NotebookData(nextPages, nextNotes, nextTrash, false);
        repository.save(next);
        // 保存が成功してから、メモリ上の状態を確定する。
        pages.clear();
        pages.addAll(next.getPages());
        notes.clear();
        notes.addAll(next.getNotes());
        trash.clear(); trash.addAll(next.getTrash());
    }
    private static String normalizeTitle(String title) { return title == null || title.isBlank() ? "無題のノート" : title.trim(); }
    private static String requireText(String text, String label) { if (text == null || text.isBlank()) throw new IllegalArgumentException(label + "を入力してください。"); return text.trim(); }
    private static String value(String text) { return text == null ? "" : text; }

    public static final class NotFoundException extends RuntimeException {
        public NotFoundException(String message) { super(message); }
    }
}
