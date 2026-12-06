package myobjectnote.data;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

/** Explicit portable document formats. Files are stored as copies, never executed. */
public final class DocumentFormats {
    private DocumentFormats() {}
    private static final Map<String, String> TYPES = new LinkedHashMap<>();
    static {
        TYPES.put("pdf", "application/pdf");
        TYPES.put("doc", "application/msword"); TYPES.put("xls", "application/vnd.ms-excel"); TYPES.put("ppt", "application/vnd.ms-powerpoint");
        TYPES.put("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
        TYPES.put("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        TYPES.put("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
        for (String[] item : new String[][] {{"odt", "text"}, {"ods", "spreadsheet"}, {"odp", "presentation"}, {"odg", "graphics"}, {"odf", "formula"},
                {"ott", "text-template"}, {"ots", "spreadsheet-template"}, {"otp", "presentation-template"}})
            TYPES.put(item[0], "application/vnd.oasis.opendocument." + item[1]);
        TYPES.put("rtf", "application/rtf"); TYPES.put("epub", "application/epub+zip");
        for (String extension : List.of("pages", "numbers", "key")) TYPES.put(extension, "application/octet-stream");
        for (String extension : List.of("txt", "text", "csv", "tsv", "md", "markdown", "log", "json", "xml", "yaml", "yml", "toml", "ini", "cfg", "tex", "bib"))
            TYPES.put(extension, "text/plain");
    }
    public static Set<String> extensions() { return Collections.unmodifiableSet(TYPES.keySet()); }
    public static String extension(String name) {
        int dot = name.lastIndexOf('.'); return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
    public static boolean canPreview(String mediaType) { return mediaType.equals("application/pdf") || mediaType.equals("text/plain"); }

    public static String validate(String name, byte[] bytes) throws IOException {
        String extension = extension(name), type = TYPES.get(extension);
        if (type == null) throw new IllegalArgumentException("この種類のファイルは追加できません。PDF・文書・表計算・スライド・テキストなどを選んでください。実行ファイルや圧縮ファイルは対象外です。");
        if (starts(bytes, 0x4d, 0x5a) || starts(bytes, 0x7f, 0x45, 0x4c, 0x46)
                || starts(bytes, 0xcf, 0xfa, 0xed, 0xfe) || starts(bytes, 0xfe, 0xed, 0xfa, 0xcf)
                || starts(bytes, 0xce, 0xfa, 0xed, 0xfe) || starts(bytes, 0xfe, 0xed, 0xfa, 0xce)
                || starts(bytes, 0xca, 0xfe, 0xba, 0xbe))
            throw new IllegalArgumentException("プログラムとみられるファイルは追加できません。資料の元ファイルを選び直してください。");
        boolean valid = true;
        if (extension.equals("pdf")) valid = starts(bytes, 0x25, 0x50, 0x44, 0x46, 0x2d);
        else if (List.of("doc", "xls", "ppt").contains(extension)) valid = starts(bytes, 0xd0, 0xcf, 0x11, 0xe0, 0xa1, 0xb1, 0x1a, 0xe1);
        else if (extension.equals("rtf")) valid = new String(bytes, 0, Math.min(bytes.length, 6), StandardCharsets.US_ASCII).startsWith("{\\rtf");
        else if (!type.equals("text/plain")) {
            valid = starts(bytes, 0x50, 0x4b, 0x03, 0x04);
            if (valid) validatePackage(extension, bytes);
        } else {
            boolean utf16 = starts(bytes, 0xff, 0xfe) || starts(bytes, 0xfe, 0xff);
            if (!utf16) for (byte value : bytes) if (value == 0) { valid = false; break; }
        }
        if (!valid) throw new IllegalArgumentException("ファイル名と内容の種類が合わないか、内容を読み取れません。元のソフトで保存し直してから追加してください。");
        return type;
    }
    private static boolean starts(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) return false;
        for (int i = 0; i < prefix.length; i++) if ((bytes[i] & 255) != prefix[i]) return false;
        return true;
    }
    private static void validatePackage(String extension, byte[] bytes) throws IOException {
        Set<String> names = new HashSet<>(); long expanded = 0; int count = 0;
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry; byte[] buffer = new byte[8192];
            while ((entry = zip.getNextEntry()) != null) {
                if (++count > 10_000) throw new IllegalArgumentException("資料に含まれる項目が多すぎます。内容を分けるか、PDFにして追加してください。");
                String name = entry.getName().toLowerCase(Locale.ROOT); names.add(name);
                if (name.endsWith("vbaproject.bin") || name.matches(".*\\.(exe|dll|com|msi|bat|cmd|ps1|sh|jar|js|vbs|lnk)$"))
                    throw new IllegalArgumentException("資料にプログラムが含まれているため追加できません。マクロやプログラムを除いた文書、またはPDFにして追加してください。");
                int read;
                while ((read = zip.read(buffer)) != -1) {
                    expanded += read;
                    if (expanded > 100L * 1024 * 1024) throw new IllegalArgumentException("資料の内容が大きすぎます。内容を分けるか、小さなPDFにして追加してください。");
                }
            }
        } catch (ZipException exception) { throw new IllegalArgumentException("資料の内容を読み取れません。元のソフトで保存し直してから追加してください。", exception); }
        String required = extension.equals("docx") ? "word/document.xml" : extension.equals("xlsx") ? "xl/workbook.xml"
                : extension.equals("pptx") ? "ppt/presentation.xml" : extension.startsWith("od") || List.of("ott", "ots", "otp").contains(extension) ? "content.xml"
                : extension.equals("epub") ? "meta-inf/container.xml" : null;
        if (names.isEmpty() || (required != null && !names.contains(required)))
            throw new IllegalArgumentException("資料の形式を確認できません。元のソフトで正しい形式に保存し直してから追加してください。");
    }

    /** Display text safely as text/plain; downloads always retain the original bytes. */
    public static byte[] textPreview(byte[] bytes) {
        Charset charset = StandardCharsets.UTF_8; int offset = 0;
        if (starts(bytes, 0xff, 0xfe)) { charset = StandardCharsets.UTF_16LE; offset = 2; }
        else if (starts(bytes, 0xfe, 0xff)) { charset = StandardCharsets.UTF_16BE; offset = 2; }
        else if (starts(bytes, 0xef, 0xbb, 0xbf)) offset = 3;
        String text;
        try { text = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString(); }
        catch (CharacterCodingException exception) { text = new String(bytes, Charset.forName("windows-31j")); }
        if (text.length() > 200_000) text = text.substring(0, 200_000) + "\n\n（長い資料のため冒頭だけ表示しています。全文は「取り出す」で保存して確認してください。）";
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
