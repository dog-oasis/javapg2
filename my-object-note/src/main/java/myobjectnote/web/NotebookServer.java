package myobjectnote.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import myobjectnote.model.Note;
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
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/api/", exchange -> handleApi(exchange, service));
        server.createContext("/", NotebookServer::handleStatic);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        System.out.println("My Object Note を起動しました: http://localhost:" + port);
        System.out.println("終了するには、この画面で Ctrl+C を押してください。");
    }

    private static void handleApi(HttpExchange exchange, NotebookService service) throws IOException {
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
                    Note note = service.addNote(form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"));
                    send(exchange, 201, "application/json; charset=UTF-8", noteJson(note));
                    return;
                }
                case "/api/notes/update": {
                    Note note = service.updateNote(form.get("id"), form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"));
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
        byte[] bytes;
        try (java.io.InputStream input = exchange.getRequestBody()) { bytes = input.readAllBytes(); }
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
                + ",\"updatedAt\":" + note.getUpdatedAt() + "}";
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
