package themythofcrawl.ui;

import java.awt.BorderLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntSupplier;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

import themythofcrawl.app.Engine;
import themythofcrawl.model.ApiGroup;
import themythofcrawl.server.Reconcile;
import themythofcrawl.ui.theme.Theme;

/**
 * V_14.10 Hộp việc > Tổng hợp (plan V13_9 mục 5.3, first step): every kind of work waiting for you, with its count and
 * one main action. The red number on the rail is the total. Counting is cheap and throttled.
 */
final class Inbox {

    /** One kind of waiting work. */
    record Kind(String title, String hint, Function<Theme, Icon> icon, IntSupplier count, String action, Runnable open) {
    }

    final JPanel panel = new JPanel(new BorderLayout());
    private final JPanel list = new JPanel(new GridBagLayout());
    private final MainPanel ui;
    private final List<Kind> kinds = new ArrayList<>();
    private final List<JLabel> countLabels = new ArrayList<>();
    private final List<JButton> buttons = new ArrayList<>();
    private int[] counts = new int[0];
    private long countedAt;
    static final long RECOUNT_MS = 1500;

    Inbox(MainPanel ui) {
        this.ui = ui;
        Engine e = ui.engine;
        kinds.add(new Kind("Chờ duyệt (Cổng chặn)", "Request đang bị giữ ở Proxy chờ bạn: gửi lên server, gửi riêng, giữ lại hoặc hủy",
                t -> Icons.hourglass(t.danger.text(), 16), () -> e.proxyQueue().pendingCount(), "Mở hàng chờ",
                () -> ProxyInterceptDialog.showFloating(ui)));
        kinds.add(new Kind("API mới chờ xếp chỗ", "API vừa bắt chưa được xác nhận vị trí trên cây",
                t -> Icons.compass(t.warning.text(), 16), () -> (int) e.pendingGroups().stream().filter(g -> !g.dupPending()).count(),
                "Xếp chỗ", () -> ui.showAudit(0)));
        kinds.add(new Kind("Lần bắt trùng", "API trùng ở chỗ mới: giữ thêm bản hay bỏ",
                t -> Icons.dup(t.dup.text(), 16), () -> (int) e.pendingGroups().stream().filter(ApiGroup::dupPending).count(),
                "Xem", () -> ui.showAudit(2)));
        kinds.add(new Kind("Chờ đẩy lên server", "Tự đẩy lên server hỏi bạn (API đúp, không có trong Excel...). Request đã tới web.",
                t -> Icons.send(t.accent.text(), 16), () -> ui.autoPush.pending().size(), "Đẩy / Bỏ",
                () -> ui.selectTab(ui.autoPushQueue.panel)));
        kinds.add(new Kind("Server: chưa lên server", "API JCrawl có mà round trên server chưa có (chưa được tính)",
                t -> Icons.globe(t.warning.text(), 16), () -> serverCount(Reconcile.State.MISSING), "Mở Server",
                () -> {
                    ui.selectTab(ui.server.panel);
                    ui.server.showSub(4);
                }));
        kinds.add(new Kind("Server: chưa đặt tên", "Item trên server có name trống",
                t -> Icons.edit(t.info.text(), 16), this::unnamed, "Đặt tên",
                () -> {
                    ui.selectTab(ui.server.panel);
                    ui.server.showSub(1);
                }));
        kinds.add(new Kind("Lỗi đang mở", "API đã đánh dấu lỗi, chưa sửa / chưa đóng",
                t -> Icons.error(t.danger.text(), 16), this::openBugs, "Mở Lỗi", () -> ui.selectTab(ui.bugs.panel)));

        JPanel head = new JPanel(new BorderLayout(0, 2));
        head.setOpaque(false);
        JLabel h = new JLabel("Mọi việc đang chờ bạn");
        h.setFont(Theme.current().headingFont);
        head.add(h, BorderLayout.NORTH);
        head.add(Ui.muted("Tập trung toàn bộ việc cần quyết định về một nơi. Bấm nút bên phải mỗi mục để xử lý ngay."), BorderLayout.SOUTH);
        head.setBorder(BorderFactory.createEmptyBorder(Theme.SPACE_4, Theme.SPACE_4, Theme.SPACE_2, Theme.SPACE_4));
        panel.add(head, BorderLayout.NORTH);

        themythofcrawl.ui.kit.Card card = new themythofcrawl.ui.kit.Card();
        card.setPadding(Theme.SPACE_2, Theme.SPACE_3, Theme.SPACE_2, Theme.SPACE_3);
        list.setOpaque(false);
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(Theme.SPACE_2, Theme.SPACE_1, Theme.SPACE_2, Theme.SPACE_3);
        g.anchor = GridBagConstraints.WEST;
        int row = 0;
        for (Kind k : kinds) {
            g.gridy = row++;
            g.gridx = 0;
            g.weightx = 0;
            g.fill = GridBagConstraints.NONE;
            list.add(new JLabel(Icons.themed(k.icon())), g);
            g.gridx = 1;
            JLabel c = new JLabel("0");
            c.setFont(Theme.current().headingFont);
            c.setHorizontalAlignment(JLabel.RIGHT);
            c.setPreferredSize(new java.awt.Dimension(Theme.current().scaled(36), Theme.current().scaled(24)));
            c.setMinimumSize(new java.awt.Dimension(Theme.current().scaled(36), Theme.current().scaled(24)));
            countLabels.add(c);
            list.add(c, g);
            g.gridx = 2;
            g.weightx = 1;
            g.fill = GridBagConstraints.HORIZONTAL;
            JPanel text = new JPanel(new BorderLayout(0, 2));
            text.setOpaque(false);
            JLabel t = new JLabel(k.title());
            t.setFont(Theme.current().boldFont);
            text.add(t, BorderLayout.NORTH);
            text.add(Ui.muted(k.hint()), BorderLayout.SOUTH);
            list.add(text, g);
            g.gridx = 3;
            g.weightx = 0;
            g.fill = GridBagConstraints.NONE;
            JButton b = Ui.secondaryBtn(k.action(), null, k.open());
            buttons.add(b);
            list.add(b, g);
        }
        card.setBody(list);
        JPanel outer = new JPanel(new BorderLayout());
        outer.setOpaque(false);
        outer.setBorder(BorderFactory.createEmptyBorder(0, Theme.SPACE_4, Theme.SPACE_4, Theme.SPACE_4));
        outer.add(card, BorderLayout.NORTH);
        panel.add(MainPanel.scroll(outer), BorderLayout.CENTER);
        recount(true);
    }

