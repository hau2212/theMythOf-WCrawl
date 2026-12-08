package themythofcrawl.ui;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.plaf.basic.BasicTabbedPaneUI;

import themythofcrawl.ui.kit.SegmentedToggle;
import themythofcrawl.ui.theme.Theme;

/**
 * V_14.10 new shell (plan V13_9 mục 3, giai đoạn P1): a left rail with 5 areas (Thu thập · Phân quyền · Hộp việc ·
 * Dự án · Cài đặt), a bar with the pages of the chosen area, and a status bar. The old tabs keep living in
 * {@link MainPanel#tabs} (its tab strip is hidden), so every existing "open tab X" keeps working; the rail and the bar
 * only follow and drive it.
 */
final class Shell {

    /** The 5 areas, in rail order (Ctrl+1 .. Ctrl+5). */
    enum Area {
        COLLECT("Thu thập", "Cây và danh sách API: bắt, xếp nhánh, gửi theo vai trò", (t, s) -> Icons.branch(t, s)),
        ACCESS("Phân quyền", "Ma trận vai trò x API, Lỗi, tài khoản test", (t, s) -> Icons.role(t, s)),
        INBOX("Hộp việc", "Mọi thứ đang chờ bạn: chờ duyệt, xếp chỗ, chờ đẩy lên server, lỗi", (t, s) -> Icons.hourglass(t, s)),
        PROJECT("Dự án", "File Excel, làm chung, server round", (t, s) -> Icons.document(t, s)),
        SETTINGS("Cài đặt", "Cấu hình, nhật ký", (t, s) -> Icons.gear(t, s));

        final String title;
        final String tip;
        final BiFunction<Color, Integer, Icon> icon;

        Area(String title, String tip, BiFunction<Color, Integer, Icon> icon) {
            this.title = title;
            this.tip = tip;
            this.icon = icon;
        }
    }

    /** A JTabbedPane that shows no tab strip (the rail and the page bar replace it). Survives LAF switches. */
    static final class HiddenTabs extends JTabbedPane {
        @Override
        public void updateUI() {
            setUI(new BasicTabbedPaneUI() {
                @Override
                protected int calculateTabAreaHeight(int placement, int runCount, int maxTabHeight) {
                    return 0;
                }

                @Override
                protected int calculateTabAreaWidth(int placement, int runCount, int maxTabWidth) {
                    return 0;
                }

                @Override
                protected java.awt.Insets getContentBorderInsets(int placement) {
                    return new java.awt.Insets(0, 0, 0, 0);
                }

                @Override
                protected java.awt.Insets getTabAreaInsets(int placement) {
                    return new java.awt.Insets(0, 0, 0, 0);
                }

                @Override
                protected void paintTabArea(Graphics g, int placement, int selectedIndex) {
                    // no strip
                }

                @Override
                protected void paintContentBorder(Graphics g, int placement, int selectedIndex) {
                    // no border
                }
            });
            setOpaque(false);
        }
    }

