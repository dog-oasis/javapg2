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
        check(a.theme.equals(b.theme) && a.accent.equalsIgnoreCase(b.accent) && a.secondary.equalsIgnoreCase(b.secondary)
                && a.support.equalsIgnoreCase(b.support) && a.background.equalsIgnoreCase(b.background)
                && a.mode.equals(b.mode) && a.font.equals(b.font) && a.image.equals(b.image) && a.icons.equals(b.icons)
                && a.version == b.version, "appearance changed unexpectedly");
    }
    public static void main(String[] args) throws Exception {
        test("appearance defaults / SQLite persistence / note and task isolation / restart / reset", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var before = disk(folder); var settings = store(folder);
            same(AppearanceStore.defaults(), settings.read());
            var home = new HomeTaskStore(folder.resolve("notebook.db")); var homeBefore = home.load();
            var saved = settings.save(choice("nature", 0)); same(saved, store(folder).read());
            NotebookValidation.requireSame(before, repo.load());
            repo.save(before); same(saved, settings.read()); check(home.read().version == homeBefore.version, "settings overwrote task state");
            var initial = AppearanceStore.defaults(); var reset = settings.save(new AppearanceStore.State(initial.theme, initial.accent, initial.secondary, initial.support,
                    initial.background, initial.mode, initial.font, initial.image, initial.icons, saved.version));
            same(reset, store(folder).read()); NotebookValidation.requireSame(before, disk(folder));
        });
        test("legacy accent settings retain their choice / theme palette persists together", folder -> {
            NotebookMigrator.open(folder);
            sql(folder, "INSERT INTO app_meta(key,value) VALUES('appearance.accent','#123456'),('appearance.image','flowers'),('appearance.mode','dark')");
            var settings = store(folder); var legacy = settings.read();
            check(legacy.theme.equals("custom") && legacy.accent.equals("#123456") && legacy.image.equals("flowers"), "legacy appearance choice was not preserved");
            var theme = new AppearanceStore.State("blue-orange", "#254D78", "#ED913E", "#B9CDE0", "#F3F6FA", "dark", "large", legacy.image, legacy.icons, legacy.version);
            var saved = settings.save(theme); same(saved, store(folder).read());
            check(saved.theme.equals("blue-orange") && saved.secondary.equalsIgnoreCase("#ed913e") && saved.background.equalsIgnoreCase("#f3f6fa"), "theme palette was not stored as a set");
            check(saved.image.equals("flowers"), "theme save replaced historical home image setting");
        });
        test("monthly themes and previous favorite colors survive save and reopen", folder -> {
            var repo = NotebookMigrator.open(folder); repo.save(seed()); var before = disk(folder);
            var settings = store(folder); var current = settings.read();
            for (String id : List.of("ruby-red", "royal-blue", "amethyst", "emerald", "sunflower", "coral-orange", "berry-pink", "pearl-white",
                    "monthly-new-year", "monthly-valentine", "monthly-mimosa", "monthly-sakura", "monthly-fresh-green", "monthly-hydrangea",
                    "monthly-star-festival", "monthly-summer-ocean", "monthly-moonlight", "monthly-halloween", "monthly-autumn-leaves", "monthly-christmas")) {
                current = settings.save(new AppearanceStore.State(id, "#284C3B", "#A44445", "#D3B576", "#F7F7F0",
                        "dark", "large", current.image, current.icons, current.version));
                same(current, store(folder).read());
                current = settings.save(new AppearanceStore.State(current.theme, current.accent, current.secondary, current.support,
                        current.background, "light", current.font, current.image, current.icons, current.version));
                same(current, store(folder).read());
            }
            NotebookValidation.requireSame(before, disk(folder));
        });
        test("appearance save rollback / retry / stale screen and lost-response retry / invalid values", folder -> {
            NotebookMigrator.open(folder).save(seed()); var settings = store(folder); var saved = settings.save(choice("none", 0));
            sql(folder, "CREATE TRIGGER fail_appearance BEFORE UPDATE ON app_meta WHEN NEW.key='appearance.font' BEGIN SELECT RAISE(ABORT,'failure'); END");
            var next = new AppearanceStore.State("#3498ac", "light", "large", "city", "", saved.version);
            fails(() -> settings.save(next)); same(saved, settings.read());
            sql(folder, "DROP TRIGGER fail_appearance"); var success = settings.save(next); same(success, settings.save(next));
            fails(() -> settings.save(choice("flowers", saved.version))); same(success, settings.read());
            for (var bad : List.of(new AppearanceStore.State("red", "light", "large", "desk", "", success.version),
                    new AppearanceStore.State("unknown", "#000000", "#000000", "#ffffff", "#ffffff", "light", "large", "desk", "", success.version),
                    new AppearanceStore.State("custom", "#000000", "not-a-color", "#ffffff", "#ffffff", "light", "large", "desk", "", success.version),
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
            var reset = AppearanceStore.defaults(); store(folder).save(new AppearanceStore.State(reset.theme, reset.accent, reset.secondary, reset.support,
                    reset.background, reset.mode, reset.font, reset.image, reset.icons, saved.version));
            check(Arrays.equals(original, Files.readAllBytes(source)), "reset changed original photo");
        });
    }
}
