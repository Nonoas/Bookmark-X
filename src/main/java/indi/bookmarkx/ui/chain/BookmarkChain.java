package indi.bookmarkx.ui.chain;

import indi.bookmarkx.model.AbstractTreeNodeModel;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;

import javax.swing.tree.TreeNode;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A read-only view of one subtree. Only folding state belongs to the view. */
final class BookmarkChain {
    private final String groupId;
    private BookmarkTreeNode currentGroup;
    private final Set<String> collapsed = new HashSet<>();

    BookmarkChain(BookmarkTreeNode group) {
        // The project root can have a different UUID after an import or branch switch.
        groupId = group.isRoot() ? null : id(group);
        currentGroup = group.isRoot() ? null : group;
    }

    private static String id(BookmarkTreeNode node) {
        return ((AbstractTreeNodeModel) node.getUserObject()).getUuid();
    }

    BookmarkTreeNode resolve(BookmarkTreeNode root) {
        if (groupId == null) {
            return root;
        }
        if (currentGroup != null && currentGroup.getRoot() == root) {
            return currentGroup;
        }
        currentGroup = null;
        Enumeration<TreeNode> nodes = root.preorderEnumeration();
        while (nodes.hasMoreElements()) {
            BookmarkTreeNode node = (BookmarkTreeNode) nodes.nextElement();
            if (node.isGroup() && groupId.equals(id(node))) {
                currentGroup = node;
                break;
            }
        }
        return currentGroup;
    }

    void toggle(BookmarkTreeNode group) {
        String key = id(group);
        if (!collapsed.add(key)) {
            collapsed.remove(key);
        }
    }

    void setAllExpanded(BookmarkTreeNode group, boolean expanded) {
        collapsed.clear();
        if (!expanded) {
            Enumeration<TreeNode> nodes = group.preorderEnumeration();
            while (nodes.hasMoreElements()) {
                BookmarkTreeNode node = (BookmarkTreeNode) nodes.nextElement();
                if (node != group && node.getChildCount() > 0) {
                    collapsed.add(id(node));
                }
            }
        }
    }

    record Step(BookmarkTreeNode node, String number, List<Step> children, int bookmarkCount) {
        boolean expanded() {
            return !children.isEmpty();
        }
    }

    Step snapshot(BookmarkTreeNode root) {
        BookmarkTreeNode group = resolve(root);
        return group == null ? null : step(group, "");
    }

    private Step step(BookmarkTreeNode node, String number) {
        if (node.isBookmark()) {
            return new Step(node, number, List.of(), 1);
        }
        List<Step> children = new ArrayList<>();
        int count = 0;
        if (collapsed.contains(id(node))) {
            Enumeration<TreeNode> subtree = node.preorderEnumeration();
            while (subtree.hasMoreElements()) {
                if (((BookmarkTreeNode) subtree.nextElement()).isBookmark()) {
                    count++;
                }
            }
        } else {
            String prefix = number.isEmpty() ? "" : number + ".";
            for (int i = 0; i < node.getChildCount(); i++) {
                Step child = step((BookmarkTreeNode) node.getChildAt(i), prefix + (i + 1));
                children.add(child);
                count += child.bookmarkCount();
            }
        }
        return new Step(node, number, children, count);
    }
}
