package myobjectnote.service;

import myobjectnote.data.NotebookData;
import myobjectnote.data.NotebookRepository;
import myobjectnote.model.Note;
import myobjectnote.model.Page;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
            persist();
        }
    }

    public synchronized List<Page> getPages() { return new ArrayList<>(pages); }

    public synchronized List<Note> getNotes() {
        List<Note> result = new ArrayList<>(notes);
        result.sort(Comparator.comparingLong(Note::getUpdatedAt).reversed());
        return result;
    }

    public synchronized Page addPage(String name, String parentId) throws IOException {
        String cleanName = requireText(name, "ページ名");
        if (parentId != null && findPage(parentId) == null) throw new IllegalArgumentException("親ページが見つかりません。");
        Page page = new Page(UUID.randomUUID().toString(), cleanName, parentId);
        pages.add(page);
        persist();
        return page;
    }

    public synchronized void renamePage(String id, String name) throws IOException {
        String cleanName = requireText(name, "ページ名");
        int index = pageIndex(id);
        if (index < 0) throw new NotFoundException("ページが見つかりません。");
        Page old = pages.get(index);
        pages.set(index, new Page(old.getId(), cleanName, old.getParentId()));
        persist();
    }

    public synchronized void deletePage(String id) throws IOException {
        if (pageIndex(id) < 0) throw new NotFoundException("ページが見つかりません。");
        List<String> idsToDelete = new ArrayList<>();
        idsToDelete.add(id);
        for (int i = 0; i < idsToDelete.size(); i++) {
            String parent = idsToDelete.get(i);
            for (Page page : pages) if (parent.equals(page.getParentId())) idsToDelete.add(page.getId());
        }
        pages.removeIf(page -> idsToDelete.contains(page.getId()));
        notes.removeIf(note -> idsToDelete.contains(note.getPageId()));
        persist();
    }

    public synchronized Note addNote(String pageId, String title, String body, String memo, String reflection) throws IOException {
        requirePage(pageId);
        Note note = new Note(UUID.randomUUID().toString(), pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis());
        notes.add(note);
        persist();
        return note;
    }

    public synchronized Note updateNote(String id, String pageId, String title, String body, String memo, String reflection) throws IOException {
        requirePage(pageId);
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        Note note = new Note(id, pageId, normalizeTitle(title), value(body), value(memo), value(reflection), System.currentTimeMillis());
        notes.set(index, note);
        persist();
        return note;
    }

    public synchronized void deleteNote(String id) throws IOException {
        int index = noteIndex(id);
        if (index < 0) throw new NotFoundException("ノートが見つかりません。");
        notes.remove(index);
        persist();
    }

    private void requirePage(String id) {
        if (id == null || findPage(id) == null) throw new IllegalArgumentException("ページが見つかりません。");
    }
    private Page findPage(String id) { for (Page page : pages) if (page.getId().equals(id)) return page; return null; }
    private int pageIndex(String id) { for (int i = 0; i < pages.size(); i++) if (pages.get(i).getId().equals(id)) return i; return -1; }
    private int noteIndex(String id) { for (int i = 0; i < notes.size(); i++) if (notes.get(i).getId().equals(id)) return i; return -1; }
    private void persist() throws IOException { repository.save(new NotebookData(pages, notes)); }
    private static String normalizeTitle(String title) { return title == null || title.isBlank() ? "無題のノート" : title.trim(); }
    private static String requireText(String text, String label) { if (text == null || text.isBlank()) throw new IllegalArgumentException(label + "を入力してください。"); return text.trim(); }
    private static String value(String text) { return text == null ? "" : text; }

    public static final class NotFoundException extends RuntimeException {
        public NotFoundException(String message) { super(message); }
    }
}
