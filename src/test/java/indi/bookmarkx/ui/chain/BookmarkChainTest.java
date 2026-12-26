package indi.bookmarkx.ui.chain;

import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.model.GroupNodeModel;
import indi.bookmarkx.ui.chain.BookmarkChain.Step;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BookmarkChainTest {
    @Test
    void numbersMixedSiblingsRelativeToSelectedGroupAndFollowsReordering() {
        BookmarkTreeNode entry = bookmark("entry"), exit = bookmark("exit");
        BookmarkTreeNode check = bookmark("check"), sign = bookmark("sign");
        BookmarkTreeNode auth = group("auth", check, sign);
        BookmarkTreeNode login = group("login", entry, auth, exit);
        BookmarkTreeNode root = group("project", bookmark("outside"), login);
        BookmarkChain chain = new BookmarkChain(login);

        assertEquals(new Step(login, "", List.of(
                new Step(entry, "1", List.of(), 1),
                new Step(auth, "2", List.of(
                        new Step(check, "2.1", List.of(), 1),
                        new Step(sign, "2.2", List.of(), 1)
                ), 2),
                new Step(exit, "3", List.of(), 1)
        ), 4), chain.snapshot(root));

        auth.insert(sign, 0);
        assertEquals(List.of(
                new Step(sign, "2.1", List.of(), 1),
                new Step(check, "2.2", List.of(), 1)
        ), chain.snapshot(root).children().get(1).children());
    }

    @Test
    void foldingPreservesNestedStateAndCountsHiddenBookmarks() {
        BookmarkTreeNode token = group("token", bookmark("sign"), bookmark("verify"));
        BookmarkTreeNode auth = group("auth", token, bookmark("check"));
        BookmarkTreeNode root = group("project", auth);
        BookmarkChain chain = new BookmarkChain(root);
        Step expanded = chain.snapshot(root);
        Step expandedToken = expanded.children().get(0).children().get(0);
        assertTrue(expandedToken.expanded());
        assertEquals(2, expandedToken.children().size());
        assertEquals("1.1.2", expandedToken.children().get(1).number());
        assertEquals(3, expanded.bookmarkCount());

        chain.setAllExpanded(root, false);
        Step folded = new Step(root, "", List.of(new Step(auth, "1", List.of(), 3)), 3);
        assertEquals(folded, chain.snapshot(root));
        chain.toggle(auth);
        Step partial = chain.snapshot(root);
        Step expandedAuth = partial.children().get(0);
        assertEquals(2, expandedAuth.children().size());
        assertEquals(3, expandedAuth.bookmarkCount());
        assertEquals(new Step(token, "1.1", List.of(), 2), expandedAuth.children().get(0));
        assertFalse(expandedAuth.children().get(0).expanded());
        chain.toggle(auth);
        assertEquals(folded, chain.snapshot(root));
        chain.toggle(auth);
        assertEquals(partial, chain.snapshot(root));

        chain.setAllExpanded(root, true);
        assertEquals(expanded, chain.snapshot(root));
    }

    @Test
    void keepsEmptyGroupsAndBookmarksWithoutSourceFilesVisible() {
        BookmarkTreeNode empty = group("empty");
        BookmarkTreeNode missing = bookmark("missing");
        BookmarkTreeNode root = group("project", empty, missing);
        assertNull(((BookmarkNodeModel) missing.getUserObject()).getOpenFileDescriptor());
        assertEquals(new Step(empty, "", List.of(), 0), new BookmarkChain(empty).snapshot(root));
        assertEquals(new Step(root, "", List.of(
                new Step(empty, "1", List.of(), 0),
                new Step(missing, "2", List.of(), 1)
        ), 1), new BookmarkChain(root).snapshot(root));
    }

    @Test
    void followsGroupIdAcrossMovesAndReloadsWithoutFallingBackToSameName() {
        BookmarkTreeNode nested = group("nested", bookmark("old"));
        BookmarkTreeNode target = group("target", nested);
        BookmarkTreeNode other = group("other");
        ((GroupNodeModel) other.getUserObject()).setName("target");
        BookmarkTreeNode root = group("project", other, target);
        BookmarkChain chain = new BookmarkChain(target);
        chain.toggle(nested);
        assertSame(target, chain.resolve(root));

        other.add(target);
        assertSame(target, chain.resolve(root));
        target.removeFromParent();
        assertNull(chain.snapshot(root));

        BookmarkTreeNode importedChild = group("nested", bookmark("new"), bookmark("another"));
        BookmarkTreeNode imported = group("target", importedChild);
        ((GroupNodeModel) imported.getUserObject()).setName("renamed");
        BookmarkTreeNode replacement = group("replacement", imported);
        assertEquals(new Step(imported, "", List.of(new Step(importedChild, "1", List.of(), 2)), 2),
                chain.snapshot(replacement));
        assertNull(chain.snapshot(root));
    }

    @Test
    void projectChainUsesReplacementRootEvenWhenItsIdChanges() {
        BookmarkChain chain = new BookmarkChain(group("original"));
        BookmarkTreeNode replacement = group("replacement", bookmark("new"));
        assertSame(replacement, chain.resolve(replacement));
        assertEquals(1, chain.snapshot(replacement).bookmarkCount());
    }

    private static BookmarkTreeNode group(String id, BookmarkTreeNode... children) {
        GroupNodeModel model = new GroupNodeModel(id);
        model.setUuid(id);
        BookmarkTreeNode group = new BookmarkTreeNode(model);
        for (BookmarkTreeNode child : children) {
            group.add(child);
        }
        return group;
    }

    private static BookmarkTreeNode bookmark(String id) {
        BookmarkNodeModel model = new BookmarkNodeModel();
        model.setUuid(id);
        model.setName(id);
        return new BookmarkTreeNode(model);
    }
}
