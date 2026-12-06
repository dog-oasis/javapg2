package myobjectnote.service;

import myobjectnote.data.NotebookData;
import myobjectnote.data.NotebookRepository;
import myobjectnote.model.Note;
import myobjectnote.model.NoteBlock;
import myobjectnote.model.Page;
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

    public NotebookService(NotebookRepository repository) throws IOException {
        this.repository = repository;
        NotebookData data = repository.load();
        this.pages = data.getPages();
        this.notes = data.getNotes();
        if (data.isFirstRun()) {
            pages.add(new Page("work", "仕事", null));
            pages.add(new Page("study", "学び", null));
            notes.add(new Note(UUID.randomUUID().toString(), "study", "Javaの学習メモ",
                    "今日学んだことや、あとで調べたいことを書き留めます。\n\nここから自由に編集してください。",
                    "気になった用語：\n・クラス\n・メソッド", "次は小さなプログラムを書いて試してみる。", System.currentTimeMillis()));
            persist(pages, notes);
        }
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
        if (pageIndex(id) < 0) throw new NotFoundException("ページが見つかりません。");
        List<String> idsToDelete = new ArrayList<>();
        idsToDelete.add(id);
        for (int i = 0; i < idsToDelete.size(); i++) {
            String parent = idsToDelete.get(i);
            for (Page page : pages) if (parent.equals(page.getParentId())) idsToDelete.add(page.getId());
        }
        List<Page> nextPages = new ArrayList<>(pages);
        List<Note> nextNotes = new ArrayList<>(notes);
        nextPages.removeIf(page -> idsToDelete.contains(page.getId()));
        nextNotes.removeIf(note -> idsToDelete.contains(note.getPageId()));
        persist(nextPages, nextNotes);
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection) throws IOException {
        return addNote(pageId, title, body, memo, reflection, null);
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection, List<NoteBlock> blocks) throws IOException {
        requirePage(pageId);
        Note note = new Note(UUID.randomUUID().toString(), pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis(),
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
        requirePage(pageId);
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        boolean initialized = blocks != null || notes.get(index).hasBlocks();
        if (blocks == null) {
            blocks = new ArrayList<>();
            for (NoteBlock block : notes.get(index).getBlocks()) {
                String content = block.getId().equals("legacy-body") ? value(body) : block.getId().equals("legacy-memo") ? value(memo)
                        : block.getId().equals("legacy-reflection") ? value(reflection) : block.getContent();
                blocks.add(new NoteBlock(block.getId(), block.getType(), block.getHeading(), content, block.getAttachmentId()));
            }
        }
        Note note = new Note(id, pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis(), blocks, initialized);
        List<Note> nextNotes = new ArrayList<>(notes);
        nextNotes.set(index, note);
        persist(pages, nextNotes);
        return note;
    }

    public synchronized void deleteNote(String id) throws IOException {
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        List<Note> nextNotes = new ArrayList<>(notes);
        nextNotes.remove(index);
        persist(pages, nextNotes);
    }

    private void requirePage(String id) {
        if (id == null || findPage(id) == null) throw new IllegalArgumentException("ページが見つかりません。");
    }
    private Page findPage(String id) { for (Page page : pages) if (page.getId().equals(id)) return page; return null; }
    private int pageIndex(String id) { for (int i = 0; i < pages.size(); i++) if (pages.get(i).getId().equals(id)) return i; return -1; }
    private int noteIndex(String id) { for (int i = 0; i < notes.size(); i++) if (notes.get(i).getId().equals(id)) return i; return -1; }
    private void persist(List<Page> nextPages, List<Note> nextNotes) throws IOException {
        NotebookData next = new NotebookData(nextPages, nextNotes);
        repository.save(next);
        // 保存が成功してから、メモリ上の状態を確定する。
        pages.clear();
        pages.addAll(next.getPages());
        notes.clear();
        notes.addAll(next.getNotes());
    }
    private static String normalizeTitle(String title) { return title == null || title.isBlank() ? "無題のノート" : title.trim(); }
    private static String requireText(String text, String label) { if (text == null || text.isBlank()) throw new IllegalArgumentException(label + "を入力してください。"); return text.trim(); }
    private static String value(String text) { return text == null ? "" : text; }

    public static final class NotFoundException extends RuntimeException {
        public NotFoundException(String message) { super(message); }
    }
}