    final JPanel rail = new JPanel() {
        @Override
        public void updateUI() {
            super.updateUI();
            applyColours();   // follows Burp's theme switch
        }
    };
    final JPanel pageBar = new JPanel(new BorderLayout());
    final JPanel statusBar = new JPanel(new BorderLayout());
    private final JPanel pageBarLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, Theme.SPACE_2, 2));
    private final JLabel areaTitle = new JLabel();
    private final JPanel statusLeft = new JPanel(new FlowLayout(FlowLayout.LEFT, Theme.SPACE_3, 1));
    private final JPanel statusRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, Theme.SPACE_3, 1));
    private final MainPanel ui;
    private final Map<Area, List<Component>> pages = new EnumMap<>(Area.class);
    private final Map<Area, Component> lastPage = new EnumMap<>(Area.class);
    private final Map<Area, RailItem> items = new EnumMap<>(Area.class);
    private final Map<Area, Supplier<Integer>> badges = new EnumMap<>(Area.class);
    private Area current;
    private SegmentedToggle pageSwitch;
    private Area pageSwitchArea;
    private boolean syncing;

    Shell(MainPanel ui) {
        this.ui = ui;
        rail.setLayout(new BoxLayout(rail, BoxLayout.Y_AXIS));
        rail.setBorder(BorderFactory.createEmptyBorder(Theme.SPACE_2, 0, Theme.SPACE_2, 0));
        for (Area a : Area.values()) {
            RailItem it = new RailItem(a);
            items.put(a, it);
            rail.add(it);
        }
        rail.add(javax.swing.Box.createVerticalGlue());
        areaTitle.setBorder(BorderFactory.createEmptyBorder(0, Theme.SPACE_2, 0, Theme.SPACE_2));
        pageBarLeft.setOpaque(false);
        pageBarLeft.add(areaTitle);
        pageBar.add(pageBarLeft, BorderLayout.WEST);
        pageBar.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        statusLeft.setOpaque(false);
        statusRight.setOpaque(false);
        statusBar.add(statusLeft, BorderLayout.CENTER);
        statusBar.add(statusRight, BorderLayout.EAST);
        applyColours();
    }

    /** Puts {@code page} (already a tab of {@link MainPanel#tabs}) into an area. */
    void place(Area a, Component page) {
        pages.computeIfAbsent(a, k -> new ArrayList<>()).add(page);
    }

    void badge(Area a, Supplier<Integer> count) {
        badges.put(a, count);
    }

    List<Component> pagesOf(Area a) {
        return pages.getOrDefault(a, List.of());
    }

    Area areaOf(Component page) {
        for (Map.Entry<Area, List<Component>> e : pages.entrySet()) {
            if (e.getValue().contains(page)) {
                return e.getKey();
            }
        }
        return Area.COLLECT;
    }

    Area current() {
        return current;
    }

    /** Opens an area: the page used last there, else its first page. */
    void select(Area a) {
        List<Component> ps = pagesOf(a);
        if (ps.isEmpty()) {
            return;
        }
        Component p = lastPage.get(a);
        ui.tabs.setSelectedComponent(p != null && ps.contains(p) ? p : ps.get(0));
    }

    /** Follows {@link MainPanel#tabs}: rail highlight, page bar, badges. Cheap; called on every tab change and tick. */
    void sync() {
        if (syncing) {
            return;
        }
        syncing = true;
        try {
            Component sel = ui.tabs.getSelectedComponent();
            Area a = areaOf(sel);
            lastPage.put(a, sel);
            boolean areaChanged = a != current;
            current = a;
            for (Map.Entry<Area, RailItem> e : items.entrySet()) {
                Supplier<Integer> b = badges.get(e.getKey());
                int n = 0;
                try {
                    n = b == null ? 0 : b.get();
                } catch (RuntimeException ignored) {
                    n = 0;
                }
                e.getValue().set(e.getKey() == a, n);
            }
            if (areaChanged || pageSwitchArea != a) {
                rebuildPageSwitch(a);
            }
            List<Component> ps = pagesOf(a);
            int idx = ps.indexOf(sel);
            if (pageSwitch != null && idx >= 0 && pageSwitch.selectedIndex() != idx) {
                pageSwitch.setSelectedIndex(idx, false);
            }
            if (pageSwitch != null) {
                for (int i = 0; i < ps.size(); i++) {
                    String t = titleOf(ps.get(i));
                    pageSwitch.setOptionText(i, t);
                }
            }
        } finally {
            syncing = false;
        }
    }

    private String titleOf(Component page) {
        int i = ui.tabs.indexOfComponent(page);
        String t = i < 0 ? "" : ui.tabs.getTitleAt(i);
        if (page == ui.inbox.panel) {
            int n = ui.inbox.total();
            return n > 0 ? t + " (" + n + ")" : t;
        }
        if (page == ui.autoPushQueue.panel) {
            int n = ui.autoPushQueue.count();
            return n > 0 ? t + " (" + n + ")" : t;
        }
        return t;
    }

    private void rebuildPageSwitch(Area a) {
        if (pageSwitch != null) {
            pageBarLeft.remove(pageSwitch);
            pageSwitch = null;
        }
        pageSwitchArea = a;
        areaTitle.setText(a.title);
        List<Component> ps = pagesOf(a);
        if (ps.size() > 1) {
            List<SegmentedToggle.Option> opts = new ArrayList<>();
            for (Component p : ps) {
                int i = ui.tabs.indexOfComponent(p);
                opts.add(new SegmentedToggle.Option(titleOf(p), i < 0 ? null : ui.tabs.getToolTipTextAt(i), t -> t.accent,
                        (t, s) -> null, false));
            }
            pageSwitch = new SegmentedToggle(opts.toArray(new SegmentedToggle.Option[0]));
            pageSwitch.setFixedHeight(24);
            int idx = ps.indexOf(ui.tabs.getSelectedComponent());
            pageSwitch.setSelectedIndex(Math.max(0, idx));
            pageSwitch.onChange(i -> {
                if (!syncing && i >= 0 && i < ps.size()) {
                    ui.tabs.setSelectedComponent(ps.get(i));
                }
            });
            pageBarLeft.add(pageSwitch);
        }
        pageBarLeft.revalidate();
        pageBarLeft.repaint();
    }

    /** Status bar parts: text + optional click. Rebuilt by {@link MainPanel#syncStatusBar()}. */
    void setStatus(LinkedHashMap<String, Runnable> left, LinkedHashMap<String, Runnable> right) {
        fill(statusLeft, left);
        fill(statusRight, right);
    }

    private void fill(JPanel p, LinkedHashMap<String, Runnable> parts) {
        // reuse labels when the texts did not change (no flicker on every tick)
        List<String> now = new ArrayList<>(parts.keySet());
        List<String> before = new ArrayList<>();
        for (Component c : p.getComponents()) {
            if (c instanceof JLabel l) {
                before.add(l.getText());
            }
        }
        if (now.equals(before)) {
            return;
        }
        p.removeAll();
        Theme th = Theme.current();
        for (Map.Entry<String, Runnable> e : parts.entrySet()) {
            String txt = e.getKey();
            boolean webActive = txt != null && txt.startsWith("WCrawl Web:");
            JLabel l = new JLabel(txt);
            l.setFont(webActive ? th.smallBoldFont : th.smallFont);
            l.setForeground(webActive ? th.accent.text() : th.muted);
            if (e.getValue() != null) {
                Runnable r = e.getValue();
                l.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                l.setToolTipText(webActive ? "Bấm để xem hoặc đổi Port WCrawl Web" : "Bấm để mở");
                l.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mousePressed(MouseEvent ev) {
                        if (ev.getButton() == MouseEvent.BUTTON1) {
                            Ui.safe(x -> r.run()).actionPerformed(null);
                        }
                    }
                });
            }
            p.add(l);
        }
        p.revalidate();
        p.repaint();
    }

    void applyColours() {
        if (rail == null || statusBar == null || statusLeft == null || statusRight == null || areaTitle == null || pageBar == null) {
            return;   // called from the rail's constructor, before the fields exist
        }
        Theme th = Theme.current();
        rail.setBackground(th.surfaceAlt);
        rail.setOpaque(true);
        rail.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 0, 1, th.border),
                BorderFactory.createEmptyBorder(Theme.SPACE_2, 0, Theme.SPACE_2, 0)));
        statusBar.setBackground(th.surfaceAlt);
        statusBar.setOpaque(true);
        statusBar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, th.border));
        pageBar.setOpaque(false);
        areaTitle.setFont(th.boldFont);
        areaTitle.setForeground(th.fg);
        for (Component c : statusLeft.getComponents()) {
            c.setForeground(th.muted);
        }
        for (Component c : statusRight.getComponents()) {
            boolean webActive = c instanceof JLabel jl && jl.getText() != null && jl.getText().startsWith("WCrawl Web:");
            c.setForeground(webActive ? th.accent.text() : th.muted);
        }
    }

    /** One rail entry: icon above a short label, accent strip when selected, red count when work waits. */
    final class RailItem extends JPanel {
        final Area area;
        private boolean selected;
        private int count;
        private boolean hover;

        RailItem(Area area) {
            this.area = area;
            setOpaque(false);
            setFocusable(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(area.title + ": " + area.tip + " (Ctrl+" + (area.ordinal() + 1) + ")");
            getAccessibleContext().setAccessibleName(area.title);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) {
                        select(area);
                    }
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
            addKeyListener(new java.awt.event.KeyAdapter() {
                @Override
                public void keyPressed(KeyEvent e) {
                    if (e.getKeyCode() == KeyEvent.VK_ENTER || e.getKeyCode() == KeyEvent.VK_SPACE) {
                        select(area);
                    }
                }
            });
            addFocusListener(new java.awt.event.FocusAdapter() {
                @Override
                public void focusGained(java.awt.event.FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(java.awt.event.FocusEvent e) {
                    repaint();
                }
            });
        }

        void set(boolean sel, int n) {
            if (sel != selected || n != count) {
                selected = sel;
                count = n;
                getAccessibleContext().setAccessibleDescription(n > 0 ? n + " việc" : null);
                repaint();
            }
        }

        boolean isSelectedArea() {
            return selected;
        }

        int count() {
            return count;
        }

        @Override
        public Dimension getPreferredSize() {
            Theme th = Theme.current();
            return new Dimension(th.scaled(84), th.scaled(58));
        }

        @Override
        public Dimension getMaximumSize() {
            return getPreferredSize();
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Theme th = Theme.current();
            Graphics2D g = (Graphics2D) g0.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                int w = getWidth();
                int h = getHeight();
                int pad = th.scaled(4);
                if (selected || hover || isFocusOwner()) {
                    g.setColor(selected ? th.accent.fill() : th.hover);
                    g.fillRoundRect(pad, 1, w - 2 * pad, h - 2, th.scaled(8), th.scaled(8));
                }
                if (selected) {
                    g.setColor(th.accent.base());
                    g.fillRoundRect(0, th.scaled(10), th.scaled(3), h - th.scaled(20), th.scaled(3), th.scaled(3));
                }
                Color fg = selected ? th.accent.text() : th.muted;
                int is = th.scaled(18);
                Icon ic = area.icon.apply(fg, is);
                ic.paintIcon(this, g, (w - ic.getIconWidth()) / 2, th.scaled(9));
                g.setFont(selected ? th.smallBoldFont : th.smallFont);
                g.setColor(selected ? th.fg : th.muted);
                FontMetrics fm = g.getFontMetrics();
                String t = area.title;
                g.drawString(t, (w - fm.stringWidth(t)) / 2, th.scaled(9) + is + th.scaled(6) + fm.getAscent());
                if (count > 0) {
                    String s = count > 99 ? "99+" : String.valueOf(count);
                    g.setFont(th.smallBoldFont);
                    FontMetrics bm = g.getFontMetrics();
                    int bw = Math.max(bm.getHeight(), bm.stringWidth(s) + th.scaled(8));
                    int bh = bm.getHeight();
                    int bx = w / 2 + th.scaled(4);
                    int by = th.scaled(4);
                    g.setColor(th.danger.solidFill());
                    g.fillRoundRect(bx, by, bw, bh, bh, bh);
                    g.setColor(th.danger.onSolid());
                    g.drawString(s, bx + (bw - bm.stringWidth(s)) / 2, by + bm.getAscent());
                }
            } finally {
                g.dispose();
            }
        }
    }
}
