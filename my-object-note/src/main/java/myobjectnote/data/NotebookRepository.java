package myobjectnote.data;

import java.io.IOException;

/** 保存先を差し替えられるようにしたデータアクセスの窓口です。 */
public interface NotebookRepository {
    NotebookData load() throws IOException;
    void save(NotebookData data) throws IOException;
}
