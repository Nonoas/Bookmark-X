package indi.bookmarkx.ui.chain;

import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.UIUtil;
import indi.bookmarkx.common.I18N;
import indi.bookmarkx.model.BookmarkNodeModel;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Box;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Kind;
import indi.bookmarkx.ui.chain.BookmarkFlowLayout.Link;
import indi.bookmarkx.ui.tree.BookmarkTreeNode;

import java.awt.*;

/** Paints in diagram coordinates. The canvas applies the viewport transform once. */
final class BookmarkFlowPainter {
    private static final Color BLUE = new JBColor(0x2864CB, 0x80ADFF);
    private static final Color VIOLET = new JBColor(0x7449BB, 0xBE9AFB);
    private static final Color TEAL = new JBColor(0x067F81, 0x51CBC7);
    private static final Color GREEN = new JBColor(0x16815B, 0x61D6A0);
    private static final Color RED = new JBColor(0xB74743, 0xFD928D);
    private static final Color LINE = new JBColor(0x647B9C, 0x92A7C5);
    private static final Color SECONDARY = new JBColor(0x58677C, 0xAFBCCD);
    private static final Color SURFACE = new JBColor(0xFFFFFF, 0x2D323B);

    private final Graphics2D g;
    private final Font title = UIUtil.getLabelFont().deriveFont(Font.BOLD, 14f);
    private final Font label = UIUtil.getLabelFont().deriveFont(Font.PLAIN, 12f);

    BookmarkFlowPainter(Graphics2D g) {
        this.g = g;
    }

    void paint(BookmarkFlowLayout layout, BookmarkTreeNode selected, BookmarkTreeNode hovered) {
        Rectangle clip = g.getClipBounds();
        for (Box box : layout.boxes()) {
            if (clip != null && !clip.intersects(box.bounds())) continue;
            boolean active = box.node() != null && box.node() == selected;
            boolean hover = box.node() != null && box.node() == hovered;
            switch (box.kind()) {
                case START, END -> terminal(box.bounds(), box.kind() == Kind.START);
                case GROUP -> group(box, active, hover);
                case BOOKMARK -> bookmark(box, active, hover);
            }
        }
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(LINE);
        if (clip != null) clip.grow(6, 6);
        for (Link link : layout.links()) {
            Point from = link.from();
            Point to = link.to();
            if (clip == null || clip.intersectsLine(from.x, from.y, to.x, to.y)) {
                connector(from, to);
            }
        }
    }

    private void terminal(Rectangle r, boolean start) {
        Color accent = start ? GREEN : RED;
        card(r, 38, blend(SURFACE, accent, .11f), accent, 1.4f);
        int x = r.x + 16;
        int y = r.y + r.height / 2;
        g.setColor(accent);
        if (start) {
            g.fillPolygon(new int[]{x, x, x + 9}, new int[]{y - 6, y + 6, y}, 3);
        } else {
            g.fillRoundRect(x, y - 5, 10, 10, 3, 3);
        }
        text(I18N.get(start ? "bookmark.chain.start" : "bookmark.chain.end"), x + 16, y, r.width - 38, title, accent);
    }

    private void group(Box box, boolean active, boolean hover) {
        Rectangle r = box.bounds();
        Color accent = box.depth() % 2 == 0 ? VIOLET : TEAL;
        Color background = blend(SURFACE, accent, active || hover ? .14f : .06f);
        Color border = active || hover ? accent : blend(SURFACE, accent, .58f);
        card(r, 22, background, border, active ? 2.5f : 1.4f);
        int center = r.y + (box.frame() ? BookmarkFlowLayout.HEADER / 2 : 28);
        int right = r.x + r.width - 16;
        if (box.node().getChildCount() > 0) {
            g.setColor(accent);
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(right - 15, center - 7, 15, 15, 4, 4);
            g.drawLine(right - 11, center, right - 4, center);
            if (!box.frame()) g.drawLine(right - 8, center - 3, right - 8, center + 4);
            right -= 26;
        }
        String count = I18N.get("bookmark.chain.count", box.step().bookmarkCount());
        if (box.frame()) {
            int width = g.getFontMetrics(label).stringWidth(count);
            right -= width;
            text(count, right, center, width, label, accent);
            right -= 10;
        } else {
            text(count, r.x + 17, r.y + 56, r.width - 34, label, SECONDARY);
        }
        // The folder silhouette and fold control distinguish a subprocess from a bookmark.
        g.setColor(accent);
        g.fillRoundRect(r.x + 16, center - 7, 9, 6, 3, 3);
        g.fillRoundRect(r.x + 16, center - 4, 17, 11, 3, 3);
        text(box.node().toString(), r.x + 41, center, right - r.x - 41, title, accent);
    }

