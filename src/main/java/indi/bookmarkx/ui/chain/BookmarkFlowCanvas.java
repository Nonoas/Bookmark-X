package indi.bookmarkx.ui.chain;

import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import indi.bookmarkx.common.I18N;
import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.ui.chain.BookmarkChain.Step;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Box;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;

import javax.swing.*;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.util.function.Consumer;

final class BookmarkFlowCanvas extends JComponent {
    private final Consumer<BookmarkTreeNode> activate;
    private Step root;
    private BookmarkFlowLayout diagram = BookmarkFlowLayout.create(null);
    private BookmarkTreeNode selected;
    private BookmarkTreeNode hovered;
    private double offsetX, offsetY;
    private double scale = 1;
    private boolean manual;
    private boolean fitAll;
    private int lastWidth, lastHeight;

    BookmarkFlowCanvas(Consumer<BookmarkTreeNode> activate) {
        this.activate = activate;
        setOpaque(true);
        setFocusable(true);
        setToolTipText("");
        MouseAdapter mouse = new CanvasMouse();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        bind(KeyEvent.VK_LEFT, () -> move(-1));
        bind(KeyEvent.VK_UP, () -> move(-1));
        bind(KeyEvent.VK_RIGHT, () -> move(1));
        bind(KeyEvent.VK_DOWN, () -> move(1));
        bind(KeyEvent.VK_ENTER, () -> activate.accept(selected));
        bind(KeyEvent.VK_SPACE, () -> activate.accept(selected));
    }

    private void bind(int key, Runnable action) {
        registerKeyboardAction(e -> action.run(), KeyStroke.getKeyStroke(key, 0), WHEN_FOCUSED);
    }

    void setFlow(Step root, boolean reset) {
        this.root = root;
        if (reset) {
            manual = false;
            fitAll = false;
            selected = null;
        }
        hovered = null;
        int oldHeight = diagram.height();
        diagram = BookmarkFlowLayout.create(root);
        if (manual) {
            // Keep the main row still when a nested group changes height.
            offsetY += (oldHeight - diagram.height()) * scale / 2;
        }
        if (boundsOf(selected) == null) selected = null;
        updateViewport();
    }

    @Override
    public void doLayout() {
        if (getWidth() != lastWidth || getHeight() != lastHeight) {
            updateViewport();
        }
    }

    private void updateViewport() {
        lastWidth = getWidth();
        lastHeight = getHeight();
        if (manual) {
            constrain();
            repaint();
        } else {
            fit(fitAll);
        }
    }

    private static double unit() {
        return JBUI.scale(100) / 100.0;
    }

    void fit(boolean all) {
        manual = false;
        fitAll = all;
        if (getWidth() <= 0 || getHeight() <= 0) return;
        double widthScale = getWidth() / (diagram.width() + 90.0);
        double heightScale = getHeight() / (diagram.height() + 64.0);
        // Keep the main row centered vertically and the start visible on long flows.
        double minimum = all ? 0 : .75 * unit();
        setScale(Math.min(unit(), Math.max(minimum, Math.min(widthScale, heightScale))));
        offsetX = Math.max(24 * scale, (getWidth() - diagram.width() * scale) / 2);
        offsetY = (getHeight() - diagram.height() * scale) / 2;
        repaint();
    }

    void zoomBy(double factor) {
        zoomAt(getWidth() / 2.0, getHeight() / 2.0, factor);
    }

    void resetZoom() {
        zoomBy(unit() / scale);
    }

    private void zoomAt(double x, double y, double factor) {
        double old = scale;
        setScale(Math.max(.05 * unit(), Math.min(3 * unit(), scale * factor)));
        offsetX = x - (x - offsetX) * scale / old;
        offsetY = y - (y - offsetY) * scale / old;
        manual = true;
        constrain();
        repaint();
    }

    private void setScale(double scale) {
        int previous = percent();
        this.scale = scale;
        firePropertyChange("zoom", previous, percent());
    }

    int percent() {
        return (int) Math.round(100 * scale / unit());
    }

    private void constrain() {
        double margin = 56 * unit();
        offsetX = Math.max(margin - diagram.width() * scale, Math.min(offsetX, getWidth() - margin));
        offsetY = Math.max(margin - diagram.height() * scale, Math.min(offsetY, getHeight() - margin));
    }

    void select(BookmarkTreeNode node, boolean reveal) {
        Rectangle area = boundsOf(node);
        selected = area == null ? null : node;
        if (reveal && area != null && !getVisibleRect().contains(area)) {
            offsetX += getWidth() / 2.0 - area.getCenterX();
            offsetY += getHeight() / 2.0 - area.getCenterY();
        }
        repaint();
    }

