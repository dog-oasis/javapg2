import com.sun.net.httpserver.HttpServer; // Java標準のWebサーバー機能を使います
import java.io.IOException; // 入出力で発生するエラーを扱います
import java.io.InputStream; // POSTされたデータを読み込みます
import java.io.OutputStream; // ブラウザへの返信を書き込みます
import java.net.InetSocketAddress; // サーバーのポート番号を指定します
import java.net.URLDecoder; // URL内のエンコードされた文字を元に戻します
import java.nio.charset.StandardCharsets; // 文字列をUTF-8のバイト列に変換します
import java.util.ArrayList; // Todoを保存するリストを作ります
import java.util.Iterator; // Todoを安全に順番に調べたり削除したりします
import java.util.List; // Todo一覧を扱うための型です

public class App { // Appクラスを定義します
    private static int nextTodoId = 5; // 次に追加するTodoに使うIDです

    public static void main(String[] args) throws IOException { // プログラムの開始地点です
        List<Todo> todos = new ArrayList<>(); // サーバーが動いている間使うTodo一覧を作ります
        todos.add(new Todo(1, "牛乳を買う", false)); // 未完了の最初のTodoを追加します
        todos.add(new Todo(2, "卵を買う", false)); // 未完了の2件目のTodoを追加します
        todos.add(new Todo(3, "パンを買う", false)); // 未完了の3件目のTodoを追加します
        todos.add(new Todo(4, "Javaを復習する", false)); // 未完了の4件目のTodoを追加します
        HttpServer server = HttpServer.create(new InetSocketAddress(8080), 0); // 8080番ポートでWebサーバーを作ります
        server.createContext("/", exchange -> { // ルートURLへのリクエストを受け付けます
            String path = exchange.getRequestURI().getPath(); // リクエストされたURLのパスを取り出します
            String message; // ブラウザに表示するメッセージを入れる変数です
            int statusCode; // ブラウザに返すHTTPステータスコードを入れる変数です
            if (path.equals("/add") && exchange.getRequestMethod().equals("POST")) { // POST /addのときの処理です
                String formData; // フォームから届いたデータを入れる変数です
                try (InputStream input = exchange.getRequestBody()) { // POSTされたデータを読み込む準備をします
                    formData = new String(input.readAllBytes(), StandardCharsets.UTF_8); // フォームの内容をUTF-8で読み取ります
                } // リクエスト本文の読み込みを終了します
                String todo = getParameterValue(formData, "todo"); // フォームからtodoの値を取り出します
                if (todo != null && !todo.trim().isEmpty()) { // 値があり、空白だけではない場合に追加します
                    synchronized (todos) { // 同時に複数のリクエストが来ても安全に追加します
                        todos.add(new Todo(nextTodoId++, todo, false)); // 新しいIDと未完了状態でTodoを追加します
                    } // リストへの追加を終了します
                } // 空欄でない場合だけ追加する処理を終了します
                exchange.getResponseHeaders().set("Location", "/"); // 追加後にトップページへ戻る場所を指定します
                exchange.sendResponseHeaders(303, -1); // トップページへ移動する応答を返します
                exchange.close(); // リクエストと応答を閉じます
                return; // 追加処理を終えて通常のページ処理へ進まないようにします
            } // POST /addの処理を終了します
            if ((path.equals("/complete") || path.equals("/delete")) && exchange.getRequestMethod().equals("POST")) { // 完了または削除のPOST処理です
                String formData; // フォームから届いたデータを入れる変数です
                try (InputStream input = exchange.getRequestBody()) { // POSTされたデータを読み込む準備をします
                    formData = new String(input.readAllBytes(), StandardCharsets.UTF_8); // フォームの内容をUTF-8で読み取ります
                } // リクエスト本文の読み込みを終了します
                String idValue = getParameterValue(formData, "id"); // 操作対象のTodo IDを取り出します
                if (idValue == null) { // IDがフォームに含まれていない場合です
                    message = "Todo ID is required"; // IDが必要であることを知らせます
                    statusCode = 400; // リクエストに問題があることを示します
                } else { // IDがフォームに含まれている場合です
                    try { // IDを数値に変換してTodoを探します
                        int todoId = Integer.parseInt(idValue); // 文字列のIDを整数に変換します
                        boolean found = false; // 対象のTodoが見つかったかを記録します
                        synchronized (todos) { // 同時の追加・削除からリストを守ります
                            Iterator<Todo> iterator = todos.iterator(); // Todoを安全に順番に調べる準備をします
                            while (iterator.hasNext()) { // まだ確認していないTodoがある間くり返します
                                Todo todo = iterator.next(); // 次のTodoを取り出します
                                if (todo.id == todoId) { // IDが操作対象と一致するか確認します
                                    if (path.equals("/complete")) { // 完了ボタンからの操作の場合です
                                        todo.done = true; // Todoを完了状態にします
                                    } else { // 削除ボタンからの操作の場合です
                                        iterator.remove(); // 対象のTodoだけをリストから削除します
                                    } // 完了または削除の処理を終了します
                                    found = true; // 対象のTodoが見つかったことを記録します
                                    break; // 対象を処理したので検索を終了します
                                } // IDが一致するかの確認を終了します
                            } // Todoの検索を終了します
                        } // リストの操作を終了します
                        if (found) { // 操作するTodoが見つかった場合です
                            exchange.getResponseHeaders().set("Location", "/"); // トップページへ戻る場所を指定します
                            exchange.sendResponseHeaders(303, -1); // トップページへ移動する応答を返します
                            exchange.close(); // リクエストと応答を閉じます
                            return; // 操作を終えて通常のページ処理へ進まないようにします
                        } // Todoが見つかった場合の処理を終了します
                        message = "Todo Not Found"; // 指定されたTodoがないことを知らせます
                        statusCode = 404; // 対象のTodoが見つからないことを示します
                    } catch (NumberFormatException exception) { // IDが整数ではない場合の処理です
                        message = "Invalid Todo ID"; // IDが正しくないことを知らせます
                        statusCode = 400; // リクエストに問題があることを示します
                    } // ID変換とTodo検索の処理を終了します
                } // IDの有無の確認を終了します
            } else if (path.equals("/")) { // URLがルートの場合の処理です
                StringBuilder html = new StringBuilder(); // HTMLを組み立てる文字列を用意します
                html.append("<!DOCTYPE html><html lang=\"ja\"><head>"); // 日本語のHTMLページを始めます
                html.append("<meta charset=\"UTF-8\"><title>Todo一覧</title></head><body>"); // 文字コードとページの見出しを設定します
                html.append("<form action=\"/add\" method=\"post\" accept-charset=\"UTF-8\">"); // UTF-8で追加内容を送るフォームを作ります
                html.append("<input type=\"text\" name=\"todo\">"); // Todoを入力する欄を作ります
                html.append("<button type=\"submit\">追加</button></form>"); // 追加ボタンを作ります
                html.append("<h1>Todo一覧</h1><ul>"); // Todoを表示する見出しとリストを作ります
                synchronized (todos) { // 一覧を安全に読み取ります
                    for (Todo todo : todos) { // リストにあるTodoを1件ずつ取り出します
                        String status = todo.done ? "[済]" : "[未]"; // 完了状態に合った表示を選びます
                        html.append("<li>").append(status).append(" "); // 状態をリストに表示します
                        if (todo.done) { // Todoが完了している場合です
                            html.append("<del>").append(escapeHtml(todo.title)).append("</del>"); // 完了したタイトルに打ち消し線を付けます
                        } else { // Todoが未完了の場合です
                            html.append(escapeHtml(todo.title)); // 未完了のタイトルをそのまま表示します
                        } // 完了状態に合わせたタイトル表示を終了します
                        html.append("<form action=\"/complete\" method=\"post\" style=\"display:inline;\">"); // 完了操作を送信するフォームを作ります
                        html.append("<input type=\"hidden\" name=\"id\" value=\"").append(todo.id).append("\">"); // 操作対象のIDをフォームに入れます
                        html.append("<button type=\"submit\">完了</button></form>"); // 完了ボタンを作ります
                        html.append("<form action=\"/delete\" method=\"post\" style=\"display:inline;\">"); // 削除操作を送信するフォームを作ります
                        html.append("<input type=\"hidden\" name=\"id\" value=\"").append(todo.id).append("\">"); // 操作対象のIDをフォームに入れます
                        html.append("<button type=\"submit\">削除</button></form></li>"); // 削除ボタンを作ってリスト項目を閉じます
                    } // Todoをすべて追加し終えます
                } // 一覧の読み取りを終了します
                html.append("</ul></body></html>"); // HTMLのリストとページを閉じます
                message = html.toString(); // 完成したHTMLを返信用の文字列にします
                statusCode = 200; // 正常に処理できたことを示します
            } else if (path.equals("/hello")) { // URLが/helloの場合の処理です
                String query = exchange.getRequestURI().getRawQuery(); // URLのクエリ文字列を取り出します
                String name = query == null ? null : getParameterValue(query, "name"); // クエリからnameを取り出します
                message = name == null ? "こんにちは！" : "こんにちは、" + escapeHtml(name) + "さん！"; // 名前の有無に合わせて挨拶を作ります
                statusCode = 200; // 正常に処理できたことを示します
            } else if (path.equals("/todo")) { // URLが/todoの場合の処理です
                message = "Todo一覧"; // /todoで表示するメッセージを設定します
                statusCode = 200; // 正常に処理できたことを示します
            } else { // 上記以外のURLの場合の処理です
                message = "Not Found"; // 見つからないことを示すメッセージを設定します
                statusCode = 404; // ページが見つからないことを示します
            } // URLごとのメッセージ設定を終了します
            byte[] response = message.getBytes(StandardCharsets.UTF_8); // メッセージを文字化けしないUTF-8に変換します
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8"); // 返信をHTMLとしてUTF-8で表示するよう指定します
            exchange.sendResponseHeaders(statusCode, response.length); // ステータスコードと返信の長さを送ります
            try (OutputStream output = exchange.getResponseBody()) { // ブラウザへの返信用出力先を開きます
                output.write(response); // ブラウザに設定したメッセージを送ります
            } // 出力先を閉じます
        }); // すべてのURLを受け付ける処理を登録します
        server.start(); // Webサーバーを起動します
        System.out.println("サーバーを起動しました: http://localhost:8080"); // 起動したことを画面に表示します
    } // mainメソッドを終了します

