package myobjectnote.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import myobjectnote.model.Note;
import myobjectnote.model.NoteBlock;
import myobjectnote.data.AttachmentStore;
import myobjectnote.data.DocumentFormats;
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
        var homeTasks = new myobjectnote.data.HomeTaskStore(java.nio.file.Path.of("data/notebook.db"));
        var appearance = new myobjectnote.data.AppearanceStore(java.nio.file.Path.of("data/notebook.db"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/api/", exchange -> handleApi(exchange, service, attachments, homeTasks, appearance));
        server.createContext("/attachments/", exchange -> {
            try {
                if (!exchange.getRequestMethod().equals("GET")) { sendError(exchange, 405, "この操作は利用できません。"); return; }
                var attachment = attachments.find(exchange.getRequestURI().getPath().substring("/attachments/".length()));
                if (attachment == null) { sendError(exchange, 404, "添付ファイルが見つかりません。ノートを開き直して確認してください。"); return; }
                byte[] bytes = attachments.read(attachment);
                String query = exchange.getRequestURI().getRawQuery();
                boolean preview = "view=1".equals(query), image = attachment.mediaType.startsWith("image/");
                if (preview && !image && !DocumentFormats.canPreview(attachment.mediaType)) {
                    sendError(exchange, 400, "この資料は「取り出す」で保存し、対応するソフトで開いてください。"); return;
                }
                if (preview && attachment.mediaType.equals("text/plain")) bytes = DocumentFormats.textPreview(bytes);
                String disposition = "download=1".equals(query) || (!image && !preview) ? "attachment" : "inline";
                String encodedName = java.net.URLEncoder.encode(attachment.name, StandardCharsets.UTF_8).replace("+", "%20");
                exchange.getResponseHeaders().set("Content-Disposition", disposition + "; filename=\"attachment." + DocumentFormats.extension(attachment.storedName)
                        + "\"; filename*=UTF-8''" + encodedName);
                exchange.getResponseHeaders().set("Content-Type", attachment.mediaType.equals("text/plain") && preview ? "text/plain; charset=UTF-8" : attachment.mediaType);
                exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
                exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'none'; base-uri 'none'; form-action 'none'");
                exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
                exchange.getResponseHeaders().set("Cache-Control", "no-store");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            } catch (IOException exception) { sendError(exchange, 500, "添付ファイルを読み込めません。保存フォルダーにファイルがあるか、移動や変更をしていないか確認してください。"); }
        });
        server.createContext("/", NotebookServer::handleStatic);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        System.out.println("My Object Note を起動しました: http://localhost:" + port);
        System.out.println("終了するには、この画面で Ctrl+C を押してください。");
    }

    private static void handleApi(HttpExchange exchange, NotebookService service, AttachmentStore attachments, myobjectnote.data.HomeTaskStore homeTasks, myobjectnote.data.AppearanceStore appearance) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/api/appearance") && method.equals("GET")) { send(exchange, 200, "application/json; charset=UTF-8", appearanceJson(appearance.read())); return; }
            if (path.equals("/api/home-tasks") && method.equals("GET")) {
                send(exchange, 200, "application/json; charset=UTF-8", homeTasksJson(homeTasks.load())); return;
            }
            if (path.equals("/api/bootstrap") && method.equals("GET")) {
                send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service));
                return;
            }
            if (path.equals("/api/trash") && method.equals("GET")) {
                send(exchange, 200, "application/json; charset=UTF-8", trashJson(service, attachments)); return;
            }
            if (path.startsWith("/api/attachments/") && method.equals("GET")) {
                var attachment = attachments.find(path.substring("/api/attachments/".length()));
                if (attachment == null) { sendError(exchange, 404, "添付ファイルが見つかりません。ノートを開き直して確認してください。"); return; }
                send(exchange, 200, "application/json; charset=UTF-8", attachmentJson(attachment)); return;
            }
            if (!method.equals("POST")) {
                sendError(exchange, 405, "この操作は利用できません。");
                return;
            }
            if (path.equals("/api/attachments") || path.equals("/api/documents")) {
                String name = exchange.getRequestURI().getRawQuery();
                name = name != null && name.startsWith("name=") ? URLDecoder.decode(name.substring(5), StandardCharsets.UTF_8) : "画像";
                boolean document = path.equals("/api/documents");
                var bytes = readLimited(exchange, document ? AttachmentStore.MAX_DOCUMENT_BYTES : AttachmentStore.MAX_BYTES);
                var attachment = document ? attachments.saveDocument(name, bytes) : attachments.save(name, bytes);
                send(exchange, 201, "application/json; charset=UTF-8", attachmentJson(attachment));
                return;
            }
            Map<String, String> form = readForm(exchange);
            switch (path) {
                case "/api/appearance": {
                    long version;
                    try { version = Long.parseLong(form.getOrDefault("version", "")); } catch (NumberFormatException exception) { throw new IllegalArgumentException("保存情報を確認できません。設定を開き直してください。"); }
                    var current = appearance.read();
                    var proposed = new myobjectnote.data.AppearanceStore.State(form.getOrDefault("theme", "custom"),
                            form.getOrDefault("accent", current.accent), form.getOrDefault("secondary", current.secondary),
                            form.getOrDefault("support", current.support), form.getOrDefault("background", current.background),
                            form.getOrDefault("mode", current.mode), form.getOrDefault("font", current.font),
                            form.getOrDefault("image", current.image), form.getOrDefault("icons", current.icons), version);
                    send(exchange, 200, "application/json; charset=UTF-8", appearanceJson(appearance.save(proposed))); return;
                }
                case "/api/home-tasks": {
                    long version;
                    try { version = Long.parseLong(form.getOrDefault("version", "")); } catch (NumberFormatException exception) { throw new IllegalArgumentException("保存情報を確認できません。入力をコピーして保管し、画面を開き直してください。"); }
                    send(exchange, 200, "application/json; charset=UTF-8", homeTasksJson(homeTasks.save(form.get("tasks"), form.get("routines"), version, form.get("date")))); return;
                }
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
                    service.deletePageWithDrafts(form.get("id"), pageDraftsForTrash(service, form, attachments));
                    send(exchange, 200, "application/json; charset=UTF-8", deletedJson(service, form.get("id"), "page"));
                    return;
                case "/api/notes": {
                    var blocks = readBlocks(form, attachments);
                    synchronized (service) {
                        String clientId = blankToNull(form.get("clientNoteId"));
                        Note existing = clientId == null ? null : service.getNotes().stream().filter(note -> note.getId().equals(clientId)).findFirst().orElse(null);
                        if (existing != null) {
                            if (!sameCreateRequest(existing, form, blocks)) throw new SaveConflict();
                            send(exchange, 200, "application/json; charset=UTF-8", noteJson(existing)); return;
                        }
                        Note note = clientId == null
                                ? service.addNote(form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"), blocks)
                                : service.addNote(form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"), blocks, clientId);
                        send(exchange, 201, "application/json; charset=UTF-8", noteJson(note));
                    }
                    return;
                }
                case "/api/notes/update": {
                    synchronized (service) {
                        if (form.containsKey("baseVersion")) {
                            Note original = service.getNotes().stream().filter(note -> note.getId().equals(form.get("id"))).findFirst()
                                    .orElseThrow(() -> new NotebookService.NotFoundException("ノートが削除されています。入力内容は残しています。ゴミ箱と他の画面での操作を確認してください。"));
                            if (!noteVersion(original).equals(form.get("baseVersion"))) throw new SaveConflict();
                        }
                        Note note = service.updateNote(form.get("id"), form.get("pageId"), form.get("title"), form.get("body"), form.get("memo"), form.get("reflection"), readBlocks(form, attachments), readDeletedBlocks(form, attachments));
                        send(exchange, 200, "application/json; charset=UTF-8", noteJson(note));
                    }
                    return;
                }
                case "/api/notes/reorder":
                    service.reorderNote(form.get("id"), form.get("targetId"), form.get("position"));
                    send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service));
                    return;
                case "/api/notes/delete":
                    service.deleteNote(form.get("id"), draftForTrash(service, form, attachments, form.get("id")));
                    send(exchange, 200, "application/json; charset=UTF-8", deletedJson(service, form.get("id"), "note"));
                    return;
                case "/api/trash/restore":
                    service.restoreTrash(form.get("id"), blankToNull(form.get("destination")));
                    send(exchange, 200, "application/json; charset=UTF-8", bootstrapJson(service)); return;
                case "/api/trash/delete":
                    if (!"permanent".equals(form.get("confirm"))) throw new IllegalArgumentException("完全に削除する前に確認してください。");
                    service.permanentlyDelete(form.get("id"));
                    send(exchange, 200, "application/json; charset=UTF-8", "{\"ok\":true}"); return;
                case "/api/trash/empty":
                    if (!"empty".equals(form.get("confirm"))) throw new IllegalArgumentException("ゴミ箱を空にする前に確認してください。");
                    service.emptyTrash();
                    send(exchange, 200, "application/json; charset=UTF-8", "{\"ok\":true}"); return;
                default:
                    sendError(exchange, 404, "APIが見つかりません。");
            }
        } catch (myobjectnote.data.AppearanceStore.Conflict exception) {
            sendError(exchange, 409, exception.getMessage());
        } catch (myobjectnote.data.HomeTaskStore.Conflict exception) {
            sendError(exchange, 409, exception.getMessage());
        } catch (SaveConflict exception) {
            sendError(exchange, 409, "別の画面でノートが変更されています。入力内容は残しています。内容をコピーして保管し、別の画面での変更を確認してください。");
        } catch (NotebookService.NotFoundException exception) {
            sendError(exchange, 404, exception.getMessage());
        } catch (IllegalArgumentException exception) {
            sendError(exchange, 400, exception.getMessage());
        } catch (IOException exception) {
            sendError(exchange, 500, "保存できませんでした。入力中の内容は残しています。空き容量や保存先に書き込めるかを確認し、もう一度お試しください。");
        } catch (Exception exception) {
            sendError(exchange, 500, "処理に失敗しました。");
        }
    }

    private static String appearanceJson(myobjectnote.data.AppearanceStore.State state) {
        return "{\"theme\":" + Json.quote(state.theme) + ",\"accent\":" + Json.quote(state.accent)
                + ",\"secondary\":" + Json.quote(state.secondary) + ",\"support\":" + Json.quote(state.support)
                + ",\"background\":" + Json.quote(state.background) + ",\"mode\":" + Json.quote(state.mode) + ",\"font\":" + Json.quote(state.font)
                + ",\"image\":" + Json.quote(state.image) + ",\"icons\":" + Json.quote(state.icons) + ",\"version\":" + state.version + "}";
    }

    private static String homeTasksJson(myobjectnote.data.HomeTaskStore.State state) {
        return "{\"tasks\":" + Json.quote(state.tasks) + ",\"routines\":" + Json.quote(state.routines)
                + ",\"date\":" + Json.quote(state.date) + ",\"version\":" + state.version + "}";
    }

    private static String attachmentJson(AttachmentStore.Attachment attachment) {
        return "{\"id\":" + Json.quote(attachment.id) + ",\"name\":" + Json.quote(attachment.name)
                + ",\"mediaType\":" + Json.quote(attachment.mediaType) + ",\"size\":" + attachment.size
                + ",\"previewable\":" + DocumentFormats.canPreview(attachment.mediaType) + "}";
    }

    private static String deletedJson(NotebookService service, String rootId, String type) {
        String id = null;
        for (var entry : service.getTrash()) if (entry.getType().equals(type) && entry.getRootId().equals(rootId)) id = entry.getId();
        return "{\"ok\":true,\"trashId\":" + Json.quote(id) + "}";
    }

    private static Note draftForTrash(NotebookService service, Map<String, String> form, AttachmentStore attachments, String id) throws IOException {
        if (id == null || !form.containsKey("title")) return null;
        Note original = service.getNotesInListOrder().stream().filter(note -> note.getId().equals(id)).findFirst()
                .orElseThrow(() -> new NotebookService.NotFoundException("編集中のノートが見つかりません。"));
        var blocks = readBlocks(form, attachments);
        return new Note(id, original.getPageId(), form.get("title"), form.getOrDefault("body", original.getBody()), form.getOrDefault("memo", original.getMemo()),
                form.getOrDefault("reflection", original.getReflection()), original.getUpdatedAt(), blocks == null ? original.getBlocks() : blocks, blocks != null || original.hasBlocks());
    }

    private static java.util.List<Note> pageDraftsForTrash(NotebookService service, Map<String, String> form, AttachmentStore attachments) throws IOException {
        var result = new java.util.ArrayList<Note>();
        if (!form.containsKey("draftCount")) {
            Note edited = draftForTrash(service, form, attachments, form.get("editingNoteId"));
            if (edited != null) result.add(edited); return result;
        }
        int count;
        try { count = Integer.parseInt(form.get("draftCount")); }
        catch (NumberFormatException exception) { throw new IllegalArgumentException("下書きの件数が不正です。"); }
        if (count < 0 || count > 1000) throw new IllegalArgumentException("下書きが多すぎます。先にノートを保存してください。");
        for (int i = 0; i < count; i++) {
            String prefix = "draft." + i + "."; var fields = new HashMap<String, String>();
            for (var field : form.entrySet()) if (field.getKey().startsWith(prefix)) fields.put(field.getKey().substring(prefix.length()), field.getValue());
            Note note = draftForTrash(service, fields, attachments, fields.get("id"));
            if (note == null) throw new IllegalArgumentException("下書きの内容がありません。");
            result.add(note);
        }
        return result;
    }

    private static java.util.List<NoteBlock> readDeletedBlocks(Map<String, String> form, AttachmentStore attachments) throws IOException {
        if (!form.containsKey("deletedBlockCount")) return java.util.List.of();
        Map<String, String> deleted = new HashMap<>(); deleted.put("blockCount", form.get("deletedBlockCount"));
        form.forEach((key, value) -> { if (key.startsWith("deletedBlock.")) deleted.put("block." + key.substring("deletedBlock.".length()), value); });
        return readBlocks(deleted, attachments);
    }

    private static String trashJson(NotebookService service, AttachmentStore attachments) throws IOException {
        var json = new StringBuilder("{\"entries\":[");
        var seen = new java.util.HashSet<String>(); long totalBytes = 0;
        var pages = service.getPages();
        var trash = service.getTrash();
        for (var entry : trash) {
            if (json.charAt(json.length() - 1) != '[') json.append(',');
            long bytes = myobjectnote.data.TrashCodec.encode(entry).length;
            var files = new java.util.ArrayList<String>();
            totalBytes += bytes;
            for (String id : myobjectnote.data.SqliteNotebookRepository.attachmentIds(java.util.List.of(entry))) {
                var attachment = attachments.find(id);
                if (attachment != null) {
                    bytes += attachment.size; if (seen.add(id)) totalBytes += attachment.size;
                    files.add("{\"id\":" + Json.quote(id) + ",\"name\":" + Json.quote(attachment.name)
                            + ",\"mediaType\":" + Json.quote(attachment.mediaType) + ",\"size\":" + attachment.size + "}");
                }
            }
            boolean originalExists = entry.getOriginalParentId() == null ? entry.getType().equals("page")
                    : pages.stream().anyMatch(page -> page.getId().equals(entry.getOriginalParentId()));
            if (entry.getType().equals("block")) originalExists = service.getNotes().stream().anyMatch(note -> note.getId().equals(entry.getOriginalParentId()));
            long elapsed = Math.max(0, System.currentTimeMillis() - entry.getDeletedAt());
            long days = Math.max(0, (myobjectnote.model.TrashEntry.RETENTION_MILLIS - elapsed + 86_400_000 - 1) / 86_400_000);
            json.append("{\"id\":").append(Json.quote(entry.getId())).append(",\"type\":").append(Json.quote(entry.getType())).append(",\"kindLabel\":").append(Json.quote(entry.getKindLabel()))
                    .append(",\"originalParentId\":").append(Json.quote(entry.getOriginalParentId())).append(",\"rootId\":").append(Json.quote(entry.getRootId())).append(",\"name\":").append(Json.quote(entry.getName()))
                    .append(",\"deletedAt\":").append(entry.getDeletedAt()).append(",\"remainingDays\":").append(days)
                    .append(",\"canRestoreOriginal\":").append(originalExists).append(",\"pageCount\":").append(entry.getPages().size())
                    .append(",\"noteCount\":").append(entry.getType().equals("block") ? 0 : entry.getNotes().size()).append(",\"bytes\":").append(bytes)
                    .append(",\"noteIds\":[").append(entry.getType().equals("block") ? "" : entry.getNotes().stream().map(note -> Json.quote(note.getId())).collect(java.util.stream.Collectors.joining(",")))
                    .append("],\"pageIds\":[").append(entry.getPages().stream().map(page -> Json.quote(page.getId())).collect(java.util.stream.Collectors.joining(",")))
                    .append("],\"location\":").append(Json.quote(trashLocation(entry, pages, trash)))
                    .append(",\"pages\":[").append(entry.getPages().stream().map(NotebookServer::pageJson).collect(java.util.stream.Collectors.joining(",")))
                    .append("],\"notes\":[").append(entry.getNotes().stream().map(NotebookServer::noteJson).collect(java.util.stream.Collectors.joining(",")))
                    .append("],\"attachments\":[").append(String.join(",", files)).append("]}");
        }
        return json.append("],\"bytes\":").append(totalBytes).append(",\"notice\":").append(Json.quote(service.getStartupNotice())).append('}').toString();
    }

    /** Read existing ownership information only; missing ancestors are identified rather than guessed. */
    private static String trashLocation(myobjectnote.model.TrashEntry entry, java.util.List<Page> activePages,
                                        java.util.List<myobjectnote.model.TrashEntry> trash) {
        var known = new HashMap<String, Page>();
        for (Page page : activePages) known.put(page.getId(), page);
        for (var deleted : trash) for (Page page : deleted.getPages()) known.putIfAbsent(page.getId(), page);
        for (Page page : entry.getPages()) known.put(page.getId(), page);
        var names = new java.util.ArrayList<String>();
        String pageId;
        if (entry.getType().equals("page")) pageId = entry.getRootId();
        else {
            Note original = entry.getNotes().get(0);
            names.add(original.getTitle()); pageId = original.getPageId();
        }
        var visited = new java.util.HashSet<String>();
        while (pageId != null && visited.add(pageId)) {
            Page page = known.get(pageId);
            if (page == null) { names.add(0, "元のページ（完全削除済み）"); break; }
            names.add(0, page.getName()); pageId = page.getParentId();
        }
        return String.join(" ＞ ", names);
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
            if (bytes.length > limit) throw new IllegalArgumentException("送信する内容が大きすぎます。画像は10MB、資料は25MB以下にしてください。長いノートは分けて保存してください。");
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
                    || !java.util.List.of("text", "image", "url", "document", "checklist").contains(type == null ? "" : type)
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
            if (type.equals("image") || type.equals("document")) {
                var attachment = attachments.find(attachmentId);
                if (attachment == null) throw new IllegalArgumentException("添付ファイルが見つかりません。もう一度ファイルを選んで追加してください。");
                if (type.equals("image") != attachment.mediaType.startsWith("image/"))
                    throw new IllegalArgumentException("画像と資料の種類が合いません。追加するボタンを選び直して、ファイルを追加してください。");
                attachments.read(attachment);
            } else if (attachmentId != null) throw new IllegalArgumentException("この項目にはファイルを付けられません。「画像ファイルを選ぶ」または「資料を追加」から追加してください。");
            String background = form.getOrDefault(prefix + "background", "");
            if (!NoteBlock.validBackground(background)) throw new IllegalArgumentException("背景色を確認できません。色を選び直してから保存してください。");
            if (type.equals("checklist")) myobjectnote.model.Checklist.parse(content);
            blocks.add(new NoteBlock(id, type, heading, content, attachmentId, background));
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
        return json.append("],\"notice\":").append(Json.quote(service.getStartupNotice())).append('}').toString();
    }

    private static String pageJson(Page page) {
        return "{\"id\":" + Json.quote(page.getId()) + ",\"name\":" + Json.quote(page.getName())
                + ",\"parentId\":" + Json.quote(page.getParentId()) + "}";
    }

    private static String noteJson(Note note) {
        String json = noteContentJson(note);
        return json.substring(0, json.length() - 1) + ",\"version\":" + Json.quote(noteVersion(note)) + "}";
    }

    private static final class SaveConflict extends RuntimeException {}

    private static boolean sameCreateRequest(Note note, Map<String, String> form, java.util.List<NoteBlock> blocks) {
        String title = form.getOrDefault("title", ""); title = title.isBlank() ? "無題のノート" : title.trim();
        if (!note.getPageId().equals(form.get("pageId")) || !note.getTitle().equals(title)
                || !note.getBody().equals(form.getOrDefault("body", "")) || !note.getMemo().equals(form.getOrDefault("memo", ""))
                || !note.getReflection().equals(form.getOrDefault("reflection", "")) || note.hasBlocks() != (blocks != null)) return false;
        if (blocks == null) return true;
        if (blocks.size() != note.getBlocks().size()) return false;
        for (int i = 0; i < blocks.size(); i++) {
            NoteBlock a = blocks.get(i), b = note.getBlocks().get(i);
            if (!java.util.Arrays.asList(a.getId(), a.getType(), a.getHeading(), a.getContent(), a.getAttachmentId(), a.getBackground())
                    .equals(java.util.Arrays.asList(b.getId(), b.getType(), b.getHeading(), b.getContent(), b.getAttachmentId(), b.getBackground()))) return false;
        }
        return true;
    }

    private static String noteVersion(Note note) {
        try {
            byte[] bytes = java.security.MessageDigest.getInstance("SHA-256").digest(noteContentJson(note).getBytes(StandardCharsets.UTF_8));
            var result = new StringBuilder(); for (byte value : bytes) result.append(String.format("%02x", value & 255)); return result.toString();
        } catch (java.security.NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
    }

    private static String noteContentJson(Note note) {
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
                    .append(",\"attachmentId\":").append(Json.quote(block.getAttachmentId()));
            if (!block.getBackground().isEmpty()) result.append(",\"background\":").append(Json.quote(block.getBackground()));
            result.append('}');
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
