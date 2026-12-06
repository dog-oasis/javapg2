package myobjectnote.data;

import myobjectnote.model.NoteBlock;
import myobjectnote.service.NotebookService;
import java.nio.file.*;
import java.util.*;
import static myobjectnote.data.TestSupport.*;

public final class NotebookAppearanceTest {
    private static AppearanceStore store(Path folder) { return new AppearanceStore(folder.resolve("notebook.db")); }
    private static AppearanceStore.State choice(String image, long version) { return new AppearanceStore.State("#ffffff", "dark", "xlarge", image, "cm9vdA==\tstar\nb3RoZXI=\tnone", version); }
    private static void same(AppearanceStore.State a, AppearanceStore.State b) {
        check(a.accent.equals(b.accent) && a.mode.equals(b.mode) && a.font.equals(b.font) && a.image.equals(b.image) && a.icons.equals(b.icons) && a.version == b.version, "appearance changed unexpectedly");
    }
    public static void main(String[] args) throws Exception {
        test("appearance defaults / SQLite persistence / note and task isolation / restart / reset", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var before = disk(folder); var settings = store(folder);
            same(AppearanceStore.defaults(), settings.read());
            var home = new HomeTaskStore(folder.resolve("notebook.db")); var homeBefore = home.load();
            var saved = settings.save(choice("nature", 0)); same(saved, store(folder).read());
            NotebookValidation.requireSame(before, repo.load());
            repo.save(before); same(saved, settings.read()); check(home.read().version == homeBefore.version, "settings overwrote task state");
            var initial = AppearanceStore.defaults(); var reset = settings.save(new AppearanceStore.State(initial.accent, initial.mode, initial.font, initial.image, initial.icons, saved.version));
            same(reset, store(folder).read()); NotebookValidation.requireSame(before, disk(folder));
        });
        test("appearance save rollback / retry / stale screen and lost-response retry / invalid values", folder -> {
            NotebookMigrator.open(folder).save(seed()); var settings = store(folder); var saved = settings.save(choice("none", 0));
            sql(folder, "CREATE TRIGGER fail_appearance BEFORE UPDATE ON app_meta WHEN NEW.key='appearance.font' BEGIN SELECT RAISE(ABORT,'failure'); END");
            var next = new AppearanceStore.State("#3498ac", "light", "large", "city", "", saved.version);
            fails(() -> settings.save(next)); same(saved, settings.read());
            sql(folder, "DROP TRIGGER fail_appearance"); var success = settings.save(next); same(success, settings.save(next));
            fails(() -> settings.save(choice("flowers", saved.version))); same(success, settings.read());
            for (var bad : List.of(new AppearanceStore.State("red", "light", "large", "desk", "", success.version),
                    new AppearanceStore.State("#000000", "invalid", "large", "desk", "", success.version),
                    new AppearanceStore.State("#000000", "light", "large", "../../outside", "", success.version),
                    new AppearanceStore.State("#000000", "light", "large", "desk", "cm9vdA==\t<script>", success.version))) {
                try { settings.save(bad); throw new AssertionError("invalid setting accepted"); } catch (IllegalArgumentException expected) {}
                same(success, settings.read());
            }
        });
        test("home photo copy / shared trash permanent deletion protects home image / backup restores settings and bytes", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var service = new NotebookService(repo);
            Path source = folder.resolve("original.png"); Files.write(source, NotebookBlocksTest.image()); byte[] original = Files.readAllBytes(source);
            var files = new AttachmentStore(folder); var image = files.save("original.png", original);
            var saved = store(folder).save(choice("attachment:" + image.id, 0));
            var note = service.addNote("child", "shared", "", "", "", List.of(new NoteBlock("shared", "image", "photo", "", image.id)));
            service.deleteNote(note.getId()); service.emptyTrash();
            check(files.find(image.id) != null && Arrays.equals(original, files.read(files.find(image.id))), "home image deleted with trash");
            check(Arrays.equals(original, Files.readAllBytes(source)), "original photo changed");
            Path backup = NotebookBackup.create(folder); same(saved, store(backup).read());
            check(Arrays.equals(original, new AttachmentStore(backup).read(new AttachmentStore(backup).find(image.id))), "backup lost custom photo");
            var reset = AppearanceStore.defaults(); store(folder).save(new AppearanceStore.State(reset.accent, reset.mode, reset.font, reset.image, reset.icons, saved.version));
            check(Arrays.equals(original, Files.readAllBytes(source)), "reset changed original photo");
        });
    }
}
