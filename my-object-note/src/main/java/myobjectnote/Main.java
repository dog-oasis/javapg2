package myobjectnote;

import myobjectnote.data.FileNotebookRepository;
import myobjectnote.service.NotebookService;
import myobjectnote.web.NotebookServer;
import java.nio.file.Path;

public final class Main {
    private Main() {}

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 8091 : Integer.parseInt(args[0]);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("ポート番号は1〜65535で指定してください。");
        NotebookService service = new NotebookService(new FileNotebookRepository(Path.of("data", "notebook.tsv")));
        try {
            NotebookServer.start(service, port);
        } catch (java.net.BindException exception) {
            System.err.println("ポート " + port + " はすでに使われています。別の番号で起動してください: ./run.sh 8092");
            System.exit(1);
        }
    }
}
