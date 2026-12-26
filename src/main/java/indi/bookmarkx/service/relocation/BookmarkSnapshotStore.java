package indi.bookmarkx.service.relocation;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.Alarm;
import indi.bookmarkx.model.po.BookmarkPO;
import indi.bookmarkx.service.branch.BookmarkBranchSnapshotStore;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

@Service(Service.Level.PROJECT)
public final class BookmarkSnapshotStore {

    private static final int MAX_SNAPSHOT_CHARS = 1_000_000;
    private static final long CLEANUP_INTERVAL_MS = Duration.ofHours(1).toMillis();
    private static final long CLEANUP_GRACE_MS = Duration.ofDays(7).toMillis();

    private final File systemDirectory;
    private final String projectLocationHash;
    private final Alarm cleanupAlarm;
    private volatile Set<String> currentSnapshotIds;
    private long lastCleanupTime;

    public BookmarkSnapshotStore(Project project) {
        this(new File(PathManager.getSystemPath()), project.getLocationHash(),
                new Alarm(Alarm.ThreadToUse.POOLED_THREAD, project));
    }

    BookmarkSnapshotStore(File systemDirectory, String projectLocationHash) {
        this(systemDirectory, projectLocationHash, null);
    }

    private BookmarkSnapshotStore(File systemDirectory, String projectLocationHash, Alarm cleanupAlarm) {
        this.systemDirectory = systemDirectory;
        this.projectLocationHash = projectLocationHash;
        this.cleanupAlarm = cleanupAlarm;
    }

    public static BookmarkSnapshotStore getInstance(Project project) {
        return project.getService(BookmarkSnapshotStore.class);
    }

    public void scheduleCleanup(BookmarkPO currentState) {
        Set<String> ids = new HashSet<>();
        collectSnapshotIds(currentState, ids);
        currentSnapshotIds = Set.copyOf(ids);
        scheduleCleanup();
    }

    public void scheduleCleanup() {
        if (cleanupAlarm == null || currentSnapshotIds == null) {
            return;
        }
        cleanupAlarm.cancelAllRequests();
        cleanupAlarm.addRequest(this::maintainSnapshots, 0);
    }

    private synchronized void maintainSnapshots() {
        try {
            // Read the latest state after taking the lock; an older queued request must not
            // overwrite references saved by a newer tree update.
            writeReferences(currentSnapshotIds);
            long now = System.currentTimeMillis();
            if (now - lastCleanupTime >= CLEANUP_INTERVAL_MS) {
                lastCleanupTime = now;
                pruneUnusedSnapshots();
            }
        } catch (IOException | RuntimeException e) {
            // Snapshot maintenance must not prevent bookmark persistence.
        }
    }