    private void move(int delta) {
        var boxes = diagram.boxes();
        if (boxes.isEmpty()) return;
        int index = delta > 0 ? 0 : boxes.size() - 1;
        for (int i = 1; selected != null && i < boxes.size() - 1; i++) {
            if (boxes.get(i).node() == selected) {
                index = i;
                break;
            }
        }
        int next = Math.max(1, Math.min(boxes.size() - 2, index + delta));
        select(boxes.get(next).node(), true);
    }

    Rectangle boundsOf(BookmarkTreeNode node) {
        if (node == null) return null;
        for (Box box : diagram.boxes()) {
            if (box.node() == node) {
                Rectangle r = box.hitArea();
                return new Rectangle((int) (offsetX + r.x * scale), (int) (offsetY + r.y * scale),
                        (int) (r.width * scale), (int) (r.height * scale));
            }
        }
        return null;
    }

    private BookmarkTreeNode hit(Point point) {
        double x = (point.x - offsetX) / scale;
        double y = (point.y - offsetY) / scale;
        for (Box box : diagram.boxes()) {
            if (box.hitArea().contains(x, y)) return box.node();
        }
        return null;
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        BookmarkTreeNode node = hit(e.getPoint());
        if (node == null) return null;
        String text = StringUtil.escapeXmlEntities(node.toString());
        if (node.getUserObject() instanceof BookmarkNodeModel bookmark) {
            String target = bookmark.getFilePath().map(path -> path + ":" + (bookmark.getLine() + 1))
                    .orElseGet(() -> I18N.get("bookmark.chain.unavailable"));
            text += "<br>" + StringUtil.escapeXmlEntities(target);
        }
        return "<html>" + text + "</html>";
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setColor(UIUtil.getListBackground());
            g.fillRect(0, 0, getWidth(), getHeight());
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            if (diagram.boxes().isEmpty()) {
                String message = I18N.get(root == null ? "bookmark.chain.missing" : "bookmark.chain.empty");
                g.setColor(UIUtil.getContextHelpForeground());
                g.drawString(message, (getWidth() - g.getFontMetrics().stringWidth(message)) / 2, getHeight() / 2);
                return;
            }
            int gap = JBUI.scale(22);
            int dot = JBUI.scale(1);
            g.setColor(new JBColor(0xDCE1E9, 0x383B41));
            for (int x = (int) offsetX % gap; x < getWidth(); x += gap) {
                for (int y = (int) offsetY % gap; y < getHeight(); y += gap) {
                    g.fillRect(x, y, dot, dot);
                }
            }
            g.translate(offsetX, offsetY);
            g.scale(scale, scale);
            new BookmarkFlowPainter(g).paint(diagram, selected, hovered);
        } finally {
            g.dispose();
        }
    }

    private final class CanvasMouse extends MouseAdapter {
        private Point drag;
        private boolean moved;

        @Override
        public void mousePressed(MouseEvent e) {
            if (SwingUtilities.isLeftMouseButton(e) || SwingUtilities.isMiddleMouseButton(e)) {
                requestFocusInWindow();
                drag = e.getPoint();
                moved = false;
            }
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (drag == null || !moved && drag.distance(e.getPoint()) < 4) return;
            moved = true;
            manual = true;
            offsetX += e.getX() - drag.x;
            offsetY += e.getY() - drag.y;
            drag = e.getPoint();
            setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
            constrain();
            repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            drag = null;
            mouseMoved(e);
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (!moved && SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) {
                BookmarkTreeNode node = hit(e.getPoint());
                select(node, false);
                if (node != null) activate.accept(node);
            }
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            BookmarkTreeNode node = hit(e.getPoint());
            setCursor(Cursor.getPredefinedCursor(node == null ? Cursor.DEFAULT_CURSOR : Cursor.HAND_CURSOR));
            if (hovered != node) {
                hovered = node;
                repaint();
            }
        }

        @Override
        public void mouseExited(MouseEvent e) {
            hovered = null;
            repaint();
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            double turns = e.getPreciseWheelRotation();
            if (e.isControlDown() || e.isMetaDown()) {
                zoomAt(e.getX(), e.getY(), Math.pow(1.15, -turns));
            } else {
                manual = true;
                boolean horizontalOnly = diagram.width() * scale > getWidth() && diagram.height() * scale <= getHeight();
                if (e.isShiftDown() || horizontalOnly) offsetX -= turns * JBUI.scale(48);
                else offsetY -= turns * JBUI.scale(48);
                constrain();
                repaint();
            }
            e.consume();
        }
    }
}
