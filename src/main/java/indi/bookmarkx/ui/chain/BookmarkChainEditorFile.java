package indi.bookmarkx.ui.chain;

import com.intellij.icons.AllIcons;
import com.intellij.ide.plugins.UIComponentFileEditor;
import com.intellij.ide.plugins.UIComponentVirtualFile;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import indi.bookmarkx.BookmarksManager;
import indi.bookmarkx.common.I18N;
import indi.bookmarkx.model.AbstractTreeNodeModel;
import indi.bookmarkx.ui.tree.BookmarkTree;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.util.Arrays;

/** IntelliJ's UIComponentEditorProvider supplies an editor for this in-memory file. */
public final class BookmarkChainEditorFile extends UIComponentVirtualFile {
    private final Project project;
    private volatile String title;

    private BookmarkChainEditorFile(Project project, BookmarkTreeNode group) {
        super(fileName(group), AllIcons.Toolwindows.ToolWindowBookmarks);
        this.project = project;
        title = titleFor(group.toString());
    }

    public static void open(Project project, BookmarkTreeNode group) {
        String name = fileName(group);
        VirtualFile file = Arrays.stream(FileEditorManager.getInstance(project).getOpenFiles())
                .filter(open -> open instanceof BookmarkChainEditorFile && name.equals(open.getName()))
                .findFirst().orElseGet(() -> new BookmarkChainEditorFile(project, group));
        new OpenFileDescriptor(project, file).navigateInEditor(project, true);
    }

    private static String fileName(BookmarkTreeNode group) {
        // Root UUIDs may change when switching branches. Other groups can share the same display name.
        return "Bookmark-X-" + (group.isRoot() ? "root" : ((AbstractTreeNodeModel) group.getUserObject()).getUuid());
    }

    private static String titleFor(String groupName) {
        return I18N.get("bookmark.chain.title") + " · " + groupName;
    }

    @Override
    public @NotNull String getPresentableName() {
        return title;
    }

    @Override
    public @NotNull Content createContent(@NotNull UIComponentFileEditor editor) {
        return new Content() {
            @Override
            public @NotNull JComponent createComponent() {
                BookmarkTree tree = BookmarksManager.getInstance(project).getToolWindowRootPanel().tree();
                BookmarkTreeNode group = tree.getGroupNodes().stream()
                        .filter(node -> getName().equals(fileName(node))).findFirst().orElse(null);
                if (group == null) {
                    return new JLabel(I18N.get("bookmark.chain.missing"), JLabel.CENTER);
                }
                BookmarkChainPanel panel = new BookmarkChainPanel(project, tree);
                Disposer.register(editor, panel);
                panel.showGroup(group);
                panel.addPropertyChangeListener("name", event -> {
                    title = titleFor(panel.getName());
                    FileEditorManager.getInstance(project).updateFilePresentation(BookmarkChainEditorFile.this);
                });
                return panel;
            }

            @Override
            public JComponent getPreferredFocusedComponent(@NotNull JComponent component) {
                return component instanceof BookmarkChainPanel panel ? panel.getPreferredFocusedComponent() : component;
            }
        };
    }
}
