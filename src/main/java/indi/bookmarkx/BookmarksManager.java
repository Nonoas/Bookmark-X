package indi.bookmarkx;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.CaretModel;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.MarkupModelEx;
import com.intellij.openapi.editor.impl.DocumentMarkupModel;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.util.messages.MessageBusConnection;
import indi.bookmarkx.common.I18N;
import indi.bookmarkx.common.data.BookmarkArrayListTable;
import indi.bookmarkx.global.FileMarksCache;
import indi.bookmarkx.listener.BookmarkListener;
import indi.bookmarkx.model.AbstractTreeNodeModel;
import indi.bookmarkx.model.BookmarkConverter;
import indi.bookmarkx.model.BookmarkLineMarkers;
import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.model.po.BookmarkPO;
import indi.bookmarkx.persistence.MyPersistent;
import indi.bookmarkx.persistence.MySettings;
import indi.bookmarkx.service.branch.BookmarkBranchSnapshotService;
import indi.bookmarkx.service.relocation.BookmarkRelocationService;
import indi.bookmarkx.service.relocation.BookmarkSnapshotStore;
import indi.bookmarkx.ui.dialog.BookmarkCreatorDialog;
import indi.bookmarkx.ui.painter.LineEndPainter;
import indi.bookmarkx.ui.panel.BookmarksManagePanel;
import indi.bookmarkx.ui.tree.BookmarkTree;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;
import indi.bookmarkx.utils.CollectionUtil;
import indi.bookmarkx.utils.FileLineCounter;
import indi.bookmarkx.utils.PersistenceUtil;
import org.jetbrains.annotations.NotNull;

import javax.swing.tree.DefaultTreeModel;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 项目级别的管理器（命令模式）：用于管理所有「书签UI」的变化，发布书签变更的消息，是一切用户操作的入口，管理所有数据及 UI 的引用,
 */
@Service(Service.Level.PROJECT)
public final class BookmarksManager {

    private static final Logger LOG = Logger.getInstance(BookmarksManager.class);

    public Project project;

    private final BookmarksManagePanel toolWindowRootPanel;

    private final FileMarksCache fileMarksCache = new FileMarksCache();

    private final Supplier<BookmarkListener> bookmarkEventPublisher;

    private volatile boolean fileGutterIconListenerRegistered;

    public BookmarksManager(Project project) {
        this.project = project;
        this.toolWindowRootPanel = BookmarksManagePanel.create(project);
        bookmarkEventPublisher = () -> project.getMessageBus().syncPublisher(BookmarkListener.TOPIC);
        reload();
    }

    public static BookmarksManager getInstance(Project project) {
        return project.getService(BookmarksManager.class);
    }

    /**
     * 创建一个书签
     *
     * @param editor 编辑器
     * @param file   文件
     */
    public void createBookRemark(Editor editor, VirtualFile file) {
        CaretModel caretModel = editor.getCaretModel();
        // 获取行号
        int line = caretModel.getLogicalPosition().line;
        String selectedText = caretModel.getCurrentCaret().getSelectedText();
        createBookRemark(file, selectedText, line);
    }

