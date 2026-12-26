package indi.bookmarkx.ui.chain;

import indi.bookmarkx.ui.chain.BookmarkChain.Step;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

/** Geometry in logical pixels, independent of the editor's zoom and pan. */
record BookmarkFlowLayout(int width, int height, List<Box> boxes, List<Link> links) {
    static final int HEADER = 44;
    private static final int COLUMN_GAP = 50;
    private static final int ROW_GAP = 36;
    private static final int INSET = 32;
    private static final int BOTTOM = 20;
    private static final int TERMINAL_WIDTH = 82;
    private static final int TERMINAL_HEIGHT = 38;

    enum Kind { START, END, BOOKMARK, GROUP }

    record Box(Kind kind, Step step, int depth, Rectangle bounds) {
        BookmarkTreeNode node() {
            return step == null ? null : step.node();
        }

        boolean frame() {
            return kind == Kind.GROUP && step.expanded();
        }

        Rectangle hitArea() {
            return frame() ? new Rectangle(bounds.x, bounds.y, bounds.width, HEADER) : bounds;
        }
    }

    record Link(Point from, Point to) {}

    static BookmarkFlowLayout create(Step root) {
        if (root == null || !root.expanded()) {
            return new BookmarkFlowLayout(0, 0, List.of(), List.of());
        }

        List<Block> row = new ArrayList<>();
        row.add(Block.terminal(Kind.START));
        for (Step child : root.children()) {
            row.add(Block.measure(child));
        }
        row.add(Block.terminal(Kind.END));

        int width = COLUMN_GAP * (row.size() - 1);
        int height = 0;
        for (Block block : row) {
            width += block.width;
            height = Math.max(height, block.height);
        }

        BookmarkFlowLayout layout = new BookmarkFlowLayout(width, height, new ArrayList<>(), new ArrayList<>());
        layout.place(row, 0, 0, height / 2);
        return layout;
    }

    /** Measure from the leaves up so each group fits its widest child. */
    private record Block(Kind kind, Step step, int width, int height, List<Block> children) {
        static Block terminal(Kind kind) {
            return new Block(kind, null, TERMINAL_WIDTH, TERMINAL_HEIGHT, List.of());
        }

        static Block measure(Step step) {
            if (!step.expanded()) {
                boolean group = step.node().isGroup();
                return new Block(group ? Kind.GROUP : Kind.BOOKMARK, step, group ? 176 : 196, 84, List.of());
            }

            List<Block> children = new ArrayList<>();
            int width = 0;
            int height = HEADER + BOTTOM + ROW_GAP * (step.children().size() - 1);
            for (Step child : step.children()) {
                Block block = measure(child);
                children.add(block);
                width = Math.max(width, block.width);
                height += block.height;
            }
            return new Block(Kind.GROUP, step, width + 2 * INSET, height, children);
        }
    }

    /** The open group is a row. Each nested group owns a separate vertical chain. */
    private void place(List<Block> siblings, int depth, int cursor, int center) {
        boolean horizontal = depth == 0;
        Point previous = null;
        for (Block block : siblings) {
            int x = horizontal ? cursor : center - block.width / 2;
            int y = horizontal ? center - block.height / 2 : cursor;
            boxes.add(new Box(block.kind, block.step, depth, new Rectangle(x, y, block.width, block.height)));

            // Connect sibling borders even when the node contains an expanded flow.
            if (previous != null) {
                Point entry = horizontal ? new Point(x, center) : new Point(center, y);
                links.add(new Link(previous, entry));
            }
            previous = horizontal ? new Point(x + block.width, center) : new Point(center, y + block.height);
            cursor += horizontal ? block.width + COLUMN_GAP : block.height + ROW_GAP;

            if (!block.children.isEmpty()) {
                place(block.children, depth + 1, y + HEADER, x + block.width / 2);
            }
        }
    }
}
