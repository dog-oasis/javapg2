package myobjectnote.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import myobjectnote.model.Note;
import myobjectnote.model.NoteBlock;
import myobjectnote.data.AttachmentStore;
import myobjectnote.model.Page;
import myobjectnote.service.NotebookService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public final class NotebookServer {
    private NotebookServer() {}

    public static void start(NotebookService service, int port) throws IOException {
        AttachmentStore attachments = new AttachmentStore(java.nio.file.Path.of("data"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/api/", exchange -> handleApi(exchange, service, attachments));
        server.createContext("/attachments/", exchange -> {
            try {
                if (!exchange.getRequestMethod().equals("GET")) { sendError(exchange, 405, "この操作は利用できません。"); return; }
                var attachment = attachments.find(exchange.getRequestURI().getPath().substring("/attachments/".length()));
                if (attachment == null) { sendError(exchange, 404, "画像が見つかりません。"); return; }
                byte[] bytes = attachments.read(attachment);
                exchange.getResponseHeaders().set("Content-Type", attachment.mediaType);
                exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            } catch (IOException exception) { sendError(exchange, 500, "画像を読み込めません。保存ファイルを確認してください。"); }
        });
        server.createContext("/", NotebookServer::handleStatic);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        System.out.println("My Object Note を起動しました: http://localhost:" + port);
        System.out.println("終了するには、この画面で Ctrl+C を押してください。");
    }

    private static void handleApi(HttpExchange exchange, NotebookService service, AttachmentStore attachments) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/api/bootstrap") && method.equals("GET")) {
                send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service));
                return;
            }
            if (!method.equals("POST")) {
                sendError(exchange, 405, "この操作は利用できません。");
                return;
            }
            if (path.equals("/api/attachments")) {
                String name = exchange.getRequestURI().getRawQuery();
                name = name != null && name.startsWith("name=") ? URLDecoder.decode(name.substring(5), StandardCharsets.UTF_8) : "画像";
                var attachment = attachments.save(name, readLimited(exchange, AttachmentStore.MAX_BYTES));
                send(exchange, 201, "application/json; charset=UTF-8", "{\"id\":" + Json.quote(attachment.id)
                        + ",\"name\":" + Json.quote(attachment.name) + ",\"mediaType\":" + Json.quote(attachment.mediaType)
                        + ",\"size\":" + attachment.size + "}");
                return;
            }
            Map<String, String> form = readForm(exchange);
            switch (path) {
                case "/api/pages": {
                    String parentId = blankToNull(form.get("parentId"));
                    Page page = service.addPage(form.get("name"), parentId);
                    send(exchange, 201, "application/json; charset=UTF-8", pageJson(page));
                    return;
                }
                case "/api/pages/rename":
                    service.renamePage(form.get("id"), form.get("name"));
                    send(exchange, 200, "application/json; charset=UTF-8", "{\"ok\":true}");
                    return;
                case "/api/pages/reorder":
                    service.reorderPage(form.get("id"), form.get("targetId"), form.get("position"));
                    send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service));
                    return;
                case "/api/pages/delete":
                    service.deletePage(form.get("id"));
                    send(exchange, 200, "application/json; charset=UTF-8", "{\"ok\":true}");
                    return;
                case "/api/notes": {
                    var blocks = readBlocks(form, attachments);
                    Note note = service.addNote(form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"),
                            blocks);
                    send(exchange, 201, "application/json; charset=UTF-8", noteJson(note));
                    return;
                }
                case "/api/notes/update": {
                    Note note = service.updateNote(form.get("id"), form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"), readBlocks(form, attachments));
                    send(exchange, 200, "application/json; charset=UTF-8", noteJson(note));
                    return;
                }
                case "/api/notes/reorder":
                    service.reorderNote(form.get("id"), form.get("targetId"), form.get("position"));
                    send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service));
                    return;
                case "/api/notes/delete":
                    service.deleteNote(form.get("id"));
                    send(exchange, 200, "application/json; charset=UTF-8", "{\"ok\":true}");
                    return;
                default:
                    sendError(exchange, 404, "APIが見つかりません。");
            }
        } catch (NotebookService.NotFoundException exception) {
            sendError(exchange, 404, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            sendError(exchange, 400, exception.getMessage());
        } catch (IOException exception) {
            sendError(exchange, 500, "保存に失敗しました。データフォルダの空き容量や書き込み権限を確認してください。");
        } catch (Exception exception) {
            sendError(exchange, 500, "処理に失敗しました。");
        }
    }

    private static void handleStatic(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..") || path.contains("\\")) {
            send(exchange, 400, "text/plain; charset=UTF-8", "Bad Request");
            return;
        }
        String resource = "/public" + path;
        try (java.io.InputStream input = NotebookServer.class.getResourceAsStream(resource)) {
            if (input == null) {
                send(exchange, 404, "text/plain; charset=UTF-8", "Not Found");
                return;
            }
            String type = contentType(path);
            byte[] body = input.readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", type);
            exchange.getResponseHeaders().set("Cache-Control", "no-store");
            exchange.sendResponseHeaders(200, body.length);
            try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(body); }
        }
    }

    private static Map<String, String> readForm(HttpExchange exchange) throws IOException {
        byte[] bytes = readLimited(exchange, 4 * 1024 * 1024);
        String body = new String(bytes, StandardCharsets.UTF_8);
        Map<String, String> values = new HashMap<>();
        if (body.isEmpty()) return values;
        for (String pair : body.split("&")) {
            String[] parts = pair.split("=", 2);
            String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
            String value = parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
            values.put(key, value);
        }
        return values;
    }

    private static byte[] readLimited(HttpExchange exchange, int limit) throws IOException {
        try (var input = exchange.getRequestBody()) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IllegalArgumentException("送信するデータが大きすぎます。");
            return bytes;
        }
    }

    private static java.util.List<NoteBlock> readBlocks(Map<String, String> form, AttachmentStore attachments) throws IOException {
        if (!form.containsKey("blockCount")) return null;
        int count;
        try { count = Integer.parseInt(form.get("blockCount")); }
        catch (NumberFormatException exception) { throw new IllegalArgumentException("項目数が不正です。"); }
        if (count < 0 || count > 200) throw new IllegalArgumentException("項目は200個以内にしてください。");
        var blocks = new java.util.ArrayList<NoteBlock>();
        var ids = new java.util.HashSet<String>();
        for (int i = 0; i < count; i++) {
            String prefix = "block." + i + ".";
            String id = form.get(prefix + "id"), type = form.get(prefix + "type");
            String heading = form.getOrDefault(prefix + "heading", ""), content = form.getOrDefault(prefix + "content", "");
            String attachmentId = blankToNull(form.get(prefix + "attachmentId"));
            if (id == null || !id.matches("[a-zA-Z0-9-]{1,80}") || !ids.add(id)
                    || !java.util.List.of("text", "image", "url").contains(type == null ? "" : type)
                    || heading.length() > 200 || content.length() > 500_000)
                throw new IllegalArgumentException("項目の形式が不正です。見出しは200文字以内にしてください。");
            if (id.startsWith("legacy-") && (!java.util.List.of("legacy-body", "legacy-memo", "legacy-reflection").contains(id) || !type.equals("text")))
                throw new IllegalArgumentException("既存項目の形式が不正です。");
            if (type.equals("url") && !content.isBlank()) {
                try {
                    java.net.URI uri = java.net.URI.create(content);
                    if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null)
                        throw new IllegalArgumentException();
                } catch (IllegalArgumentException exception) { throw new IllegalArgumentException("URLはhttp://またはhttps://から入力してください。"); }
            }
            if (type.equals("image")) {
                var attachment = attachments.find(attachmentId);
                if (attachment == null) throw new IllegalArgumentException("画像が保存されていません。もう一度追加してください。");
                attachments.read(attachment);
            } else if (attachmentId != null) throw new IllegalArgumentException("画像以外の項目に添付情報があります。");
            blocks.add(new NoteBlock(id, type, heading, content, attachmentId));
        }
        return blocks;
    }

    private static String bootstrapJson(NotebookService service) {
        StringBuilder json = new StringBuilder("{\"pages\":[");
        boolean first = true;
        for (Page page : service.getPages()) {
            if (!first) json.append(',');
            json.append(pageJson(page));
            first = false;
        }
        json.append("],\"notes\":[");
        first = true;
        for (Note note : service.getNotesInListOrder()) {
            if (!first) json.append(',');
            json.append(noteJson(note));
            first = false;
        }
        return json.append("]}").toString();
    }

    private static String pageJson(Page page) {
        return "{\"id\":" + Json.quote(page.getId()) + ",\"name\":" + Json.quote(page.getName())
                + ",\"parentId\":" + Json.quote(page.getParentId()) + "}";
    }

    private static String noteJson(Note note) {
        return "{\"id\":" + Json.quote(note.getId()) + ",\"pageId\":" + Json.quote(note.getPageId())
                + ",\"title\":" + Json.quote(note.getTitle()) + ",\"body\":" + Json.quote(note.getBody())
                + ",\"memo\":" + Json.quote(note.getMemo()) + ",\"reflection\":" + Json.quote(note.getReflection())
                + ",\"updatedAt\":" + note.getUpdatedAt() + ",\"blocksInitialized\":" + note.hasBlocks() + ",\"blocks\":" + blocksJson(note) + "}";
    }

    private static String blocksJson(Note note) {
        var result = new StringBuilder("[");
        for (NoteBlock block : note.getBlocks()) {
            if (result.length() > 1) result.append(',');
            result.append("{\"id\":").append(Json.quote(block.getId())).append(",\"type\":").append(Json.quote(block.getType()))
                    .append(",\"heading\":").append(Json.quote(block.getHeading())).append(",\"content\":").append(Json.quote(block.getContent()))
                    .append(",\"attachmentId\":").append(Json.quote(block.getAttachmentId())).append('}');
        }
        return result.append(']').toString();
    }

    private static String contentType(String path) {
        if (path.endsWith(".css")) return "text/css; charset=UTF-8";
        if (path.endsWith(".js")) return "text/javascript; charset=UTF-8";
        if (path.endsWith(".svg")) return "image/svg+xml; charset=UTF-8";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".jpg") || path.endsWith(".jpeg")) return "image/jpeg";
        return "text/html; charset=UTF-8";
    }

    private static void sendError(HttpExchange exchange, int status, String message) throws IOException {
        send(exchange, status, "application/json; charset=UTF-8", "{\"error\":" + Json.quote(message) + "}");
    }

    private static void send(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (java.io.OutputStream output = exchange.getResponseBody()) { output.write(bytes); }
    }

    private static String blankToNull(String value) { return value == null || value.isBlank() ? null : value; }
}