    /**
     * 创建书签
     *
     * @param file     添加标签的文件
     * @param descText 描述文本
     * @param line     文件行
     */
    public void createBookRemark(VirtualFile file, String descText, int line) {
        BookmarkNodeModel bookmarkNodeModel = LineEndPainter.findLine(BookmarkArrayListTable.getInstance(project).getOnlyIndex(file.getPath()), line);
        String defaultName = file.getName();
        String defaultDesc;
        // 如果当前行已经存在书签，则变为修改
        if (bookmarkNodeModel != null) {
            editBookRemark(bookmarkNodeModel);
            return;
        }
        // 获取选中文本
        defaultDesc = Optional.ofNullable(descText).map(text -> (" " + text + " ")).orElse("");
        String uuid = UUID.randomUUID().toString();
        bookmarkNodeModel = new BookmarkNodeModel();
        bookmarkNodeModel.setUuid(uuid);
        bookmarkNodeModel.setLine(line);
        bookmarkNodeModel.setIcon(file.getFileType().getIcon());
        bookmarkNodeModel.setIcon(file.getFileType().getIcon());
        bookmarkNodeModel.setOpenFileDescriptor(new OpenFileDescriptor(project, file, line, 0));
        MySettings settings = MySettings.getInstance();
        BookmarkCreatorDialog.BookmarkDialogResult result = BookmarkCreatorDialog.createBookmarkDialog(project, I18N.get("bookmark.create.title"))
                .defaultName(defaultName)
                .defaultDesc(defaultDesc)
                .defaultDescriptionFormat(settings.getLastDescriptionFormat())
                .showAndGetResult();
        if (result.isOk()) {
            settings.setLastDescriptionFormat(result.getDescriptionFormat());
            bookmarkNodeModel.setName(result.getName());
            bookmarkNodeModel.setDesc(result.getDesc());
            bookmarkNodeModel.setDescriptionFormat(result.getDescriptionFormat());
            bookmarkEventPublisher.get().bookmarkAdded(bookmarkNodeModel);
            BookmarkTree tree = toolWindowRootPanel.tree();
            tree.moveBookmarkToGroup(bookmarkNodeModel, result.getGroup());
            BookmarkRelocationService.getInstance(project).refreshFileAnchorsAsync(file, List.of(bookmarkNodeModel));
            if (!toolWindowRootPanel.isTreeLoaded()) {
                MyPersistent persistent = MyPersistent.getInstance(project);
                persistent.getState().getChildren().add(BookmarkConverter.convertToPO(bookmarkNodeModel));
            }
        }

    }

    public void editBookRemark(AbstractTreeNodeModel nodeModel) {

        BookmarkCreatorDialog.BookmarkDialogResult result;
        if (nodeModel instanceof BookmarkNodeModel) {
            BookmarkNodeModel bookmarkModel = (BookmarkNodeModel) nodeModel;
            int lineNumber = bookmarkModel.getLine() + 1; // 界面显示从1开始
            OpenFileDescriptor descriptor = bookmarkModel.getOpenFileDescriptor();
            int maxLineNumber = FileLineCounter.getFileMaxLine(descriptor);
            BookmarkTree tree = toolWindowRootPanel.tree();
            result = new BookmarkCreatorDialog(project, I18N.get("bookmark.create.title"), lineNumber, maxLineNumber)
                    .defaultName(nodeModel.getName())
                    .defaultDesc(nodeModel.getDesc())
                    .defaultDescriptionFormat(bookmarkModel.getDescriptionFormat())
                    .defaultGroup(tree.getGroupForBookmark(bookmarkModel))
                    .showAndGetResult();

            if (result.isOk()) {
                MySettings.getInstance().setLastDescriptionFormat(result.getDescriptionFormat());
                bookmarkModel.setName(result.getName());
                bookmarkModel.setDesc(result.getDesc());
                bookmarkModel.setDescriptionFormat(result.getDescriptionFormat());
                // 行号发生变化时，调用 updateBookmarkLine 刷新行标签
                int newLine = result.getLine();
                if (bookmarkModel.getLine() != newLine) {
                    bookmarkModel.updateBookmarkLine(newLine - 1, false);
                }
                tree.moveBookmarkToGroup(bookmarkModel, result.getGroup());
                BookmarkRelocationService.getInstance(project).refreshBookmarkAnchorAsync(bookmarkModel);
            }

        } else {
            result = new BookmarkCreatorDialog(project, I18N.get("bookmark.create.title"))
                    .defaultName(nodeModel.getName())
                    .defaultDesc(nodeModel.getDesc())
                    .showAndGetResult();
            if (result.isOk()) {
                nodeModel.setName(result.getName());
                nodeModel.setDesc(result.getDesc());
            }
        }

        bookmarkEventPublisher.get().bookmarkChanged(nodeModel);

    }

    /**
     * 删除书签
     *
     * @param model 需要删除的书签
     */
    public void removeBookRemark(AbstractTreeNodeModel model) {
        bookmarkEventPublisher.get().bookmarkRemoved(model);
    }