    private void bookmark(Box box, boolean active, boolean hover) {
        Rectangle r = box.bounds();
        BookmarkNodeModel model = (BookmarkNodeModel) box.node().getUserObject();
        OpenFileDescriptor target = model.getOpenFileDescriptor();
        boolean valid = target != null && target.canNavigate();
        Color accent = valid ? BLUE : RED;
        if (active) {
            g.setColor(blend(SURFACE, accent, .24f));
            g.fillRoundRect(r.x - 4, r.y - 4, r.width + 8, r.height + 8, 24, 24);
        }
        Color fill = active || hover ? blend(SURFACE, accent, .10f) : SURFACE;
        Color stroke = active || hover ? accent : blend(SURFACE, valid ? LINE : RED, .6f);
        card(r, 18, fill, stroke, active ? 2.5f : 1.4f);
        int x = r.x + 15;
        int y = r.y + 19;
        g.setColor(accent);
        g.fillPolygon(new int[]{x, x + 11, x + 11, x + 5, x},
                new int[]{y, y, y + 15, y + 11, y + 15}, 5);
        String number = box.step().number();
        int numberWidth = Math.min(55, g.getFontMetrics(label).stringWidth(number));
        text(number, r.x + r.width - 15 - numberWidth, y + 7, numberWidth, label, accent);
        text(model.getName(), x + 20, y + 7, r.width - 60 - numberWidth, title, UIUtil.getLabelForeground());
        if (valid) {
            String line = " : " + (model.getLine() + 1);
            int width = g.getFontMetrics(label).stringWidth(line);
            int fileWidth = text(target.getFile().getName(), x, r.y + 57, r.width - 30 - width, label, SECONDARY);
            text(line, x + fileWidth, r.y + 57, width, label, accent);
        } else {
            text(I18N.get("bookmark.chain.unavailable"), x, r.y + 57, r.width - 30, label, RED);
        }
    }

    private void connector(Point first, Point last) {
        int dx = Integer.signum(last.x - first.x);
        int dy = Integer.signum(last.y - first.y);
        g.drawLine(first.x, first.y, last.x - 6 * dx, last.y - 6 * dy);
        g.fillOval(first.x - 3, first.y - 3, 6, 6);
        int baseX = last.x - 10 * dx;
        int baseY = last.y - 10 * dy;
        g.fillPolygon(new int[]{last.x, baseX - 5 * dy, baseX + 5 * dy},
                new int[]{last.y, baseY + 5 * dx, baseY - 5 * dx}, 3);
    }

    private int text(String value, int x, int center, int width, Font font, Color color) {
        if (value == null || width <= 0) return 0;
        FontMetrics metrics = g.getFontMetrics(font);
        if (metrics.stringWidth(value) > width) {
            int limit = width - metrics.stringWidth("…");
            int end = 0;
            int used = 0;
            while (end < value.length()) {
                int cp = value.codePointAt(end);
                used += metrics.charWidth(cp);
                if (used > limit) break;
                end += Character.charCount(cp);
            }
            value = value.substring(0, end) + "…";
        }
        g.setFont(font);
        g.setColor(color);
        g.drawString(value, x, center + (metrics.getAscent() - metrics.getDescent()) / 2);
        return metrics.stringWidth(value);
    }

    private void card(Rectangle r, int arc, Color fill, Color outline, float weight) {
        g.setColor(fill);
        g.fillRoundRect(r.x, r.y, r.width, r.height, arc, arc);
        g.setStroke(new BasicStroke(weight));
        g.setColor(outline);
        g.drawRoundRect(r.x, r.y, r.width, r.height, arc, arc);
    }

    private static Color blend(Color a, Color b, float amount) {
        return new Color(Math.round(a.getRed() * (1 - amount) + b.getRed() * amount),
                Math.round(a.getGreen() * (1 - amount) + b.getGreen() * amount),
                Math.round(a.getBlue() * (1 - amount) + b.getBlue() * amount));
    }
}
