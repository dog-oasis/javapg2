package myobjectnote.model;

/** 種類と内容を分け、今後のファイル・チェックリストにも拡張できる項目。 */
public final class NoteBlock {
    private final String id, type, heading, content, attachmentId;

    public NoteBlock(String id, String type, String heading, String content, String attachmentId) {
        this.id = id;
        this.type = type;
        this.heading = heading;
        this.content = content;
        this.attachmentId = attachmentId;
    }

    public String getId() { return id; }
    public String getType() { return type; }
    public String getHeading() { return heading; }
    public String getContent() { return content; }
    public String getAttachmentId() { return attachmentId; }
}
