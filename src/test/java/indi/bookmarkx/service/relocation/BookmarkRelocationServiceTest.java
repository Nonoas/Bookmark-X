package indi.bookmarkx.service.relocation;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import indi.bookmarkx.model.BookmarkNodeModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarkRelocationServiceTest {

    @TempDir
    Path directory;

    @Test
    void recoversUniqueAnchorWhenSnapshotIsMissing() throws Exception {
        Fixture fixture = fixture();
        BookmarkNodeModel bookmark = bookmark(0, "public void handleCallback() {");
        bookmark.setSnapshotId(TextLineUtil.sha256("missing-snapshot"));

        Optional<?> plan = findPlan(fixture, bookmark,
                "header\ninserted\npublic void handleCallback() {");

        assertEquals(2, newLine(plan.orElseThrow()));
    }

    @Test
    void rejectsSnapshotWithUnexpectedContentHash() throws Exception {
        Fixture fixture = fixture();
        BookmarkNodeModel bookmark = bookmark(1, "target();");
        attachSnapshot(fixture, bookmark, "before\ntarget();\nafter");
        bookmark.setBaseContentHash(TextLineUtil.hashText("different source"));

        Optional<?> plan = findPlan(fixture, bookmark,
                "before\ninserted\ntarget();\nafter");

        assertTrue(plan.isEmpty());
    }

    @Test
    void validSnapshotCanRelocateShortAnchor() throws Exception {
        Fixture fixture = fixture();
        BookmarkNodeModel bookmark = bookmark(1, "target();");
        attachSnapshot(fixture, bookmark, "before\ntarget();\nafter");

        Optional<?> plan = findPlan(fixture, bookmark,
                "before\ninserted\ntarget();\nafter");

        assertEquals(2, newLine(plan.orElseThrow()));
    }

    @Test
    void recoversUniqueAnchorWhenLiveLineNoLongerMatchesSnapshot() throws Exception {
        Fixture fixture = fixture();
        String anchor = "public void handleCallback() {";
        BookmarkNodeModel bookmark = bookmark(1, anchor);
        attachSnapshot(fixture, bookmark, "header\n" + anchor + "\nbody\nend");
        // The editor already moved the bookmark after a local insertion.
        bookmark.setLine(2);

        Optional<?> plan = findPlan(fixture, bookmark,
                "external insertion\nlocal insertion\nheader\n" + anchor + "\nbody\nend");

        assertEquals(3, newLine(plan.orElseThrow()));
    }

    @Test
    void staleSnapshotDoesNotDisambiguateDuplicateAnchors() throws Exception {
        Fixture fixture = fixture();
        String anchor = "public void handleCallback() {";
        BookmarkNodeModel bookmark = bookmark(1, anchor);
        attachSnapshot(fixture, bookmark, "header\n" + anchor + "\nbody\nend");
        bookmark.setLine(2);

        Optional<?> plan = findPlan(fixture, bookmark,
                "external insertion\nlocal insertion\nheader\n" + anchor + "\nbody\nend\nnoise\n" + anchor);

        assertTrue(plan.isEmpty());
    }

    @Test
    void missingSnapshotDoesNotRelocateToMixedSignatureCandidate() throws Exception {
        Fixture fixture = fixture();
        BookmarkNodeModel bookmark = bookmark(0,
                "public Map<String, Object> execute(Map<String, Object> req,");
        String current = "header\n"
                + "public Map<String, Object> execute(Map<String, Object> req, Payload payload) {\n"
                + "public Map<String, Object> execute(Map<String, Object> req,\n"
                + "        String payload) {";

        assertTrue(findPlan(fixture, bookmark, current).isEmpty());
    }

    private Fixture fixture() {
        BookmarkSnapshotStore store = new BookmarkSnapshotStore(
                directory.resolve("IntelliJIdea2026.3").toFile(), "project");
        Project project = (Project) Proxy.newProxyInstance(Project.class.getClassLoader(),
                new Class<?>[]{Project.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getService") && args[0] == BookmarkSnapshotStore.class) {
                        return store;
                    }
                    throw new UnsupportedOperationException(method.toString());
                });
        return new Fixture(new BookmarkRelocationService(project), store, new LightVirtualFile("Example.java"));
    }

    private BookmarkNodeModel bookmark(int line, String anchor) {
        BookmarkNodeModel bookmark = new BookmarkNodeModel();
        bookmark.setLine(line);
        bookmark.setAnchorLineText(anchor);
        bookmark.setAnchorLineHash(TextLineUtil.hashLine(anchor));
        return bookmark;
    }

    private void attachSnapshot(Fixture fixture, BookmarkNodeModel bookmark, String text) {
        BookmarkSnapshotStore.Snapshot snapshot = fixture.store.writeSnapshot(fixture.file, text).orElseThrow();
        bookmark.setSnapshotId(snapshot.getId());
        bookmark.setBaseContentHash(snapshot.getContentHash());
    }

    private Optional<?> findPlan(Fixture fixture, BookmarkNodeModel bookmark, String currentText) throws Exception {
        Method method = BookmarkRelocationService.class.getDeclaredMethod(
                "findRelocationPlan", VirtualFile.class, BookmarkNodeModel.class, List.class);
        method.setAccessible(true);
        return (Optional<?>) method.invoke(fixture.service, fixture.file, bookmark, TextLineUtil.splitLines(currentText));
    }

    private int newLine(Object plan) throws Exception {
        Field field = plan.getClass().getDeclaredField("newLine");
        field.setAccessible(true);
        return field.getInt(plan);
    }

    private static final class Fixture {
        private final BookmarkRelocationService service;
        private final BookmarkSnapshotStore store;
        private final VirtualFile file;

        private Fixture(BookmarkRelocationService service, BookmarkSnapshotStore store, VirtualFile file) {
            this.service = service;
            this.store = store;
            this.file = file;
        }
    }
}
