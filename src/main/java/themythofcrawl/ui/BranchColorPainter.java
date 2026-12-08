package themythofcrawl.ui;

import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import javax.swing.tree.TreePath;

import themythofcrawl.app.Engine;
import themythofcrawl.core.BranchColors;
import themythofcrawl.core.Config;
import themythofcrawl.core.Hierarchy;
import themythofcrawl.ui.kit.ThemedTree;
import themythofcrawl.ui.theme.Theme;

/**
 * V_12.8 "Màu nhánh": every branch gets one colour (its icon colour, a palette colour per big branch, or the one
 * the user picked). Every row of the branch shows it as a strip on the tree's left edge and (style
 * "Dải màu + nền nhạt") a light tint of the whole row, so a long tree reads as blocks instead of one grey list.
 * V_12.9: nothing is drawn inside the indentation (it collided with the expand arrows in Burp's own theme).
 * Theme tokens keep it readable on light and dark Burp themes.
 */
final class BranchColorPainter implements ThemedTree.RowDecorator {
    private final Engine engine;
    /** Palette colours of the big branches, per parent node (nodes are rebuilt with the tree, so this stays fresh). */
    private final Map<Node, Map<String, String>> topColours = new WeakHashMap<>();

    BranchColorPainter(Engine engine) {
        this.engine = engine;
    }

    @Override
    public void paintRow(Graphics2D g, ThemedTree tree, int row, TreePath path, Rectangle b) {
        Config c = engine.config();
        BranchColors.Style style = BranchColors.Style.of(c.treeColorStyle);
        if (style == BranchColors.Style.OFF) {
            return;
        }
        Theme.Token tok = rowColor(path, BranchColors.Source.of(c.treeColorSource), tree);
        if (tok == null) {
            return;
        }
        // V_16.12: Linear/Vercel calm neutral rows — subtle whisper tint on folder headers (0.24) and ultra-soft
        // tint (0.16) on API rows in RAIL_TINT mode, plus a clean 3px left edge indicator.
        Object last = path.getLastPathComponent();
        boolean folderHeader = last instanceof Node n && n.kind == Node.Kind.FOLDER;
        if (style == BranchColors.Style.RAIL_TINT) {
            g.setColor(Theme.mix(tree.getBackground(), tok.fill(), folderHeader ? 0.24 : 0.16));
            g.fillRect(0, b.y, tree.getWidth(), b.height);
        }
        g.setColor(tok.base());
        g.fillRoundRect(0, b.y + 1, stripWidth(tree), Math.max(2, b.height - 2), 3, 3);
    }

    /** Width of the colour strip on the tree's left edge (fits in the margin before the first expand arrow). */
    static int stripWidth(ThemedTree tree) {
        return Math.max(3, Theme.of(tree.getBackground(), tree.getForeground()).scaled(3));
    }

    /** The colour of a row: its own branch's, else the nearest coloured parent branch's; null = none. */
    Theme.Token rowColor(TreePath path, BranchColors.Source source, ThemedTree tree) {
        Theme th = Theme.of(tree.getBackground(), tree.getForeground());
        Object[] nodes = path.getPath();
        for (int i = nodes.length - 1; i >= 0; i--) {
            if (!(nodes[i] instanceof Node n) || n.kind != Node.Kind.FOLDER || !(n.payload instanceof String p)) {
                continue;
            }
            String key = BranchColors.ownColor(p, source, engine::explicitBranchColor, engine::iconColorKey,
                    q -> topColor(n, q));
            if (key != null) {
                return token(th, key, n.depth);
            }
        }
        return null;
    }

    private String topColor(Node n, String path) {
        Node parent = n.getParent() instanceof Node pn ? pn : null;
        if (parent == null) {
            return BranchColors.assignPalette(List.of(path)).get(Hierarchy.key(path));
        }
        Map<String, String> m = topColours.get(parent);
        String key = Hierarchy.key(path);
        if (m == null || !m.containsKey(key)) {
            List<String> siblings = new ArrayList<>();
            for (int i = 0; i < parent.getChildCount(); i++) {
                if (parent.getChildAt(i) instanceof Node s && s.kind == Node.Kind.FOLDER && s.payload instanceof String sp) {
                    siblings.add(sp);
                }
            }
            if (!siblings.contains(path)) {
                siblings.add(path);
            }
            m = BranchColors.assignPalette(siblings);
            topColours.put(parent, m);
        }
        return m.get(key);
    }

    static Theme.Token token(Theme th, String key, int depth) {
        int lv = BranchColors.levelOf(key);
        if (lv > 0) {
            return th.level(lv);
        }
        if (key.startsWith("#")) {
            return th.tokenForColorKey(null, key);
        }
        return th.tokenForColorKey(key, null);
    }
}