    private static class Todo { // Todoの情報をまとめるAppクラス内のクラスです
        private final int id; // Todoを区別するための番号です
        private final String title; // Todoのタイトルです
        private boolean done; // Todoが完了しているかを記録します

        private Todo(int id, String title, boolean done) { // Todoの情報を設定して作ります
            this.id = id; // 引数のIDを保存します
            this.title = title; // 引数のタイトルを保存します
            this.done = done; // 引数の完了状態を保存します
        } // Todoの作成処理を終了します
    } // Appクラス内のTodoクラスを終了します

    private static String escapeHtml(String text) { // HTML内で安全に文字を表示するための処理です
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); // HTMLの特別な文字を置き換えます
    } // HTML用の文字置き換え処理を終了します

    private static String getParameterValue(String formData, String parameterName) throws IOException { // フォームやURLから指定した値を取り出します
        for (String parameter : formData.split("&")) { // &で区切られたパラメーターを順番に調べます
            String[] keyValue = parameter.split("=", 2); // パラメーターを名前と値に分けます
            String key = URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8.name()); // パラメーター名をUTF-8で読み取ります
            if (key.equals(parameterName)) { // 探している名前のパラメーターが見つかった場合です
                String value = keyValue.length > 1 ? keyValue[1] : ""; // 値がなければ空文字列にします
                return URLDecoder.decode(value, StandardCharsets.UTF_8.name()); // 値をUTF-8で読み取って返します
            } // パラメーター名の確認を終了します
        } // すべてのパラメーターの確認を終了します
        return null; // 指定された名前のパラメーターがなければnullを返します
    } // フォームやURLの値を取り出す処理を終了します
} // Appクラスを終了します