    /**
     * 打开 Bookmark-X 工具窗口，并在标签树中选中指定书签。
     *
     * @param model 要定位的书签
     */
    public void locateBookRemark(BookmarkNodeModel model) {
        ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow(RootWindowFactory.TOOL_WINDOW_ID);
        if (toolWindow == null) {
            LOG.warn("Can't find Bookmark-X tool window");
            return;
        }
        toolWindow.activate(() -> toolWindowRootPanel.tree().selectBookmark(model), true);
    }

    /**
     * 持久化保存
     */
    public void persistentSave() {
        PersistenceUtil.persistentSave(project, toolWindowRootPanel.tree());
        BookmarkSnapshotStore.getInstance(project).scheduleCleanup(MyPersistent.getInstance(project).getState());
        BookmarkBranchSnapshotService.getInstance(project).scheduleCurrentSnapshotSave();
    }

    public BookmarkPO getCurrentBookmarkState() {
        return PersistenceUtil.getPersistenceObject(toolWindowRootPanel.tree());
    }

    public void replaceBookmarkState(BookmarkPO rootPO) {
        loadBookmarkState(rootPO, true, false);
    }

    public void prev() {
        toolWindowRootPanel.prev();
    }

    public void next() {
        toolWindowRootPanel.next();
    }

    /**
     * 重新加载标签树
     */
    public void reload() {
        loadBookmarkState(null, false, true);
    }

    public FileMarksCache getFileMarksCache() {
        return fileMarksCache;
    }

    public BookmarksManagePanel getToolWindowRootPanel() {
        return toolWindowRootPanel;
    }

    private void loadBookmarkState(BookmarkPO rootPO, boolean replacePersistentState, boolean checkRelocation) {
        ProgressManager.getInstance().run(new TreeLoadTask(project, this, rootPO, replacePersistentState, checkRelocation));
    }

    private void releaseCurrentLineMarkers() {
        List<BookmarkNodeModel> currentBookmarks = BookmarkArrayListTable.getInstance(project).listAll();
        Set<Document> documents = Collections.newSetFromMap(new IdentityHashMap<>());
        for (BookmarkNodeModel bookmark : currentBookmarks) {
            if (bookmark != null) {
                Document document = bookmark.getCachedDocument();
                if (document != null) {
                    documents.add(document);
                }
                bookmark.release();
            }
        }
        FileDocumentManager documentManager = FileDocumentManager.getInstance();
        for (VirtualFile file : FileEditorManager.getInstance(project).getOpenFiles()) {
            Document document = documentManager.getCachedDocument(file);
            if (document != null) {
                documents.add(document);
            }
        }
        for (Document document : documents) {
            MarkupModelEx markup = (MarkupModelEx) DocumentMarkupModel.forDocument(document, project, false);
            if (markup != null) {
                BookmarkLineMarkers.disposeAll(markup.getAllHighlighters());
            }
        }
    }

    private void createOpenFileLineMarkers() {
        FileEditorManager fileEditorManager = FileEditorManager.getInstance(project);
        VirtualFile[] openFiles = fileEditorManager.getOpenFiles();
        for (VirtualFile file : openFiles) {
            Set<BookmarkNodeModel> models = fileMarksCache.getBookmarks(file.getPath());
            if (CollectionUtil.isEmpty(models)) {
                continue;
            }
            models.forEach(BookmarkNodeModel::createLineMarker);
        }
    }

