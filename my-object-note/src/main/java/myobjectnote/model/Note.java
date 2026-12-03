package myobjectnote.model;

public final class Note {
    private final String id;
    private final String pageId;
    private final String title;
    private final String body;
    private final String memo;
    private final String reflection;
    private final long updatedAt;

    public Note(String id, String pageId, String title, String body, String memo, String reflection, long updatedAt) {
        this.id = id;
        this.pageId = pageId;
        this.title = title;
        this.body = body;
        this.memo = memo;
        this.reflection = reflection;
        this.updatedAt = updatedAt;
    }

    public String getId() { return id; }
    public String getPageId() { return pageId; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getMemo() { return memo; }
    public String getReflection() { return reflection; }
    public long getUpdatedAt() { return updatedAt; }
}
