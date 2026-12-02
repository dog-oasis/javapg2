import java.util.List; // 複数のTodoをまとめるためにListを使う

public class Main {
    public static void main(String[] args) {
        // タイトルと完了状態を指定して、2件のTodoをリストに入れる
        List<Todo> todos = List.of(
            new Todo("牛乳を買う", false),
            new Todo("ゴミを出す", true)
        );

        // リストからTodoを1件ずつ取り出し、HTMLの項目として表示する
        for (Todo todo : todos) {
            System.out.println(todo.toItem());
        }
    }
}

// 1件のTodoのタイトルと完了状態をまとめる
class Todo {
    private final String title;
    private final boolean done;

    // Todoを作るときに受け取ったタイトルと完了状態を保存する
    Todo(String title, boolean done) {
        this.title = title;
        this.done = done;
    }

    // 完了したTodoに[済]を付け、liタグで囲んだ文字列を返す
    String toItem() {
        if (done) {
            return "<li>[済] " + title + "</li>";
        }
        return "<li>" + title + "</li>";
    }
}
