# My Object Note

「白樺の森から始まる、私の一日。」をテーマにした、仕事・学習用のノートアプリです。保存にはXerialのSQLite JDBCを使います。Spring Boot、Maven、Gradleは使わず、`javac` と `java` で動かします。SQLiteサーバーを別途インストールする必要はありません。

## ブロックの使い方と画像の保存

ノートの本文・メモ・感想はそのまま引き継がれます。各項目の見出しはクリックして変更できます。「＋文章」「＋写真・画像」「＋URL」で項目を追加し、「⠿」のドラッグか「↑」「↓」で順番を変更、「×」で削除できます。最後に「保存する」を押すと、内容・見出し・並び順をまとめて保存します。URLは `http://` または `https://` を入力してください。

スクリーンショットはノート編集欄で Windows の **Ctrl＋V**、Mac の **Command＋V** で貼り付けられます。写真・画像は編集欄へのドラッグ＆ドロップ、またはファイル選択でも追加できます。画像をクリックすると拡大表示し、閉じるボタンまたはEscapeで戻れます。PNG・JPEG・GIFに対応し、1枚10MB・4000万画素以内、1ノート200項目までです。HEICなどはPNGかJPEGに変換して追加してください。現在のChrome・Edge・Safariなど、画像のクリップボード貼り付けに対応したブラウザーを使用してください。

画像本体は `data/attachments/`、元のファイル名・形式・容量・SHA-256・保存日時はSQLiteの `attachments` テーブルに保存します。保存ファイル名はランダムIDなので、同じ名前の写真を追加しても上書きしません。項目は `note_blocks` で種類・見出し・内容・画像ID・並び順を管理します。種類と添付情報を分けており、次の工程でPDF・Word・Excel・チェックリスト用の入力・表示処理を追加できる構成です。これらの追加形式はまだ実装していません。

既存DBは起動時にバージョン1から2へ更新します。更新前に `data/backups/before-blocks-*.db` を作成し、整合性を検査してから更新します。バックアップ作成に失敗した場合は更新しません。以前のTSVとそのバックアップも保持します。ブロック導入後のDBは古いアプリでは開けません。

保存に失敗した場合、SQLiteの変更を取り消し、入力中の内容は編集欄に残します。再試行できます。画像の追加中・保存中はノートの切り替えと保存の重複を防ぎます。未保存の下書きは別ノートへ移って戻っても保持し、タブを閉じる・再読み込みする際は確認を表示します。下書きの保持はブラウザーを開いている間だけなので、終了前には「保存する」を押してください。

画像のアップロード後も「保存する」が必要です。項目・ノートから削除した画像や未保存の追加画像は、バックアップからの復元を妨げないよう自動削除しません。画像容量の自動整理は今回の対象外です。`data/` 全体は引き続きGitの管理対象外です。

画像を含むバックアップは、このフォルダで次を実行します（JDKが必要です）。

```powershell
.\run.bat --backup
```

```sh
sh run.sh --backup
```

`data/backups/complete-*/` に `notebook.db` と `attachments/`、完了を示す `COMPLETE.txt` が作成されます。DBのスナップショットと画像の照合が終わるまで完了扱いにしません。失敗時の `snapshot-*` は診断用の未完了データです。バックアップは別の端末や外部媒体にもコピーして保管してください。

復元する場合はアプリを終了し、現在の `data/` を別の場所へ退避したうえで、完了したバックアップの `notebook.db` と `attachments/` を一緒に新しい `data/` へコピーして起動します。DBだけを移すと画像が表示できないため、端末間の移動でも両方をコピーしてください。

