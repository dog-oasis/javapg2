package myobjectnote;

import myobjectnote.data.NotebookMigrator;
import myobjectnote.service.NotebookService;
import myobjectnote.web.NotebookServer;
import java.nio.file.Path;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--backup")) {
            System.out.println("画像を含むバックアップを作成しました: " + myobjectnote.data.NotebookBackup.create(Path.of("data")));
            return;
        }
        int port = args.length == 0 ? 8091 : Integer.parseInt(args[0]);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("ポート番号は1〜65535で指定してください。");
        NotebookService service = new NotebookService(NotebookMigrator.open(Path.of("data")));
        try {
            NotebookServer.start(service, port);
        } catch (java.net.BindException exception) {
            System.err.println("ポート " + port + " はすでに使われています。別の番号で起動してください: ./run.sh 8092");
            System.exit(1);
        }
    }
}
