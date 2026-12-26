package indi.bookmarkx.ui.chain;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.SystemInfo;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import com.intellij.util.ui.tree.TreeModelAdapter;
import indi.bookmarkx.common.I18N;
import indi.bookmarkx.listener.BookmarkListener;
import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.ui.chain.BookmarkChain.Step;
import indi.bookmarkx.ui.tree.BookmarkTree;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;

import javax.swing.*;
import javax.swing.event.TreeModelListener;
import javax.swing.event.TreeSelectionListener;
import javax.swing.tree.TreeModel;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.beans.PropertyChangeListener;

final class BookmarkChainPanel extends JPanel implements Disposable {
    private final BookmarkTree tree;
    private final BookmarkFlowCanvas canvas = new BookmarkFlowCanvas(this::activate);
    private final JLabel heading = new JLabel();
    private final JButton expand = button("expandAll", AllIcons.Actions.Expandall, () -> foldAll(true));
    private final JButton collapse = button("collapseAll", AllIcons.Actions.Collapseall, () -> foldAll(false));
    private BookmarkChain chain;
    private boolean pending;
    private boolean disposed;

    private final TreeSelectionListener selectionListener = e -> {
        if (e.getNewLeadSelectionPath() != null) {
            BookmarkTreeNode selected = (BookmarkTreeNode) e.getNewLeadSelectionPath().getLastPathComponent();
            if (canvas.boundsOf(selected) != null) canvas.select(selected, canvas.isShowing());
        }
    };
    private final TreeModelListener modelListener = TreeModelAdapter.create((event, type) -> scheduleRefresh());
    private final PropertyChangeListener modelChange = e -> {
        ((TreeModel) e.getOldValue()).removeTreeModelListener(modelListener);
        ((TreeModel) e.getNewValue()).addTreeModelListener(modelListener);
        scheduleRefresh();
    };

    public BookmarkChainPanel(Project project, BookmarkTree tree) {
        super(new BorderLayout());
        this.tree = tree;
        add(toolbar(), BorderLayout.NORTH);
        add(canvas, BorderLayout.CENTER);
        tree.addTreeSelectionListener(selectionListener);
        tree.getModel().addTreeModelListener(modelListener);
        tree.addPropertyChangeListener(JTree.TREE_MODEL_PROPERTY, modelChange);
        project.getMessageBus().connect(this).subscribe(BookmarkListener.TOPIC, new BookmarkListener() {
            @Override
            public void bookmarkLinesChanged() {
                canvas.repaint();
            }
        });
    }

    public JComponent getPreferredFocusedComponent() {
        return canvas;
    }

    private JPanel toolbar() {
        JPanel bar = new JPanel(new BorderLayout(JBUI.scale(10), 0));
        bar.setBorder(BorderFactory.createCompoundBorder(JBUI.Borders.customLineBottom(JBColor.border()),
                JBUI.Borders.empty(4, 12, 4, 8)));
        heading.putClientProperty("html.disable", true);
        heading.setIcon(AllIcons.Nodes.Folder);
        bar.add(heading, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        JLabel hint = new JLabel(I18N.get("bookmark.chain.hint").replace("Ctrl", SystemInfo.isMac ? "⌘" : "Ctrl"));
        hint.setForeground(UIUtil.getContextHelpForeground());
        hint.setBorder(JBUI.Borders.emptyRight(12));
        actions.add(hint);
        actions.add(expand);
        actions.add(collapse);
        actions.add(Box.createHorizontalStrut(JBUI.scale(12)));
        actions.add(button("zoomOut", AllIcons.General.ZoomOut, () -> canvas.zoomBy(1 / 1.2)));
        JButton percent = button("resetZoom", null, canvas::resetZoom);
        percent.setText("100%");
        canvas.addPropertyChangeListener("zoom", e -> percent.setText(e.getNewValue() + "%"));
        actions.add(percent);
        actions.add(button("zoomIn", AllIcons.General.ZoomIn, () -> canvas.zoomBy(1.2)));
        actions.add(button("fit", AllIcons.General.FitContent, () -> canvas.fit(true)));
        bar.add(actions, BorderLayout.EAST);
        bar.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                hint.setVisible(bar.getWidth() >= JBUI.scale(720));
            }
        });
        return bar;
    }

    private JButton button(String action, Icon icon, Runnable run) {
        JButton button = new JButton(icon);
        String text = I18N.get("bookmark.chain." + action);
        button.setToolTipText(text);
        button.getAccessibleContext().setAccessibleName(text);
        button.setBorder(JBUI.Borders.empty(6));
        button.setContentAreaFilled(false);
        button.addActionListener(e -> run.run());
        return button;
    }

    public void showGroup(BookmarkTreeNode group) {
        chain = new BookmarkChain(group);
        refresh(true);
    }

    private BookmarkTreeNode root() {
        return (BookmarkTreeNode) tree.getModel().getRoot();
    }

    private void foldAll(boolean expanded) {
        BookmarkTreeNode group = chain.resolve(root());
        if (group != null) {
            chain.setAllExpanded(group, expanded);
            refresh(true);
        }
    }

    private void activate(BookmarkTreeNode node) {
        if (node == null || disposed) return;
        BookmarkTreeNode group = chain.resolve(root());
        if (group == null || !group.isNodeDescendant(node)) {
            refresh(false);
            return;
        }
        if (node.isGroup()) {
            if (node.getChildCount() > 0) {
                chain.toggle(node);
                refresh(false);
                canvas.select(node, true);
            }
            return;
        }
        BookmarkNodeModel bookmark = (BookmarkNodeModel) node.getUserObject();
        OpenFileDescriptor target = bookmark.getOpenFileDescriptor();
        if (target != null && target.canNavigate()) {
            tree.selectBookmark(bookmark);
            target.navigate(true);
        }
    }

    private void scheduleRefresh() {
        if (pending || disposed) return;
        // Dragging fires removal, insertion and numbering events in the same EDT turn.
        pending = true;
        SwingUtilities.invokeLater(() -> {
            pending = false;
            if (!disposed) refresh(false);
        });
    }

    private void refresh(boolean reset) {
        Step flow = chain.snapshot(root());
        if (flow != null) setName(flow.node().toString());
        String path = flow == null ? "" : tree.getGroupPath(flow.node());
        heading.setText(flow == null ? I18N.get("bookmark.chain.title")
                : path + "   ·   " + I18N.get("bookmark.chain.count", flow.bookmarkCount()));
        heading.setToolTipText(path);
        boolean nested = flow != null && flow.children().stream().anyMatch(s -> s.node().getChildCount() > 0);
        expand.setEnabled(nested);
        collapse.setEnabled(nested);
        canvas.setFlow(flow, reset);
    }

    @Override
    public void dispose() {
        disposed = true;
        tree.removeTreeSelectionListener(selectionListener);
        tree.removePropertyChangeListener(JTree.TREE_MODEL_PROPERTY, modelChange);
        tree.getModel().removeTreeModelListener(modelListener);
    }
}
