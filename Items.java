public class Items { // Itemsという名前のクラスを定義する
    public static void main(String[] args) { // プログラムはここから実行される
        String[] todos = {"牛乳を買う", "", "パンを買う","掃除をする"}; // 3件の買い物を文字列の配列に入れる
        boolean[] done = {true, false, false, false}; // todosと同じ順番で、完了ならtrue、未完了ならfalseを入れる
        for (int i = 0; i < todos.length; i++) { // 先頭の0番目から最後の項目まで順に繰り返す
            String title = todos[i]; // 配列のi番目の項目を取り出す
            if (title.isEmpty()) { // 項目が空の文字列かどうかを調べる
                continue; // 空の項目は表示せず、次の項目へ進む
            } // if文の終わり
            if (done[i]) { // i番目の項目が完了しているかを調べる
                System.out.println("<li>[済] " + title + "</li>"); // 完了した項目は先頭に[済]を付けて表示する
            } else { // i番目の項目が未完了の場合
                System.out.println("<li>" + title + "</li>"); // 未完了の項目はliタグで囲んで表示する
            } // 完了と未完了を出し分けるif文の終わり
        } // for文の終わり
    } // mainメソッドの終わり
} // Itemsクラスの終わり
