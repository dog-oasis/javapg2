package myobjectnote.model;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** A versioned UTF-8 list stored in a block's existing content field. */
public final class Checklist {
    public static final String EMPTY = "v1";
    public static final class Item {
        public final String id, text;
        public final boolean done;
        public Item(String id, String text, boolean done) { this.id = id; this.text = text; this.done = done; }
    }
    private Checklist() {}
    public static List<Item> parse(String content) {
        if (content == null || content.length() > 500_000) throw invalid();
        String[] lines = content.split("\n", -1);
        if (!lines[0].equals(EMPTY) || lines.length > 201) throw invalid();
        List<Item> items = new ArrayList<>(); Set<String> ids = new HashSet<>();
        for (int i = 1; i < lines.length; i++) {
            String[] parts = lines[i].split("\t", -1);
            if (parts.length != 3 || !parts[0].matches("[a-zA-Z0-9-]{1,80}") || !ids.add(parts[0])
                    || !(parts[1].equals("0") || parts[1].equals("1"))) throw invalid();
            byte[] bytes;
            try { bytes = Base64.getDecoder().decode(parts[2]); } catch (IllegalArgumentException exception) { throw invalid(); }
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (text.length() > 2000 || !Arrays.equals(bytes, text.getBytes(StandardCharsets.UTF_8))) throw invalid();
            items.add(new Item(parts[0], text, parts[1].equals("1")));
        }
        return items;
    }
    public static String encode(List<Item> items) {
        StringBuilder result = new StringBuilder(EMPTY);
        for (Item item : items) result.append('\n').append(item.id).append('\t').append(item.done ? '1' : '0').append('\t')
                .append(Base64.getEncoder().encodeToString(item.text.getBytes(StandardCharsets.UTF_8)));
        String content = result.toString(); parse(content); return content;
    }
    public static String reset(String content) {
        List<Item> reset = new ArrayList<>();
        for (Item item : parse(content)) reset.add(new Item(item.id, item.text, false));
        return encode(reset);
    }
    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("チェック項目を保存できません。項目は200個まで、各項目は2000文字以内にしてください。入力内容は残しています。");
    }
}