ブロック追加時の確認では、Windows・Java 21（Java 11互換でコンパイル）でJava/HTTPテストが成功しました。既存機能、v1からのバックアップ付き移行、画像・項目の保存と再起動、SQLエラー・読み取り専用DB・画像保存先に書き込めない場合の保護、バックアップコマンドと画像を含む復元を確認しています。Edgeの自動操作では、文章と画像の実際のクリップボード貼り付け、ファイルドロップ・選択、画像拡大、見出し変更・項目の追加削除とドラッグ、未保存内容の保持、失敗後の再試行、サーバー再起動後の復元が成功しました。すべて一時フォルダ内の架空データで確認し、実際の `data/` は操作していません。Mac実機・Safariでの操作は未確認です。Mac用の起動・バックアップ用スクリプトと、Intel / Apple Silicon用SQLiteライブラリを利用する構成を維持しています。

## 必要なもの（実行環境）

- JDK 11以上（Javaの開発キット）
- Webブラウザ
- `lib/sqlite-jdbc-3.54.1.0.jar`（公式配布JARを同梱。バージョンとSHA-256は `lib/README.txt`）

Javaのバージョンは、ターミナルまたはコマンドプロンプトで `java -version` と `javac -version` を実行して確認できます。両方のコマンドが使える状態にしてください。

## 起動方法

1. この `my-object-note` フォルダを開きます。
2. 次のコマンドで起動します。

macOS / Linux のターミナル:

```sh
sh run.sh
```

Windows のPowerShell:

```bat
.\run.bat
```

