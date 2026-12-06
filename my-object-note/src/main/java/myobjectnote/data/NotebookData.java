package myobjectnote.data;

import myobjectnote.model.Note;
import myobjectnote.model.Page;
import java.util.ArrayList;
import java.util.List;

public final class NotebookData {
    private final List<Page> pages;
    private final List<Note> notes;
    private final boolean firstRun;
    private final List<myobjectnote.model.TrashEntry> trash;

    public NotebookData(List<Page> pages, List<Note> notes) {
        this(pages, notes, false);
    }

    public NotebookData(List<Page> pages, List<Note> notes, boolean firstRun) {
        this(pages, notes, java.util.Collections.emptyList(), firstRun);
    }

    public NotebookData(List<Page> pages, List<Note> notes, List<myobjectnote.model.TrashEntry> trash, boolean firstRun) {
        this.pages = new ArrayList<>(pages);
        this.notes = new ArrayList<>(notes);
        this.firstRun = firstRun;
        this.trash = new ArrayList<>(trash);
    }

    public List<Page> getPages() { return new ArrayList<>(pages); }
    public List<Note> getNotes() { return new ArrayList<>(notes); }
    public boolean isFirstRun() { return firstRun; }
    public List<myobjectnote.model.TrashEntry> getTrash() { return new ArrayList<>(trash); }
}
