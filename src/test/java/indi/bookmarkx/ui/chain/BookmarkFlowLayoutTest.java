package indi.bookmarkx.ui.chain;

import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.model.GroupNodeModel;
import indi.bookmarkx.ui.chain.BookmarkChain.Step;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Box;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Link;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;
import org.junit.jupiter.api.Test;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

import static indi.bookmarkx.ui.chain.BookmarkFlowLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class BookmarkFlowLayoutTest {
    @Test
    void missingAndEmptyGroupsHaveNoTerminalsOrLinks() {
        BookmarkTreeNode empty = group("empty");
        BookmarkFlowLayout blank = new BookmarkFlowLayout(0, 0, List.of(), List.of());
        assertEquals(blank, BookmarkFlowLayout.create(null));
        assertEquals(blank, BookmarkFlowLayout.create(new BookmarkChain(empty).snapshot(empty)));
    }

    @Test
    void creationFlowConnectsTheTwoGroupFramesHorizontallyAndTheirBookmarksVertically() {
        BookmarkTreeNode capture = group("采集位置", bookmark("获取文件"), bookmark("获取行号"));
        BookmarkTreeNode save = group("确认并保存", bookmark("确认名称"), bookmark("保存书签"));
        BookmarkTreeNode root = group("project", bookmark("触发快捷键"), capture, save, bookmark("刷新定位锚点"));
        BookmarkChain chain = new BookmarkChain(root);
        assertEquals(7, checkLayout(chain.snapshot(root)).links().size());

        chain.toggle(capture);
        assertEquals(6, checkLayout(chain.snapshot(root)).links().size());
        chain.toggle(save);
        assertEquals(5, checkLayout(chain.snapshot(root)).links().size());
    }

    @Test
    void openingASubgroupTurnsItsColumnOfBookmarksIntoTheMainRow() {
        BookmarkTreeNode auth = group("auth", bookmark("check"), bookmark("sign"));
        BookmarkTreeNode root = group("project", auth);
        checkLayout(new BookmarkChain(root).snapshot(root));
        BookmarkFlowLayout standalone = checkLayout(new BookmarkChain(auth).snapshot(root));
        assertEquals(List.of(START, BOOKMARK, BOOKMARK, END), standalone.boxes().stream().map(Box::kind).toList());
    }

    @Test
    void longChainStaysInOneRowAtTheTopAndOneColumnInsideAGroup() {
        BookmarkTreeNode longChain = group("long");
        for (int i = 0; i < 32; i++) {
            longChain.add(bookmark("step" + i));
        }
        BookmarkTreeNode root = group("project", bookmark("before"), longChain, bookmark("after"));
        checkLayout(new BookmarkChain(root).snapshot(root));
        checkLayout(new BookmarkChain(longChain).snapshot(root));
    }

    @Test
    void connectsEmptyFoldedAndNestedGroupsOnlyToTheirDirectNeighbors() {
        BookmarkTreeNode folded = group("folded", bookmark("hidden"));
        BookmarkTreeNode inner = group("inner", folded, bookmark("check"), group("empty"));
        BookmarkTreeNode outer = group("outer", bookmark("entry"), inner, bookmark("exit"));
        BookmarkTreeNode root = group("project", group("emptyRootChild"), outer, group("last", bookmark("done")));
        BookmarkChain chain = new BookmarkChain(root);
        chain.toggle(folded);
        checkLayout(chain.snapshot(root));
        checkLayout(new BookmarkChain(outer).snapshot(root));
    }

    private static BookmarkFlowLayout checkLayout(Step root) {
        BookmarkFlowLayout layout = BookmarkFlowLayout.create(root);
        Iterator<Box> boxes = layout.boxes().iterator();
        List<Link> expected = new ArrayList<>();
        checkLevel(root, null, boxes, expected);
        assertFalse(boxes.hasNext());
        assertEquals(expected.size(), layout.links().size());
        assertEquals(new HashSet<>(expected), new HashSet<>(layout.links()));

        Rectangle canvas = new Rectangle(layout.width(), layout.height());
        for (Box box : layout.boxes()) {
            assertTrue(canvas.contains(box.bounds()));
            Rectangle interior = new Rectangle(box.hitArea());
            interior.grow(-1, -1); // Arrows may touch the border, never the card or header text.
            for (Link link : layout.links()) {
                Point a = link.from(), b = link.to();
                assertFalse(interior.intersectsLine(a.x, a.y, b.x, b.y), () -> link + " crosses " + box);
            }
        }
        return layout;
    }

    private static void checkLevel(Step parent, Box frame, Iterator<Box> boxes, List<Link> expected) {
        List<Box> siblings = new ArrayList<>();
        if (frame == null) {
            Box start = boxes.next();
            assertEquals(START, start.kind());
            siblings.add(start);
        }
        for (Step child : parent.children()) {
            Box box = boxes.next();
            assertSame(child.node(), box.node());
            assertEquals(child.node().isGroup() ? GROUP : BOOKMARK, box.kind());
            assertEquals(child.expanded(), box.frame());
            if (frame != null) {
                assertTrue(frame.bounds().contains(box.bounds()));
                assertFalse(frame.hitArea().intersects(box.bounds()));
            }
            siblings.add(box);
            if (child.expanded()) checkLevel(child, box, boxes, expected);
        }
        if (frame == null) {
            Box end = boxes.next();
            assertEquals(END, end.kind());
            siblings.add(end);
        }
        for (int i = 1; i < siblings.size(); i++) {
            Rectangle a = siblings.get(i - 1).bounds(), b = siblings.get(i).bounds();
            if (frame == null) {
                assertEquals(a.getCenterY(), b.getCenterY());
                assertTrue(a.getMaxX() < b.x);
                int y = (int) a.getCenterY();
                expected.add(new Link(new Point(a.x + a.width, y), new Point(b.x, y)));
            } else {
                assertEquals(a.getCenterX(), b.getCenterX());
                assertTrue(a.getMaxY() < b.y);
                int x = (int) a.getCenterX();
                expected.add(new Link(new Point(x, a.y + a.height), new Point(x, b.y)));
            }
        }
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
