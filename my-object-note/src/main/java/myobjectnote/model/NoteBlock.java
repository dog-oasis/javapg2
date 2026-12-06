package myobjectnote.model;

/** 種類と内容を分け、今後のファイル・チェックリストにも拡張できる項目。 */
public final class NoteBlock {
    private final String id, type, heading, content, attachmentId, background;

    public NoteBlock(String id, String type, String heading, String content, String attachmentId) {
        this(id, type, heading, content, attachmentId, "");
    }

    public NoteBlock(String id, String type, String heading, String content, String attachmentId, String background) {
        this.background = background == null ? "" : background;
        this.id = id;
        this.type = type;
        this.heading = heading;
        this.content = content;
        this.attachmentId = attachmentId;
    }

    public String getBackground() { return background; }
    public static boolean validBackground(String value) { return java.util.List.of("", "white", "yellow", "pink", "green", "blue", "purple", "beige", "gray").contains(value); }
    public String getId() { return id; }
    public String getType() { return type; }
    public String getHeading() { return heading; }
    public String getContent() { return content; }
    public String getAttachmentId() { return attachmentId; }
}
