package myobjectnote.data;

import myobjectnote.model.Checklist;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.*;
import java.time.*;

/** Independent rows in the same SQLite database; notebook saves never replace them. */
public final class HomeTaskStore {
    private final Path database;
    private final Clock clock;
    public HomeTaskStore(Path database) { this(database, Clock.systemDefaultZone()); }
    public HomeTaskStore(Path database, Clock clock) { this.database = database.toAbsolutePath(); this.clock = clock; }
    public static final class State {
        public final String tasks, routines, date;
        public final long version;
        State(String tasks, String routines, String date, long version) {
            this.tasks = tasks; this.routines = routines; this.date = date; this.version = version;
        }
    }
    public static final class Conflict extends IOException {
        public Conflict() { super("別の画面でタスクが変更されています。入力内容は残しています。内容をコピーして保管し、別の画面での変更を確認してください。"); }
    }
    @FunctionalInterface private interface Work { State run(Connection connection) throws SQLException, IOException; }
    private State transaction(Work work) throws IOException {
        org.sqlite.SQLiteConfig config = new org.sqlite.SQLiteConfig();
        config.resetOpenMode(org.sqlite.SQLiteOpenMode.CREATE); config.setBusyTimeout(1500);
        config.setSynchronous(org.sqlite.SQLiteConfig.SynchronousMode.FULL);
        config.setTransactionMode(org.sqlite.SQLiteConfig.TransactionMode.IMMEDIATE);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database, config.toProperties())) {
            connection.setAutoCommit(false);
            try {
                DatabaseSchema.check(connection);
                State state = work.run(connection);
                connection.setAutoCommit(true); return state;
            } catch (SQLException | IOException | RuntimeException exception) {
                try (Statement sql = connection.createStatement()) { sql.executeUpdate("ROLLBACK"); }
                catch (SQLException rollback) { exception.addSuppressed(rollback); }
                throw exception;
            }
        } catch (SQLException exception) { throw new IOException("タスクを保存できませんでした。空き容量と保存先を確認し、「保存する」で再試行してください。", exception); }
    }
    private String today() { return LocalDate.now(clock).toString(); }
    private State read(Connection connection) throws SQLException, IOException {
        try (Statement sql = connection.createStatement(); ResultSet rows = sql.executeQuery("SELECT tasks,routines,routine_date,version FROM home_tasks_state WHERE id=1")) {
            if (!rows.next()) return new State(Checklist.EMPTY, Checklist.EMPTY, today(), 0);
            State state = new State(rows.getString(1), rows.getString(2), rows.getString(3), rows.getLong(4));
            try {
                Checklist.parse(state.tasks); Checklist.parse(state.routines); LocalDate.parse(state.date);
                if (state.version < 0) throw new IllegalArgumentException();
            } catch (RuntimeException exception) { throw new IOException("タスクの保存内容を確認できません。元データを変更せず停止します。バックアップを確認してください。", exception); }
            return state;
        }
    }
    private void write(Connection connection, State state) throws SQLException {
        try (PreparedStatement sql = connection.prepareStatement("INSERT INTO home_tasks_state(id,tasks,routines,routine_date,version) VALUES(1,?,?,?,?) ON CONFLICT(id) DO UPDATE SET tasks=excluded.tasks,routines=excluded.routines,routine_date=excluded.routine_date,version=excluded.version")) {
            sql.setString(1, state.tasks); sql.setString(2, state.routines); sql.setString(3, state.date); sql.setLong(4, state.version); sql.executeUpdate();
        }
    }
    /** Read without a daily reset, for backup verification. */
    public synchronized State read() throws IOException { return transaction(this::read); }
    public synchronized State load() throws IOException {
        return transaction(connection -> {
            State current = read(connection);
            if (current.date.equals(today())) return current;
            State reset = new State(current.tasks, Checklist.reset(current.routines), today(), Math.addExact(current.version, 1));
            write(connection, reset); return reset;
        });
    }
    public synchronized State save(String tasks, String routines, long version, String date) throws IOException {
        Checklist.parse(tasks); Checklist.parse(routines);
        return transaction(connection -> {
            State current = read(connection);
            String routineValues = today().equals(date) ? routines : Checklist.reset(routines);
            if (version != current.version) {
                if (current.tasks.equals(tasks) && current.routines.equals(routineValues) && current.date.equals(today())) return current;
                throw new Conflict();
            }
            State next = new State(tasks, routineValues, today(), Math.addExact(current.version, 1));
            write(connection, next); return next;
        });
    }
}
