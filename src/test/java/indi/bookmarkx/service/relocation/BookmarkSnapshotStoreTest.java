package indi.bookmarkx.service.relocation;

import com.google.gson.Gson;
import com.intellij.testFramework.LightVirtualFile;
import indi.bookmarkx.model.po.BookmarkPO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookmarkSnapshotStoreTest {

    @TempDir
    Path directory;

    @Test
    void preservesPreviousContentWhenAnotherBookmarkRefreshesTheFile() {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.2");
        LightVirtualFile file = new LightVirtualFile("Example.java");
        BookmarkSnapshotStore.Snapshot first = store.writeSnapshot(file, "before\ntarget();").orElseThrow();
        BookmarkSnapshotStore.Snapshot second = store.writeSnapshot(file, "inserted\nbefore\ntarget();").orElseThrow();

        assertNotEquals(first.getId(), second.getId());
        assertEquals("before\ntarget();", store.readSnapshot(first.getId(), first.getContentHash()).orElseThrow());
        assertEquals("inserted\nbefore\ntarget();", store.readSnapshot(second.getId(), second.getContentHash()).orElseThrow());
    }

    @Test
    void sharesSnapshotsAcrossIdeVersions() {
        BookmarkSnapshotStore.Snapshot snapshot = store("IntelliJIdea2026.2")
                .writeSnapshot(new LightVirtualFile("Example.java"), "target();").orElseThrow();
        assertEquals("target();", store("IntelliJIdea2026.3")
                .readSnapshot(snapshot.getId(), snapshot.getContentHash()).orElseThrow());
    }

    @Test
    void readsLegacySnapshotFromPreviousIdeAndRejectsOverwrittenContent() throws Exception {
        String id = TextLineUtil.sha256("legacy-snapshot");
        Path path = directory.resolve("IntelliJIdea2026.2/bookmark-x/snapshots/project/" + id + ".txt.gz");
        Files.createDirectories(path.getParent());
        try (GZIPOutputStream out = new GZIPOutputStream(Files.newOutputStream(path))) {
            out.write("old source".getBytes(StandardCharsets.UTF_8));
        }
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        assertEquals("old source", store.readSnapshot(id, TextLineUtil.hashText("old source")).orElseThrow());
        assertTrue(store.readSnapshot(id, TextLineUtil.hashText("other source")).isEmpty());
    }

    @Test
    void missingOrInvalidSnapshotCanBeReportedWithoutThrowing() {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        assertTrue(store.readSnapshot(TextLineUtil.sha256("missing")).isEmpty());
        assertTrue(store.readSnapshot(null).isEmpty());
        assertTrue(store.readSnapshot("../outside").isEmpty());
    }

    @Test
    void cleansOldUnreferencedContentAndPreservesCurrentAndInFlightSnapshots() throws Exception {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        String retained = write(store, "current");
        String orphan = write(store, "orphan");
        String inFlight = write(store, "pending background update");
        ageSnapshot("project", retained);
        ageSnapshot("project", orphan);

        assertEquals(1, store.cleanupUnusedSnapshots(Set.of(retained)));

        assertTrue(store.readSnapshot(retained).isPresent());
        assertFalse(store.readSnapshot(orphan).isPresent());
        assertTrue(store.readSnapshot(inFlight).isPresent());
    }

    @Test
    void preservesCurrentReferencesFromAnotherIdeVersion() throws Exception {
        BookmarkSnapshotStore previous = store("IntelliJIdea2026.2");
        String previousId = write(previous, "previous IDE current bookmark");
        previous.cleanupUnusedSnapshots(Set.of(previousId));
        ageSnapshot("project", previousId);
        BookmarkSnapshotStore current = store("IntelliJIdea2026.3");
        String orphan = write(current, "unreferenced content");
        ageSnapshot("project", orphan);

        assertEquals(1, current.cleanupUnusedSnapshots(Set.of()));

        assertTrue(current.readSnapshot(previousId).isPresent());
        assertFalse(current.readSnapshot(orphan).isPresent());
    }

    @Test
    void preservesNestedBranchReferencesFromAllIdeVersionsAndReclaimsDeletedBranches() throws Exception {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        String previousBranch = write(store, "previous IDE branch bookmark");
        String currentBranch = write(store, "current IDE branch bookmark");
        ageSnapshot("project", previousBranch);
        ageSnapshot("project", currentBranch);
        Path previousFile = writeBranchSnapshot("IntelliJIdea2026.2", previousBranch);
        writeBranchSnapshot("IntelliJIdea2026.3", currentBranch);
        store("IntelliJIdea2026.2").cleanupUnusedSnapshots(Set.of());

        assertEquals(0, store.cleanupUnusedSnapshots(Set.of()));
        assertTrue(store.readSnapshot(previousBranch).isPresent());
        assertTrue(store.readSnapshot(currentBranch).isPresent());

        Files.delete(previousFile);

        assertEquals(1, store.cleanupUnusedSnapshots(Set.of()));
        assertFalse(store.readSnapshot(previousBranch).isPresent());
        assertTrue(store.readSnapshot(currentBranch).isPresent());
    }

    @Test
    void cleanupDoesNotTouchAnotherProjectOrLegacyVersionPrivateContent() throws Exception {
        BookmarkSnapshotStore current = store("IntelliJIdea2026.3");
        BookmarkSnapshotStore other = new BookmarkSnapshotStore(directory.resolve("IntelliJIdea2026.3").toFile(), "other");
        String otherId = write(other, "other project");
        ageSnapshot("other", otherId);
        String legacyId = TextLineUtil.sha256("legacy");
        Path legacy = directory.resolve("IntelliJIdea2026.2/bookmark-x/snapshots/project/" + legacyId + ".txt.gz");
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "legacy cache");
        Files.setLastModifiedTime(legacy, oldFileTime());

        assertEquals(0, current.cleanupUnusedSnapshots(Set.of()));

        assertTrue(other.readSnapshot(otherId).isPresent());
        assertTrue(Files.isRegularFile(legacy));
    }

    @Test
    void corruptedBranchMetadataPreventsDeletion() throws Exception {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        String orphan = write(store, "possibly referenced by unreadable branch");
        ageSnapshot("project", orphan);
        Path branch = directory.resolve("IntelliJIdea2026.2/bookmark-x/branch-snapshots/project/broken.json.gz");
        Files.createDirectories(branch.getParent());
        Files.writeString(branch, "corrupt gzip");

        assertEquals(0, store.cleanupUnusedSnapshots(Set.of()));
        assertTrue(store.readSnapshot(orphan).isPresent());
    }

    @Test
    void corruptedReferencesFromAnotherIdePreventDeletion() throws Exception {
        BookmarkSnapshotStore store = store("IntelliJIdea2026.3");
        String orphan = write(store, "possibly referenced by another IDE");
        ageSnapshot("project", orphan);
        Path references = directory.resolve("IntelliJIdea2026.2/bookmark-x/snapshot-references/project.txt");
        Files.createDirectories(references.getParent());
        Files.writeString(references, "not a snapshot ID");

        assertEquals(0, store.cleanupUnusedSnapshots(Set.of()));
        assertTrue(store.readSnapshot(orphan).isPresent());
    }

    @Test
    void oldIdeProjectDataWithoutReferenceManifestPreventsDeletion() throws Exception {
        BookmarkSnapshotStore current = store("IntelliJIdea2026.3");
        String unknownReference = write(current, "may be referenced by an older plugin");
        ageSnapshot("project", unknownReference);
        Path legacy = directory.resolve("IntelliJIdea2026.2/bookmark-x/snapshots/project/legacy.txt.gz");
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "old plugin metadata");

        assertEquals(0, current.cleanupUnusedSnapshots(Set.of()));
        assertTrue(current.readSnapshot(unknownReference).isPresent());

        // Once that IDE also publishes its current references, normal cleanup can resume.
        assertEquals(1, store("IntelliJIdea2026.2").cleanupUnusedSnapshots(Set.of()));
        assertEquals(0, current.cleanupUnusedSnapshots(Set.of()));
        assertFalse(current.readSnapshot(unknownReference).isPresent());
    }

    private String write(BookmarkSnapshotStore store, String text) {
        return store.writeSnapshot(new LightVirtualFile("Example.java"), text).orElseThrow().getId();
    }

    private void ageSnapshot(String project, String id) throws Exception {
        Files.setLastModifiedTime(directory.resolve("bookmark-x/snapshots/" + project + "/" + id + ".txt.gz"), oldFileTime());
    }

    private FileTime oldFileTime() {
        return FileTime.fromMillis(System.currentTimeMillis() - Duration.ofDays(8).toMillis());
    }

    private Path writeBranchSnapshot(String ideVersion, String snapshotId) throws Exception {
        BookmarkPO bookmark = new BookmarkPO();
        bookmark.setBookmark(true);
        bookmark.setSnapshotId(snapshotId);
        BookmarkPO group = new BookmarkPO();
        group.setChildren(List.of(bookmark));
        BookmarkPO root = new BookmarkPO();
        root.setChildren(List.of(group));
        Path path = directory.resolve(ideVersion + "/bookmark-x/branch-snapshots/project/branch.json.gz");
        Files.createDirectories(path.getParent());
        try (GZIPOutputStream out = new GZIPOutputStream(Files.newOutputStream(path))) {
            out.write(new Gson().toJson(Map.of("root", root)).getBytes(StandardCharsets.UTF_8));
        }
        return path;
    }

    private BookmarkSnapshotStore store(String ideVersion) {
        return new BookmarkSnapshotStore(directory.resolve(ideVersion).toFile(), "project");
    }
}