    private void registerFileGutterIconListener() {
        if (fileGutterIconListenerRegistered) {
            return;
        }
        synchronized (this) {
            if (fileGutterIconListenerRegistered) {
                return;
            }
            MessageBusConnection connection = project.getMessageBus().connect(project);
            connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new FileEditorManagerListener() {
                @Override
                public void fileOpened(@NotNull FileEditorManager source, @NotNull VirtualFile file) {
                    Set<BookmarkNodeModel> models = fileMarksCache.getBookmarks(file.getPath());
                    if (CollectionUtil.isEmpty(models)) {
                        return;
                    }
                    models.forEach(BookmarkNodeModel::createLineMarker);
                }

                @Override
                public void selectionChanged(@NotNull FileEditorManagerEvent event) {
                    VirtualFile file = event.getNewFile();
                    if (null == file) {
                        return;
                    }
                    String path = file.getPath();
                    Set<BookmarkNodeModel> models = fileMarksCache.getBookmarks(path);
                    if (CollectionUtil.isEmpty(models)) {
                        return;
                    }
                    models.forEach(BookmarkNodeModel::createLineMarker);
                }
            });

            // 监听书签用来控制GutterIcon
            connection.subscribe(BookmarkListener.TOPIC, new BookmarkListener() {
                @Override
                public void bookmarkAdded(@NotNull AbstractTreeNodeModel model) {
                    if (!model.isBookmark()) {
                        return;
                    }
                    BookmarkNodeModel bookmarkNodeModel = (BookmarkNodeModel) model;
                    BookmarkRelocationService.getInstance(project).refreshBookmarkAnchorAsync(bookmarkNodeModel);
                    bookmarkNodeModel.createLineMarker();
                }

                @Override
                public void bookmarkRemoved(@NotNull AbstractTreeNodeModel model) {
                    if (!model.isBookmark()) {
                        return;
                    }
                    BookmarkNodeModel bookmarkNodeModel = (BookmarkNodeModel) model;
                    bookmarkNodeModel.release();
                }
            });
            fileGutterIconListenerRegistered = true;
        }
    }

    /**
     * 数据加载任务
     */
    static class TreeLoadTask extends Task.Backgroundable {

        private final Project project;
        private DefaultTreeModel treeModel;
        private final BookmarksManager bookmarksManager;
        private final BookmarkPO rootPO;
        private final boolean replacePersistentState;
        private final boolean checkRelocation;

        public TreeLoadTask(Project project,
                            BookmarksManager bookmarksManager,
                            BookmarkPO rootPO,
                            boolean replacePersistentState,
                            boolean checkRelocation) {
            super(project, "Loading Tree Data");
            this.project = project;
            this.bookmarksManager = bookmarksManager;
            this.rootPO = rootPO;
            this.replacePersistentState = replacePersistentState;
            this.checkRelocation = checkRelocation;
        }

        @Override
        public void run(@NotNull ProgressIndicator indicator) {
            try {
                MyPersistent persistent = MyPersistent.getInstance(project);
                BookmarkPO source = rootPO == null ? persistent.getState() : rootPO;
                BookmarkPO state = PersistenceUtil.deepCopy(source, BookmarkPO.class);
                if (state == null) {
                    state = new BookmarkPO();
                    state.setBookmark(false);
                }
                state.setName(project.getName());
                state.setBookmark(false);
                if (replacePersistentState) {
                    persistent.setState(state);
                }
                BookmarkTreeNode root = PersistenceUtil.generateTreeNode(state, project);
                treeModel = new DefaultTreeModel(root);
            } catch (Exception e) {
                // 错误处理
                LOG.error("初始化标签树失败", e);
            }
            LOG.info("初始化标签树成功");
        }

        private void reIntiFileMarksCache(BookmarkTreeNode root) {
            List<BookmarkNodeModel> bookmarkNodeModels = PersistenceUtil.treeToList(root);
            FileMarksCache fileMarksCache = bookmarksManager.getFileMarksCache();
            fileMarksCache.clear();
            for (BookmarkNodeModel model : bookmarkNodeModels) {
                OpenFileDescriptor openFileDescriptor = model.getOpenFileDescriptor();
                if (openFileDescriptor == null) {
                    continue;
                }
                fileMarksCache.addBookMark(model);
            }
        }

        @Override
        public void onSuccess() {
            if (treeModel == null) {
                return;
            }
            bookmarksManager.releaseCurrentLineMarkers();
            reIntiFileMarksCache((BookmarkTreeNode) treeModel.getRoot());
            bookmarksManager.registerFileGutterIconListener();
            bookmarksManager.getToolWindowRootPanel().reInit(treeModel, project);
            bookmarksManager.createOpenFileLineMarkers();
            BookmarkSnapshotStore.getInstance(project).scheduleCleanup(MyPersistent.getInstance(project).getState());
            if (checkRelocation) {
                BookmarkRelocationService.getInstance(project).checkBookmarksAsync();
            }
        }
    }
}