初回起動時はJavaのソースをコンパイルし、その後サーバーが起動します。起動したらブラウザで [http://localhost:8091](http://localhost:8091) を開いてください。終了するときは、起動したターミナルで `Ctrl+C` を押します。

標準のポート番号は `8091` です。ポートがすでに使われている場合は、別の番号を指定できます。

```sh
sh run.sh 8092
```

```bat
run.bat 8092
```

この場合は [http://localhost:8092](http://localhost:8092) を開きます。既存のTodoアプリが使う8080番ポートとは別の番号です。

## 使い方

- 左の「＋」からページを追加できます。各ページの「＋」から子ページを作れます。
- ページ名の変更と削除は、ページにマウスを合わせると表示されるアイコンから行います。
- 左側のページ名を上下にドラッグすると、同じ親のページ同士で並び替えられます。行の上端・下端に出る緑の線が移動先です。親ページを並び替えると、配下の子・孫ページも一緒に表示位置が変わります。別の親の下へ移す操作には対応せず、親子関係は変わりません。
- 並び順は保存成功後に反映し、再起動後も保持します。保存失敗時やドラッグのキャンセルでは元の順序を保ちます。新しいページは同じ親のページ一覧の末尾に追加されます。
- ページを開いて「新しいノート」を押すとノートを作成できます。
- ノートにはタイトル、本文、メモ、感想・ふりかえりを入力し、「保存する」を押します。
- 保存済みノートを開き、編集欄の「移動」から移動先を選べます。子ページ・孫ページも「親 / 子 / 孫」の名前で表示されます。「移動する」を押すと、入力中の内容も一緒に保存して移動先を開きます。新規ノートは一度保存してから移動できます。
- 移動のキャンセルや保存失敗では、入力内容と元の所属先を保持します。保存中は二重送信やEscapeによる閉じ操作を防ぎます。失敗時は選択画面内にエラーを表示し、そのまま再試行できます。
- ページを削除すると、その子ページと各ページ内のノートも削除されます。
- ホーム画面のシマエナガ画像は `src/main/resources/public/images/shimaenaga.svg` を差し替えると変更できます。PNGやJPEGを使う場合は、`index.html` の画像パスもそのファイル名に合わせて変更してください。

## 保存先と別のパソコンでの利用

ページとノートは、このフォルダ内の `data/notebook.db` に保存されます。既存の `data/notebook.tsv` がある場合は、初回起動時にバックアップしてSQLiteへ移行します。元のTSVは変更・削除しません。

学校と自宅で同じ内容を使う場合は、アプリを終了してから、`lib/` を含むプロジェクトと `data/` 全体をUSBなどでコピーしてください。学校のMacでも同じJARを使え、実行時のダウンロードは不要です。DBだけを使用中にコピーしたり、`-journal`、`-wal`、`-shm` ファイルを手動で削除したりしないでください。オンライン同期には対応していません。

移行後の更新はDBにだけ保存されます。残した古いTSVには反映されません。移行後の内容を保護するバックアップは、終了後の `data/` 全体で取ります。

## フォルダ構成

```text
my-object-note/
├── README.md
├── run.sh                       # macOS / Linux 用起動スクリプト
├── run.bat                      # Windows 用起動スクリプト
├── test.bat / test.sh            # テスト用データで動作確認
├── lib/                         # 公式JAR、ライセンス、チェックサム
├── src/
│   └── main/
│       ├── java/myobjectnote/
│       │   ├── Main.java        # 起動と設定
│       │   ├── data/            # 保存先の窓口、SQL、TSV移行
│       │   ├── model/           # Page / Note のデータ
│       │   ├── service/         # ページ・ノートの処理
│       │   └── web/             # HTTPサーバーとJSON出力
│       └── resources/public/
│           ├── index.html       # 画面の構造
│           ├── styles.css       # 色とレイアウト
│           ├── app.js           # 画面の操作
│           └── images/          # 差し替え用画像
├── build/                       # 起動時に作られるコンパイル結果
└── data/                        # 個人データ。すべてGit対象外
    ├── notebook.db             # SQLite保存データ
    ├── notebook.tsv            # 移行元。削除せず保持
    ├── migration.lock          # 二重移行を防ぐロック用ファイル
    └── backups/                # 移行前TSVのコピー
```

## SQLiteの接続とクラスの役割

```text
現在の画面 → NotebookServer → NotebookService → NotebookRepository
                                                 └─ SqliteNotebookRepository
                                                       └─ data/notebook.db
移行時だけ：NotebookMigrator → FileNotebookRepository → 既存TSVのバックアップ
```

`Main` が移行処理で確認した保存先を `NotebookService` に渡します。`NotebookRepository` の `load()` / `save()`、`Page`、`Note`、HTTP API、授業用Todoアプリは維持しています。ノート移動では画面に選択操作を追加し、既存の更新APIを利用しています。ブロック・添付機能は追加していません。

接続は次の仕組みです。

1. `lib/` のJARをクラスパス（Javaがライブラリを探す場所）に追加します。
2. JDBCがJAR内のドライバーを自動検出します。
3. `DriverManager.getConnection("jdbc:sqlite:" + DBの絶対パス, 設定)` で接続します。
4. XerialがOSとCPUに合うネイティブライブラリをOSの一時フォルダへ取り出します。
5. 処理が終わったら接続を閉じます。接続し直すときに、存在しないDBを自動生成しない設定です。

Windows x64、Intel Mac、Apple Silicon Mac向けのライブラリが通常版JARに入っています。この版ではSLF4JがなくてもJava標準のログ機能が使われるため、追加のSLF4J用JARは必要ありません。

公式配布元：https://github.com/xerial/sqlite-jdbc/releases/tag/3.54.1.0

追加・変更した主なファイルは次のとおりです。

| ファイル | 変更と役割 |
|---|---|
| `data/SqliteNotebookRepository.java` | 追加。SQLのCRUD、トランザクション、更新番号の照合 |
| `data/DatabaseSchema.java` | 追加。テーブル作成、DBの識別・バージョン・整合性検査 |
| `data/NotebookMigrator.java` | 追加。バックアップ、一時DBへの移行、全項目照合 |
| `data/NotebookValidation.java` | 追加。ID重複・親子関係の検査、データ比較 |
| `Main.java` | 変更。起動時に移行処理を呼びSQLite保存先を選択 |
| `run.bat` / `run.sh` | 変更。JARをクラスパスに追加、Java 11互換でコンパイル |
| `test.bat` / `test.sh` | 追加。実データに触れずテストを一括実行 |
| `.gitignore` | 変更。採用した配布用JARだけを除外の例外に指定 |
| `lib/` | 追加。公式JAR、2種類のライセンス文書、公式チェックサム、入手元の説明 |
| `src/test/java/myobjectnote/data/` | 追加。保存・移行・HTTPのテストと共通処理 |
| `README.md` | 更新。起動、接続、SQL、移行、保護、テストの説明 |

表の `Main.java` と `data/` のJavaファイルは `src/main/java/myobjectnote/` 内です。

## テーブル構造

TEXTは文字列、INTEGERは整数です。主キーは行を識別するID、外部キーは他の行への参照です。現在のIDを引き継ぎます。

| 表 | 列 | 意味・条件 |
|---|---|---|
| `pages` | `id TEXT` | 主キー、必須 |
| | `name TEXT` | ページ名、必須 |
| | `parent_id TEXT` | 親の `pages.id`。最上位はNULL |
| | `list_order INTEGER` | 0以上の並び順、必須 |
| `notes` | `id TEXT` | 主キー、必須 |
| | `page_id TEXT` | 所属先の `pages.id`、必須 |
| | `title TEXT` | タイトル、必須 |
| | `body TEXT` | 本文、必須 |
| | `memo TEXT` | メモ、必須 |
| | `reflection TEXT` | 感想・ふりかえり、必須 |
| | `updated_at INTEGER` | 現在と同じミリ秒の更新日時、必須 |
| | `list_order INTEGER` | 同時刻のノートの順序も保持、必須 |
| `app_meta` | `key TEXT` | 設定名、主キー、必須 |
| | `value TEXT` | 設定値、必須 |

`app_meta` には初期化済みかを示す `initialized`、多重起動時の上書きを防ぐ `revision`、TSV移行時の `migration_source_sha256` と `migration_completed_at` を保存します。構造のバージョンは `PRAGMA user_version=1`、アプリの識別には `application_id` を使います。

```text
親ページ 1 ── 複数の子ページ
ページ   1 ── 複数のノート
```

外部キーは接続ごとに有効化します。ページ削除時は `ON DELETE CASCADE` により子ページとノートも削除します。移行元の並び順を保てるよう、親が後に出てくる場合の参照検査はトランザクションの確定時まで待ちます。親子の循環はJava側で拒否します。`pages.parent_id` と `notes.page_id` に検索用インデックスを作成します。

## SQLで行うCRUD

| 操作 | SQL | 実装 |
|---|---|---|
| 作成 Create | `INSERT` | 新しいIDのページ・ノートを登録 |
| 取得 Read | `SELECT ... ORDER BY list_order, id` | 元の順序で読み込み |
| 更新 Update | `UPDATE ... WHERE id=?` | 変更された行だけ更新 |
| 削除 Delete | `DELETE ... WHERE id=?` | 保存案から消えたIDだけ削除 |

`SqliteNotebookRepository.writeChanges()` にSQLがあります。例えばページ名の更新は `UPDATE pages SET name=?,parent_id=?,list_order=? WHERE id=?` です。`PreparedStatement` の `?` に値を渡し、引用符を含む文章も安全に保存します。全件削除して登録し直す方式や、削除を伴う `INSERT OR REPLACE` は使いません。

## 移行と保存失敗時の保護

初回移行は次の順序です。

1. `migration.lock` をロックして二重移行を防ぎます。
2. DBがあれば構造・管理情報・整合性を検査し、そのDBを使います。TSVを再取り込みしません。
3. DBがなくTSVがある場合、内容を `data/backups/` にコピーし、バイト単位で照合します。
4. バックアップを読み、ID重複、親子の循環、存在しない所属先などを検査します。
5. 新しい一時DBでテーブル作成と登録を1つのトランザクションにまとめます。
6. 全項目・ID・日時・並び順を照合し、`integrity_check` と `foreign_key_check` を確認します。
7. 一時DBを閉じて開き直し、再照合します。元TSVが途中で変化していないことも確認します。
8. 既存ファイルを置き換えない方法で `notebook.db` として採用し、さらに再読み込みで照合します。

DBもTSVもなければ、従来と同じ見本データを作成します。空のTSVや、利用者が全件削除したDBでは見本を復活させません。壊れたDBや未知のバージョンのDBは、初期化せずエラーで停止します。失敗時の一時DBは診断用に残す場合がありますが、Gitには入りません。

通常保存は「メモリのコピーで変更案を作成 → SQLをまとめて実行 → 確定成功後だけメモリへ反映」です。途中で失敗すればSQLを `ROLLBACK` し、メモリも変更前を維持します。更新番号が読み込み時と異なる場合も保存を中止し、別のアプリによる更新を上書きしません。この場合はアプリを再起動して読み直してください。

書き込み開始時に `BEGIN IMMEDIATE` 相当のロックを取り、待ち時間は1500ミリ秒です。復旧用記録は `journal_mode=DELETE`、同期は `synchronous=FULL` とします。今回のXerial版は `commit()` の後に次のトランザクションも開始するため、1処理1接続の実装では `setAutoCommit(true)` で現在のトランザクションだけを確定します。確定失敗時はSQLの `ROLLBACK` を実行します。

サーバーを起動せず、移行と検査だけを行うこともできます。旧アプリを終了してから実行してください。通常は起動スクリプトが自動で移行します。

```bat
rem Windows（コンパイル後）
java -cp "build;lib/*" myobjectnote.data.NotebookMigrator data
```

```sh
# Mac（コンパイル後）
java -cp 'build:lib/*' myobjectnote.data.NotebookMigrator data
```

## コンパイルと実行の中身

起動スクリプトはソースの一覧を `build/sources.list` に作り、Java 11互換でコンパイルします。

```bat
rem Windows
javac --release 11 --add-modules jdk.httpserver -encoding UTF-8 -cp "lib/*" -d build @build/sources.list
java --add-modules jdk.httpserver -cp "build;lib/*" myobjectnote.Main 8091
```

```sh
# Mac
javac --release 11 --add-modules jdk.httpserver -encoding UTF-8 -cp 'lib/*' -d build @build/sources.list
java --add-modules jdk.httpserver -cp 'build:lib/*' myobjectnote.Main 8091
```

WindowsとMacではクラスパスの区切りが `;` と `:` で異なります。スクリプトが切り替えを担当します。学校へ持ち運ぶ前にJARが `lib/` にあることを確認してください。

## Gitに入れるもの・入れないもの

`.gitignore` では `data/` 全体、DBとその補助ファイル、バックアップ、生成クラスを除外します。`*.jar` の除外から外すのは `/lib/sqlite-jdbc-3.54.1.0.jar` だけです。他のJARは自動では管理対象にしません。

```sh
git check-ignore -v data/notebook.db data/notebook.tsv data/backups/example.tsv
git ls-files -- data '*.db' '*.tsv'
```

下のコマンドで個人データが表示されないことを確認できます。Gitから取得しただけでは自分のノートは付いてきません。個人データは終了後に別途コピーします。

## テスト方法

```bat
rem Windows PowerShell
.\test.bat
```

```sh
# Mac
sh test.sh
```

ノート移動とページ並び替えのブラウザ操作は、Python 3とインストール済みのEdgeまたはChromeでも確認できます。追加のPythonパッケージは不要です。

```sh
python src/test/browser/note_move_test.py
```

このテストもアプリと架空のノートを一時フォルダへコピーして実行します。ページの階層表示、キャンセル、保存失敗時の入力保持、二重送信防止、移動後の再読み込みを確認します。ブラウザ起動や子プロセスの終了が制限される環境では、実行権限が必要です。

ノート移動では既存の `/api/notes/update` を使用します。同じノートIDと編集欄の全内容、移動先の `pageId` を送信し、SQLiteの `notes.page_id` を更新します。複製は作りません。SQL保存成功後にだけ画面側の所属先を変更するので、保存失敗時は元のページと入力内容を維持します。テーブルやJavaの本体処理の変更は不要でした。

ページの並び替えは `/api/pages/reorder` に移動するID、基準のID、`before` / `after` を送ります。`NotebookService.reorderPage()` が同じ親かを検査し、その親のページが占める位置だけを入れ替えて保存します。既存の `pages.list_order` とトランザクションをそのまま利用するため、テーブル変更や既存データの移行はありません。`parent_id`、ノートの所属先・本文・更新日時は変えません。画面は保存成功後に一覧だけを更新し、編集中の入力欄は描き直しません。

並び替え追加後はWindowsでJava・HTTPの66ケースが成功しました。新規ページの末尾追加、同じ親のページの上下移動、異なる親への操作の拒否、SQLエラー・DBロック・確定時ロック・読み取り専用時の取り消し、サーバー再起動後の保持を確認しています。Edgeの自動操作ではマウスでドラッグを開始し、ヘッドレス環境のドロップをCDPで完了させて、移動先の線、子孫の表示、編集中の文章の保持、失敗後の再試行と再読み込みを確認しました。編集欄への誤ったドロップでも文章にIDを挿入しません。Mac実機・他ブラウザ・タッチ操作は未確認です。

WindowsのEdgeヘッドレスブラウザで、子・孫ページの選択、キャンセルとEscapeでの入力保持、保存エラーと再試行、保存中の操作抑止、複製されないこと、再読み込み後の保持を確認しました。HTTPテストでは実際のサーバー再起動後の保持も確認しています。既存の60ケースも成功しています。Mac実機と他ブラウザでの操作は未確認です。

テストはOSの一時フォルダに架空データを作り、終了後に削除します。実際の `data/` は操作しません。HTTPテストも空白を含む別フォルダにソースとJARをコピーし、その中で実際の起動スクリプトを実行します。

| テストファイル | 確認内容 |
|---|---|
| `SaveFailureTest.java` | 既存のTSV保存の正常時・失敗時の回帰確認 |
| `data/NotebookMigrationTest.java` | バックアップ、全項目照合、再取り込み防止、不正データ・未知のDBの保護 |
| `data/SqliteNotebookRepositoryTest.java` | CRUD、途中エラー、開始時と確定時のロック、読み取り専用、再試行、再起動、初期化失敗、多重起動 |
| `data/NotebookHttpTest.java` | 起動スクリプト、HTTP経由のCRUDと保存失敗、再起動、静的ファイルの一致 |
| `data/NotebookBlocksTest.java` | ブロック・画像の保存、旧DB更新、移行前バックアップ、保存失敗・不正画像・破損ファイルの保護、画像を含むバックアップ復元 |
| `browser/block_checks.py` | 既存のブラウザーテストから呼び出す、項目操作・画像貼り付け・ドロップ・プレビュー・失敗時の保持の確認 |
| `data/TestSupport.java` | テスト用データと一時フォルダの管理 |

読み取り専用ファイルによる失敗試験はWindows専用です。他OSでは同じ属性でも書き換えが可能な場合があるため、それ以外のロック・SQLエラー試験を使います。

## SQLite導入時に確認した結果

環境はWindows x64（OSバージョン10.0.26300、Intel64 Family 6 Model 142）、Java / javacはTemurin 21.0.13.1です。公式配布JARのSHA-256は公式チェックサムと一致しました。

| 項目 | 結果 |
|---|---|
| Java 11互換での全ソースのコンパイル | 成功（`--release 11`） |
| 既存TSV保存の回帰テスト | 14ケース成功 |
| TSV移行・不正データ・移行途中のSQL失敗 | 15ケース成功 |
| SQLiteのCRUD・各種失敗・再保存・再起動 | 30ケース成功 |
| 実際のWindows起動スクリプト・HTTP・静的ファイル・再起動 | 1ケース成功 |
| DB・TSV・バックアップのGit除外 | 確認済み |
| 画面用ソースと授業用Todoアプリ | 変更なしを差分で確認 |

Mac用のクラスパス、起動スクリプト、Intel / Apple Silicon向けのJAR内容は確認しましたが、Mac実機での実行は未確認です。Java 11の実行環境での起動、ブラウザでの見た目の目視、実際のディスク満杯・停電・プロセス強制終了からの復旧、USBでの実機間移動も未確認です。SQLエラーと実際のファイルロックによる失敗試験で代替できる範囲だけを確認しています。