    private int serverCount(Reconcile.State s) {
        Reconcile.Result r = ui.tracking.result();
        return r == null ? 0 : r.count(s);
    }

    private int unnamed() {
        int n = 0;
        for (themythofcrawl.server.ServerItem i : ui.tracking.items()) {
            if (i.nameEmpty()) {
                n++;
            }
        }
        return n;
    }

    private int openBugs() {
        int n = 0;
        for (Engine.BugRow r : ui.engine.bugRows()) {
            if (r.bug().status().open()) {
                n++;
            }
        }
        return n;
    }

    List<Kind> kinds() {
        return kinds;
    }

    /** Counts per kind (cached {@link #RECOUNT_MS}). */
    int[] counts() {
        recount(false);
        return counts.clone();
    }

    /** Work that waits on you now (the rail number): everything except "chưa đặt tên" (informational). */
    int total() {
        recount(false);
        int t = 0;
        for (int i = 0; i < counts.length; i++) {
            if (!kinds.get(i).title().equals("Server: chưa đặt tên")) {
                t += counts[i];
            }
        }
        return t;
    }

    void recount(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - countedAt < RECOUNT_MS && counts.length == kinds.size()) {
            return;
        }
        countedAt = now;
        int[] c = new int[kinds.size()];
        for (int i = 0; i < kinds.size(); i++) {
            try {
                c[i] = Math.max(0, kinds.get(i).count().getAsInt());
            } catch (RuntimeException ex) {
                c[i] = 0;
            }
        }
        counts = c;
        Theme th = Theme.current();
        for (int i = 0; i < c.length && i < countLabels.size(); i++) {
            countLabels.get(i).setText(String.valueOf(c[i]));
            countLabels.get(i).setForeground(c[i] > 0 ? th.fg : th.muted);
            buttons.get(i).setEnabled(c[i] > 0 || i >= 4);
        }
    }
}