    synchronized int cleanupUnusedSnapshots(Set<String> currentIds) {
        try {
            writeReferences(currentIds);
            return pruneUnusedSnapshots();
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    private int pruneUnusedSnapshots() throws IOException {
        Optional<Set<String>> retained = retainedSnapshotIds();
        if (retained.isEmpty()) {
            return 0;
        }
        File directory = snapshotFile(sharedDirectory(), "unused").getParentFile();
        File[] files = directory.listFiles((dir, name) -> name.matches("[a-f0-9]{64}\\.txt\\.gz"));
        if (files == null) {
            return 0;
        }
        long cutoff = System.currentTimeMillis() - CLEANUP_GRACE_MS;
        int deleted = 0;
        for (File file : files) {
            String id = file.getName().substring(0, 64);
            // A background refresh may have written a snapshot but not applied its anchors yet.
            // Also include tree changes that arrived while branch references were being scanned.
            Set<String> latestIds = currentSnapshotIds;
            if (!retained.get().contains(id) && (latestIds == null || !latestIds.contains(id))
                    && file.lastModified() < cutoff && Files.deleteIfExists(file.toPath())) {
                deleted++;
            }
        }
        return deleted;
    }

    private void writeReferences(Set<String> ids) throws IOException {
        File references = referenceFile(systemDirectory);
        FileUtil.createParentDirs(references);
        Path temporary = Files.createTempFile(references.getParentFile().toPath(), "references-", ".tmp");
        try {
            Files.writeString(temporary, ids.stream().sorted().collect(Collectors.joining("\n")), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, references.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, references.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Optional<Set<String>> retainedSnapshotIds() throws IOException {
        List<File> ideDirectories = new ArrayList<>();
        ideDirectories.add(systemDirectory);
        File parent = systemDirectory.getParentFile();
        if (parent != null) {
            File[] siblings = parent.listFiles(File::isDirectory);
            if (siblings == null) {
                return Optional.empty();
            }
            ideDirectories.addAll(List.of(siblings));
        }
        Set<String> ids = new HashSet<>();
        for (File directory : ideDirectories) {
            File references = referenceFile(directory);
            if (references.exists()) {
                for (String id : Files.readAllLines(references.toPath(), StandardCharsets.UTF_8)) {
                    if (!id.matches("[a-f0-9]{64}")) {
                        return Optional.empty();
                    }
                    ids.add(id);
                }
            } else if (hasProjectData(directory, "snapshots", ".txt.gz")
                    || hasProjectData(directory, "branch-snapshots", ".json.gz")) {
                // Older plugin versions do not publish reference lists. Their project data
                // indicates that they may still be using content in the shared directory.
                return Optional.empty();
            }
            Optional<List<BookmarkPO>> roots = BookmarkBranchSnapshotStore.readSnapshotRoots(directory, projectLocationHash);
            if (roots.isEmpty()) {
                return Optional.empty();
            }
            for (BookmarkPO root : roots.get()) {
                collectSnapshotIds(root, ids);
            }
        }
        return Optional.of(ids);
    }

    private boolean hasProjectData(File directory, String kind, String suffix) {
        File projectDirectory = new File(directory, "bookmark-x/" + kind + "/" + projectLocationHash);
        if (!projectDirectory.exists()) {
            return false;
        }
        File[] files = projectDirectory.listFiles((dir, name) -> name.endsWith(suffix));
        return files == null || files.length > 0;
    }

    private static void collectSnapshotIds(BookmarkPO root, Set<String> ids) {
        if (root == null) {
            return;
        }
        String id = root.getSnapshotId();
        if (id != null && id.matches("[a-f0-9]{64}")) {
            ids.add(id);
        }
        for (BookmarkPO child : root.getChildren()) {
            collectSnapshotIds(child, ids);
        }
    }

    private File referenceFile(File directory) {
        return new File(directory, "bookmark-x/snapshot-references/" + projectLocationHash + ".txt");
    }

    public synchronized Optional<Snapshot> writeSnapshot(VirtualFile file, String text) {
        if (file == null || text == null || text.length() > MAX_SNAPSHOT_CHARS) {
            return Optional.empty();
        }
        String contentHash = TextLineUtil.hashText(text);
        String snapshotId = TextLineUtil.sha256(projectLocationHash + "\n" + file.getPath() + "\n" + contentHash);
        File snapshotFile = snapshotFile(sharedDirectory(), snapshotId);
        Path temporaryFile = null;
        try {
            FileUtil.createParentDirs(snapshotFile);
            temporaryFile = Files.createTempFile(snapshotFile.getParentFile().toPath(), "snapshot-", ".tmp");
            try (GZIPOutputStream out = new GZIPOutputStream(Files.newOutputStream(temporaryFile))) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            try {
                Files.move(temporaryFile, snapshotFile.toPath(),
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, snapshotFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return Optional.of(new Snapshot(snapshotId, contentHash));
        } catch (IOException e) {
            return Optional.empty();
        } finally {
            if (temporaryFile != null) {
                FileUtil.delete(temporaryFile.toFile());
            }
        }
    }

    public Optional<String> readSnapshot(String snapshotId) {
        return readSnapshot(snapshotId, null);
    }

    public Optional<String> readSnapshot(String snapshotId, String expectedContentHash) {
        if (snapshotId == null || !snapshotId.matches("[a-f0-9]{64}")) {
            return Optional.empty();
        }
        Optional<String> shared = readSnapshotFile(snapshotFile(sharedDirectory(), snapshotId), expectedContentHash);
        if (shared.isPresent()) {
            return shared;
        }
        Optional<String> current = readSnapshotFile(snapshotFile(systemDirectory, snapshotId), expectedContentHash);
        if (current.isPresent()) {
            return current;
        }
        // Older releases stored snapshots inside the IDE's version-specific cache.
        File parent = systemDirectory.getParentFile();
        File[] previousIdeDirectories = parent == null ? null : parent.listFiles(File::isDirectory);
        if (previousIdeDirectories != null) {
            for (File directory : previousIdeDirectories) {
                Optional<String> previous = readSnapshotFile(snapshotFile(directory, snapshotId), expectedContentHash);
                if (previous.isPresent()) {
                    return previous;
                }
            }
        }
        return Optional.empty();
    }

    private Optional<String> readSnapshotFile(File file, String expectedContentHash) {
        if (!file.isFile()) {
            return Optional.empty();
        }
        try (GZIPInputStream in = new GZIPInputStream(Files.newInputStream(file.toPath()))) {
            byte[] bytes = in.readNBytes(MAX_SNAPSHOT_CHARS * 4 + 1);
            if (bytes.length > MAX_SNAPSHOT_CHARS * 4) {
                return Optional.empty();
            }
            String text = new String(bytes, StandardCharsets.UTF_8);
            if (text.length() > MAX_SNAPSHOT_CHARS
                    || (expectedContentHash != null && !expectedContentHash.isBlank()
                    && !expectedContentHash.equals(TextLineUtil.hashText(text)))) {
                return Optional.empty();
            }
            return Optional.of(text);
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private File sharedDirectory() {
        return systemDirectory.getParentFile() == null ? systemDirectory : systemDirectory.getParentFile();
    }

    private File snapshotFile(File directory, String snapshotId) {
        return new File(directory, "bookmark-x/snapshots/" + projectLocationHash + "/" + snapshotId + ".txt.gz");
    }

    public static final class Snapshot {
        private final String id;
        private final String contentHash;

        private Snapshot(String id, String contentHash) {
            this.id = id;
            this.contentHash = contentHash;
        }

        public String getId() {
            return id;
        }

        public String getContentHash() {
            return contentHash;
        }
    }
}
