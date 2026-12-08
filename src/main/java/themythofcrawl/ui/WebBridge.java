package themythofcrawl.ui;

import themythofcrawl.app.Engine;
import themythofcrawl.app.Logbook;
import themythofcrawl.core.AccessMatrix;
import themythofcrawl.core.ActionEngine;
import themythofcrawl.core.Config;
import themythofcrawl.core.Hierarchy;
import themythofcrawl.core.Json;
import themythofcrawl.core.Jwt;
import themythofcrawl.core.ProxyGate;
import themythofcrawl.core.ProxyInterceptQueue;
import themythofcrawl.core.Text;
import themythofcrawl.excel.TargetEntry;
import themythofcrawl.excel.TargetList;
import themythofcrawl.excel.Xlsx;
import themythofcrawl.export.Reports;
import themythofcrawl.model.ApiGroup;
import themythofcrawl.model.Blob;
import themythofcrawl.model.Branch;
import themythofcrawl.model.BugMark;
import themythofcrawl.model.HeaderRule;
import themythofcrawl.model.Role;
import themythofcrawl.model.RoleResult;
import themythofcrawl.model.RuleMode;
import themythofcrawl.model.Service;
import themythofcrawl.send.SendDispatcher;
import themythofcrawl.server.AutoPush;
import themythofcrawl.server.ElasticPush;
import themythofcrawl.server.Reconcile;
import themythofcrawl.server.ServerItem;
import themythofcrawl.server.TrackingConfig;
import themythofcrawl.web.WebModel;
import themythofcrawl.web.WebNames;
import themythofcrawl.web.WebServer;

import javax.swing.SwingUtilities;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/**
 * V_16.12 WCrawl web UI: full bidirectional bridge between the local 127.0.0.1 browser UI and {@link Engine}.
 * <p>
 * State reads and in-memory mutations run atomically on the EDT (bounded by {@link #WAIT_MS}); blocking HTTP / file
 * operations ({@code composer-send}, {@code server-patch}, {@code excel-load} from disk) execute on the calling
 * {@code JCrawl-web-N} worker thread so the Swing EDT never stalls. Full raw requests, responses, role headers and
 * server credentials are shown unmasked for the owner's local personal workflow.
 */
final class WebBridge implements WebModel {
    static final long WAIT_MS = 3000;
    static final int MAX_ROWS = 3000;
    static final int MAX_TEXT = 32_000;

    private final MainPanel ui;
    private WebServer server;
    private javax.swing.JDialog linkDialog;
    private AccessMatrix matrixCache;
    private long matrixAt;
    private int matrixSize = -1;

    WebBridge(MainPanel ui) {
        this.ui = ui;
    }

    // ------------------------------------------------------------------------------------------------ lifecycle
    /** "Mở WCrawl Web": start the server off-EDT, copy URL, launch system browser, and show URL dialog in Burp. */
    void open() {
        Thread t = new Thread(() -> {
            String url;
            try {
                url = ensureStarted();
            } catch (Exception e) {
                SwingUtilities.invokeLater(() -> ui.flash("Không mở được bản web: " + e.getMessage()));
                return;
            }
            boolean opened = launchBrowser(url);
            final boolean ok = opened;
            SwingUtilities.invokeLater(() -> {
                Ui.copyToClipboard(url);
                ui.syncStatusBar();
                ui.engine.log("WCrawl Web đang chạy tại 127.0.0.1:" + port()
                        + (ok ? " (đã mở trình duyệt & chép link)" : " (đã chép link, dán vào trình duyệt)"), null);
                ui.flash(ok ? "Đã mở WCrawl Web & chép sẵn link vào clipboard"
                        : "Đã bật WCrawl Web & chép link vào clipboard");
                if (!java.awt.GraphicsEnvironment.isHeadless()) {
                    showUrlDialog(url, ok);
                }
            });
        }, "JCrawl-web-open");
        t.setDaemon(true);
        t.start();
    }

    static boolean launchBrowser(String url) {
        if (url == null || !url.startsWith("http://127.0.0.1:")) {
            return false;
        }
        try {
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                return true;
            }
        } catch (Exception ignored) {
            // Fall through to OS launcher (Burp's bundled JRE often restricts Desktop.browse)
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        List<String> cmd;
        if (os.contains("win")) {
            cmd = List.of("rundll32", "url.dll,FileProtocolHandler", url);
        } else if (os.contains("mac")) {
            cmd = List.of("open", url);
        } else {
            cmd = List.of("xdg-open", url);
        }
        try {
            new ProcessBuilder(cmd).redirectErrorStream(true).start();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void showUrlDialog(String url, boolean browserLaunched) {
        if (linkDialog != null && linkDialog.isDisplayable()) {
            linkDialog.dispose();
        }
        java.awt.Window owner = Ui.ownerWindow(SwingUtilities.getWindowAncestor(ui.root()));
        javax.swing.JDialog dlg = new javax.swing.JDialog(owner, "WCrawl Web (127.0.0.1)",
                java.awt.Dialog.ModalityType.MODELESS);
        dlg.setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);
        dlg.setLayout(new java.awt.BorderLayout(0, themythofcrawl.ui.theme.Theme.SPACE_2));

        String sub = browserLaunched
                ? "Trình duyệt đã được gọi mở link bên dưới (và đã chép sẵn vào clipboard)."
                : "Hãy dán link bên dưới vào Chrome / Edge / Firefox trên máy này (đã chép sẵn vào clipboard).";
        dlg.add(Ui.dialogHeader("Mở WCrawl Web", sub), java.awt.BorderLayout.NORTH);

        javax.swing.JTextField field = new javax.swing.JTextField(url);
        field.setEditable(false);
        field.setFont(themythofcrawl.ui.theme.Theme.current().monoFont);
        field.setColumns(52);
        field.selectAll();

        javax.swing.JPanel center = new javax.swing.JPanel(new java.awt.BorderLayout(0, themythofcrawl.ui.theme.Theme.SPACE_2));
        center.setOpaque(false);
        center.setBorder(javax.swing.BorderFactory.createEmptyBorder(
                themythofcrawl.ui.theme.Theme.SPACE_1, themythofcrawl.ui.theme.Theme.SPACE_3,
                themythofcrawl.ui.theme.Theme.SPACE_1, themythofcrawl.ui.theme.Theme.SPACE_3));
        center.add(field, java.awt.BorderLayout.CENTER);
        center.add(Ui.muted("Mẹo: giữ nguyên tab đang chạy — link chứa khóa phiên riêng chỉ dùng cục bộ trên 127.0.0.1."),
                java.awt.BorderLayout.SOUTH);
        dlg.add(center, java.awt.BorderLayout.CENTER);

        javax.swing.JButton copyBtn = Ui.solidPrimary("Chép link & Đóng", t -> Icons.copy(t.accent.onSolid()), () -> {
            Ui.copyToClipboard(url);
            ui.flash("Đã chép link WCrawl Web");
            dlg.dispose();
        });
        javax.swing.JButton openBtn = Ui.secondaryBtn("Mở trình duyệt", t -> Icons.globe(t.fg), () -> {
            Thread bt = new Thread(() -> launchBrowser(url), "JCrawl-web-browse");
            bt.setDaemon(true);
            bt.start();
        });
        javax.swing.JButton closeBtn = Ui.secondaryBtn("Đóng", null, dlg::dispose);
        javax.swing.JPanel footer = new javax.swing.JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 8, 8));
        footer.setOpaque(false);
        footer.add(closeBtn);
        footer.add(openBtn);
        footer.add(copyBtn);
        dlg.add(footer, java.awt.BorderLayout.SOUTH);

        dlg.getRootPane().setDefaultButton(copyBtn);
        dlg.pack();
        dlg.setLocationRelativeTo(owner);
        linkDialog = dlg;
        dlg.setVisible(true);
        field.requestFocusInWindow();
        field.selectAll();
    }

    synchronized String ensureStarted() throws java.io.IOException {
        if (server == null) {
            server = new WebServer(this);
        }
        server.start();
        return server.url();
    }

    synchronized int port() {
        return server == null ? 0 : server.port();
    }

    synchronized void stop() {
        if (linkDialog != null) {
            javax.swing.JDialog d = linkDialog;
            linkDialog = null;
            Ui.onEdt(d::dispose);
        }
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    // ------------------------------------------------------------------------------------------------ WebModel
    @Override
    public Object read(String what, Map<String, String> q) throws Exception {
        return onEdt(() -> switch (what) {
            case "summary" -> summary();
            case "apis" -> apis();
            case "api" -> api(intOf(q.get("id")));
            case "branches" -> branches();
            case "matrix" -> matrix();
            case "bugs" -> bugs();
            case "roles" -> roles();
            case "inbox" -> inbox();
            case "excel" -> excel();
            case "server" -> server();
            case "log" -> log();
            case "settings" -> settings();
            default -> null;
        });
    }

    @Override
    public Map<String, Object> act(String what, Map<String, Object> body) throws Exception {
        // Blocking network / file actions run off the EDT on the JCrawl-web-N worker thread.
        if ("composer-send".equals(what)) {
            return composerSend(body);
        }
        if ("server-patch".equals(what)) {
            return serverPatch(body);
        }
        if ("excel-load".equals(what) && !Text.blank(Json.str(body, "filePath", ""))) {
            return excelLoadFile(body);
        }
        return onEdt(() -> switch (what) {
            case "capture" -> capture(Json.bool(body, "on", false));
            case "auto-send" -> autoSend(Json.bool(body, "on", false));
            case "crawl-account" -> crawlAccount(Json.str(body, "role", ""));
            case "queue-cancel" -> queueCancel();
            case "gate-toggle" -> gateToggle(Json.bool(body, "on", false));
            case "gate-save" -> gateSave(body);
            case "held" -> held(body);
            case "push" -> push(Json.list(body, "ids"), Json.bool(body, "yes", false), Json.bool(body, "remember", false));
            case "branch-select" -> branchSelect(Json.str(body, "name", ""));
            case "branch-create" -> branchCreate(Json.str(body, "name", ""), Json.bool(body, "select", true));
            case "branch-rename" -> branchRename(body);
            case "branch-delete" -> branchDelete(Json.str(body, "path", ""), Json.bool(body, "deleteApis", false));
            case "api-act" -> apiAct(body);
            case "composer-save" -> composerSave(body);
            case "bug-save" -> bugSave(body);
            case "bug-delete" -> bugDelete((int) Json.num(body, "id", -1), Json.str(body, "bugId", ""));
            case "role-save" -> roleSave(body);
            case "role-toggle" -> roleToggle((int) Json.num(body, "index", -1), Json.bool(body, "enabled", true));
            case "role-delete" -> roleDelete((int) Json.num(body, "index", -1));
            case "excel-load" -> excelLoadTsv(body);
            case "server-config" -> serverConfig(body);
            case "server-fetch" -> serverFetch();
            case "config-save" -> configSave(body);
            default -> null;
        });
    }

    static <T> T onEdt(Callable<T> c) throws Exception {
        if (SwingUtilities.isEventDispatchThread()) {
            return c.call();
        }
        FutureTask<T> f = new FutureTask<>(c);
        SwingUtilities.invokeLater(f);
        try {
            return f.get(WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            f.cancel(false);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause instanceof Exception x ? x : e;
        }
    }

    // ------------------------------------------------------------------------------------------------ reads
    private Map<String, Object> summary() {
        Engine e = ui.engine;
        Config c = e.config();
        List<ApiGroup> gs = e.groups();
        AccessMatrix m = matrixOf(gs);
        int risk = 0;
        int bad = 0;
        for (AccessMatrix.Finding f : m.findings()) {
            if (f.verdict() == AccessMatrix.Verdict.VIOLATION) {
                bad++;
            } else {
                risk++;
            }
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("version", Diagnostics.VERSION);
        o.put("capture", c.captureEnabled);
        o.put("autoSend", c.autoSend);
        o.put("quietSend", c.quietSend);
        o.put("branch", e.activeBranch().name());
        List<String> branchNames = new ArrayList<>();
        for (Branch b : e.branches()) {
            branchNames.add(b.name());
        }
        o.put("branchesList", branchNames);
        String acc = e.crawlRoleOverride();
        o.put("account", Text.blank(acc) ? "tự nhận" : acc);
        o.put("accountRaw", Text.nz(acc));
        List<String> roleNames = new ArrayList<>();
        for (Role r : e.roles().all()) {
            roleNames.add(r.name());
        }
        o.put("rolesList", roleNames);
        o.put("held", e.proxyQueue().pendingCount());
        o.put("heldWait", c.heldWaitMinutes);

        SendDispatcher.Snapshot q = e.queue();
        Map<String, Object> qm = new LinkedHashMap<>();
        qm.put("queued", q.queued());
        qm.put("inFlight", q.inFlight());
        qm.put("total", q.queued() + q.inFlight());
        qm.put("waitSec", Math.round(q.waitSeconds() * 10) / 10.0);
        o.put("queue", qm);

        ProxyGate.Settings gate = e.proxyGate();
        Map<String, Object> gm = new LinkedHashMap<>();
        gm.put("active", e.isAnyActionControlActive());
        gm.put("on", gate.on());
        gm.put("scope", gate.scope().name());
        gm.put("host", gate.host());
        gm.put("path", gate.path());
        gm.put("branch", gate.branch());
        gm.put("methods", new ArrayList<>(gate.methods()));
        gm.put("effect", gate.effect().name());
        gm.put("sentence", gate.sentence());
        o.put("gate", gm);

        Map<String, Object> n = new LinkedHashMap<>();
        n.put("apis", gs.size());
        n.put("branches", e.branches().size());
        n.put("risk", risk);
        n.put("bad", bad);
        n.put("bugs", openBugs());
        n.put("roles", e.roles().count());
        n.put("enabledRoles", e.roles().enabledCount());
        n.put("inbox", inboxTotal());
        n.put("newApis", (int) e.pendingGroups().stream().filter(g -> !g.dupPending()).count());
        n.put("dupWaiting", (int) e.pendingGroups().stream().filter(ApiGroup::dupPending).count());
        n.put("hidden", e.hiddenGroups().size());
        n.put("tested", (int) gs.stream().filter(g -> g.results().stream().anyMatch(r -> !r.original() && r.status() != null)).count());
        o.put("counts", n);

        TargetList t = e.targets();
        Map<String, Object> ex = new LinkedHashMap<>();
        ex.put("loaded", t != null && t.size() > 0);
        ex.put("source", t == null ? "" : Text.nz(t.source()));
        ex.put("rows", t == null ? 0 : t.size());
        int covered = 0;
        if (t != null) {
            for (List<ApiGroup> l : Reports.coverage(t, gs).values()) {
                if (!l.isEmpty()) {
                    covered++;
                }
            }
        }
        ex.put("covered", covered);
        o.put("excel", ex);

        Map<String, Object> sv = new LinkedHashMap<>();
        sv.put("ready", ui.tracking.ready());
        sv.put("round", ui.tracking.config().round());
        sv.put("line", ui.tracking.statusLine());
        Reconcile.Result r = ui.tracking.result();
        sv.put("synced", r == null ? 0 : r.count(Reconcile.State.SYNCED));
        sv.put("mismatch", r == null ? 0 : r.count(Reconcile.State.MISMATCH));
        sv.put("missing", r == null ? 0 : r.count(Reconcile.State.MISSING));
        sv.put("items", ui.tracking.items().size());
        o.put("server", sv);
        o.put("autoPush", ui.autoPush.statusLine());
        o.put("pushWaiting", ui.autoPush.pending().size());
        o.put("workspace", e.workspaceName());
        return o;
    }

    private List<Object> apis() {
        List<ApiGroup> gs = ui.engine.groups();
        AccessMatrix m = matrixOf(gs);
        Map<Integer, AccessMatrix.Row> byGid = new LinkedHashMap<>();
        for (AccessMatrix.Row r : m.rows()) {
            byGid.put(r.group().gid(), r);
        }
        List<Object> out = new ArrayList<>();
        for (ApiGroup g : gs) {
            if (out.size() >= MAX_ROWS) {
                break;
            }
            Map<String, Object> a = apiRow(g, false);
            AccessMatrix.Row row = byGid.get(g.gid());
            List<Object> cells = new ArrayList<>();
            boolean risk = false;
            for (String role : m.roles()) {
                AccessMatrix.Cell c = row == null ? null : row.cells().get(role);
                cells.add(cell(role, c));
                risk |= c != null && c.verdict().finding;
            }
            a.put("cells", cells);
            a.put("risk", risk);
            out.add(a);
        }
        for (ApiGroup g : ui.engine.hiddenGroups()) {
            if (out.size() >= MAX_ROWS) {
                break;
            }
            Map<String, Object> a = apiRow(g, true);
            List<Object> cells = new ArrayList<>();
            for (String role : m.roles()) {
                cells.add(cell(role, null));
            }
            a.put("cells", cells);
            a.put("risk", false);
            out.add(a);
        }
        return out;
    }

    private Map<String, Object> apiRow(ApiGroup g, boolean hidden) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("id", g.gid());
        a.put("method", g.method());
        a.put("path", Text.nz(g.path()));
        a.put("host", g.host());
        a.put("branch", g.branch());
        a.put("status", g.origStatus());
        a.put("len", g.origLength());
        a.put("isNew", g.pending() && !g.dupPending());
        a.put("dup", g.dupPending());
        a.put("dupNo", g.dupNo());
        a.put("hidden", hidden);
        a.put("edited", g.originalEdited());
        a.put("excel", g.target() == null ? "" : "Dòng " + g.target().rowNo());
        Reconcile.GroupState st = TrackingService.stateOf(g.gid());
        a.put("server", WebNames.server(st == null ? null : st.state().name()).toMap());
        a.put("bugs", g.openBugCount());
        a.put("created", g.created());
        return a;
    }

    private static Map<String, Object> cell(String role, AccessMatrix.Cell c) {
        Map<String, Object> m = WebNames.verdict(c == null ? null : c.verdict()).toMap();
        m.put("role", role);
        m.put("status", c == null ? null : c.status());
        m.put("hint", c == null ? "" : c.verdict().explain);
        return m;
    }

    private Map<String, Object> api(int gid) {
        ApiGroup g = findGroup(gid);
        if (g == null) {
            return null;
        }
        boolean isHidden = ui.engine.group(gid) == null;
        Map<String, Object> a = apiRow(g, isHidden);
        a.put("url", Text.nz(g.url()));
        a.put("source", g.source());
        a.put("port", g.service() == null ? 443 : g.service().port());
        a.put("secure", g.service() == null || g.service().secure());
        AccessMatrix m = AccessMatrix.build(ui.engine, List.of(g));
        AccessMatrix.Row row = m.rows().isEmpty() ? null : m.rows().get(0);
        List<Object> tests = new ArrayList<>();
        for (RoleResult r : g.results()) {
            AccessMatrix.Cell c = row == null ? null : row.cells().get(r.roleName());
            Map<String, Object> t = cell(r.original() ? Role.ORIGINAL_LABEL : r.roleName(), c);
            t.put("roleKey", r.original() ? "" : r.roleName());
            t.put("status", r.status());
            t.put("len", r.length());
            t.put("state", String.valueOf(r.state()));
            t.put("error", Text.nz(r.error()));
            t.put("crawl", r.original());
            t.put("request", text(ui.engine.shownRequestOf(g, r)));
            t.put("response", text(ui.engine.responseOf(g, r)));
            tests.add(t);
        }
        a.put("tests", tests);
        a.put("request", text(Blob.bytesOf(g.origRequest())));
        a.put("response", text(Blob.bytesOf(g.origResponse())));
        List<Object> bugs = new ArrayList<>();
        for (BugMark b : g.bugs()) {
            bugs.add(bug(g, b));
        }
        a.put("bugList", bugs);
        List<Object> log = new ArrayList<>();
        for (Logbook.Line l : ui.engine.logbook().of(gid)) {
            log.add(Map.of("time", Text.nz(l.time()), "text", Text.nz(l.text())));
        }
        a.put("log", log);
        return a;
    }

    private ApiGroup findGroup(int gid) {
        ApiGroup g = ui.engine.group(gid);
        if (g != null) {
            return g;
        }
        for (ApiGroup h : ui.engine.hiddenGroups()) {
            if (h.gid() == gid) {
                return h;
            }
        }
        return null;
    }

    /** Full raw HTTP as text (unmasked for local personal use), bounded to {@link #MAX_TEXT}. */
    static String text(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return "";
        }
        String s = new String(raw, 0, Math.min(raw.length, MAX_TEXT), StandardCharsets.UTF_8);
        return raw.length > MAX_TEXT ? s + "\n\n[... cắt bớt sau " + MAX_TEXT + " byte]" : s;
    }

    private Map<String, Object> branches() {
        Map<String, Object> o = new LinkedHashMap<>();
        Map<String, int[]> counts = new LinkedHashMap<>();
        List<ApiGroup> allGroups = ui.engine.groups();
        for (ApiGroup g : allGroups) {
            int[] c = counts.computeIfAbsent(Text.nz(g.branch()), k -> new int[3]);
            c[0]++;
            if (g.openBugCount() > 0) {
                c[1]++;
            }
            if (g.pending()) {
                c[2]++;
            }
        }
        List<Object> list = new ArrayList<>();
        String active = ui.engine.activeBranch().name();
        for (Branch b : ui.engine.branches()) {
            int[] c = counts.getOrDefault(b.name(), new int[3]);
            List<String> parts = Hierarchy.split(b.name());
            int subApis = ui.engine.groupsUnder(b.name()).size();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id());
            m.put("name", b.name());
            m.put("depth", Math.max(0, parts.size() - 1));
            m.put("leaf", parts.isEmpty() ? b.name() : parts.get(parts.size() - 1));
            m.put("parent", parts.size() <= 1 ? "" : Hierarchy.join(parts.subList(0, parts.size() - 1)));
            m.put("created", b.created());
            m.put("apis", c[0]);
            m.put("totalApis", subApis);
            m.put("bugs", c[1]);
            m.put("waiting", c[2]);
            m.put("active", b.name().equals(active));
            list.add(m);
        }
        o.put("active", active);
        o.put("list", list);
        return o;
    }

    private Map<String, Object> matrix() {
        AccessMatrix m = matrixOf(ui.engine.groups());
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("roles", m.roles());
        o.put("crawled", new ArrayList<>(m.crawledRoles()));
        List<Object> rows = new ArrayList<>();
        for (AccessMatrix.Row r : m.rows()) {
            if (rows.size() >= MAX_ROWS) {
                break;
            }
            ApiGroup g = r.group();
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", g.gid());
            a.put("method", g.method());
            a.put("path", Text.stripQuery(g.path()));
            a.put("branch", g.branch());
            List<Object> cells = new ArrayList<>();
            for (String role : m.roles()) {
                cells.add(cell(role, r.cells().get(role)));
            }
            a.put("cells", cells);
            a.put("risk", r.hasFinding());
            rows.add(a);
        }
        o.put("rows", rows);
        List<Object> fs = new ArrayList<>();
        for (AccessMatrix.Finding f : m.findings()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", f.gid());
            a.put("case", f.testCaseId());
            a.put("method", f.method());
            a.put("path", Text.stripQuery(f.path()));
            a.put("branch", f.branch());
            a.put("role", f.role());
            a.put("status", f.status());
            a.put("similar", Math.round(f.similarity() * 100));
            a.put("verdict", WebNames.verdict(f.verdict()).toMap());
            a.put("evidence", f.evidence());
            fs.add(a);
        }
        o.put("findings", fs);
        return o;
    }

    private Map<String, Object> bugs() {
        Map<String, Object> o = new LinkedHashMap<>();
        List<Object> list = new ArrayList<>();
        int open = 0;
        for (Engine.BugRow r : ui.engine.bugRows()) {
            list.add(bug(r.group(), r.bug()));
            if (r.bug().status().open()) {
                open++;
            }
        }
        o.put("open", open);
        o.put("list", list);
        List<Object> types = new ArrayList<>();
        for (BugMark.Type t : BugMark.Type.values()) {
            types.add(Map.of("key", t.name(), "label", t.label, "code", t.code, "explain", t.explain));
        }
        List<Object> sevs = new ArrayList<>();
        for (BugMark.Severity s : BugMark.Severity.values()) {
            sevs.add(Map.of("key", s.name(), "label", s.label));
        }
        List<Object> statuses = new ArrayList<>();
        for (BugMark.Status st : BugMark.Status.values()) {
            statuses.add(Map.of("key", st.name(), "label", st.label, "open", st.open()));
        }
        o.put("types", types);
        o.put("severities", sevs);
        o.put("statuses", statuses);
        return o;
    }

    private static Map<String, Object> bug(ApiGroup g, BugMark b) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("bugId", b.id());
        a.put("id", g.gid());
        a.put("method", g.method());
        a.put("path", Text.stripQuery(g.path()));
        a.put("branch", g.branch());
        a.put("type", b.type().label);
        a.put("typeKey", b.type().name());
        a.put("code", b.type().code);
        a.put("severity", b.severity().label);
        a.put("sevKey", b.severity().name().toLowerCase(Locale.ROOT));
        a.put("sevName", b.severity().name());
        a.put("status", b.status().label);
        a.put("statusKey", b.status().name());
        a.put("open", b.status().open());
        a.put("role", Text.nz(b.role()));
        a.put("note", Text.nz(b.note()));
        a.put("by", Text.nz(b.by()));
        a.put("at", b.atMs());
        return a;
    }

    private Map<String, Object> roles() {
        Map<String, Object> o = new LinkedHashMap<>();
        List<Object> list = new ArrayList<>();
        int i = 0;
        for (Role r : ui.engine.roles().all()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("index", i++);
            a.put("name", r.name());
            a.put("enabled", r.enabled());
            a.put("tier", r.tier().label);
            a.put("tierKey", r.tier().name());
            a.put("badge", r.tier().badge);
            List<Object> headers = new ArrayList<>();
            StringBuilder rawTokens = new StringBuilder();
            for (HeaderRule h : r.rules()) {
                headers.add(Map.of("name", Text.nz(h.name()), "value", Text.nz(h.value()), "mode", h.mode().name()));
                rawTokens.append(h.value()).append('\n');
            }
            a.put("headers", headers);
            a.put("noAuth", r.strippedAuth());
            String jwt = Jwt.preview(rawTokens.toString());
            a.put("jwt", jwt.startsWith("No JWT") ? "" : jwt);
            list.add(a);
        }
        o.put("list", list);
        String acc = ui.engine.crawlRoleOverride();
        o.put("account", Text.blank(acc) ? "" : acc);
        List<Object> tiers = new ArrayList<>();
        for (Role.Tier t : Role.Tier.values()) {
            tiers.add(Map.of("key", t.name(), "badge", t.badge, "label", t.label));
        }
        List<Object> modes = new ArrayList<>();
        for (RuleMode m : RuleMode.values()) {
            modes.add(Map.of("key", m.name(), "label", m.name()));
        }
        o.put("tiers", tiers);
        o.put("modes", modes);
        return o;
    }

    private Map<String, Object> inbox() {
        Engine e = ui.engine;
        Map<String, Object> o = new LinkedHashMap<>();
        List<Object> held = new ArrayList<>();
        for (ProxyInterceptQueue.PendingRequest pr : e.proxyQueue().pending()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", pr.id());
            a.put("method", pr.method());
            a.put("path", Text.nz(pr.path()));
            a.put("host", pr.service() == null ? "" : pr.service().host());
            a.put("branch", Text.nz(pr.branchName()));
            a.put("reason", Text.nz(pr.reason()));
            a.put("time", Text.nz(pr.timeHms()));
            a.put("timedOut", pr.timedOut());
            a.put("request", text(pr.originalRequest()));
            held.add(a);
        }
        o.put("held", held);
        List<Object> push = new ArrayList<>();
        for (AutoPushService.Pending p : ui.autoPush.pending()) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", p.id());
            a.put("method", p.method());
            a.put("path", Text.nz(p.path()));
            a.put("status", p.status());
            a.put("reason", Text.nz(p.reason()));
            a.put("at", p.atMs());
            push.add(a);
        }
        o.put("push", push);
        List<Object> waiting = new ArrayList<>();
        for (ApiGroup g : e.pendingGroups()) {
            Map<String, Object> a = apiRow(g, false);
            waiting.add(a);
        }
        o.put("waiting", waiting);
        Map<String, Object> n = new LinkedHashMap<>();
        Reconcile.Result r = ui.tracking.result();
        n.put("missing", r == null ? 0 : r.count(Reconcile.State.MISSING));
        int unnamed = 0;
        for (ServerItem it : ui.tracking.items()) {
            if (it.nameEmpty()) {
                unnamed++;
            }
        }
        n.put("unnamed", unnamed);
        n.put("bugs", openBugs());
        o.put("counts", n);
        o.put("heldWait", e.config().heldWaitMinutes);
        return o;
    }

    private Map<String, Object> excel() {
        TargetList t = ui.engine.targets();
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("loaded", t != null && t.size() > 0);
        o.put("source", t == null ? "" : Text.nz(t.source()));
        o.put("sheet", t == null ? "" : Text.nz(t.sheet()));
        o.put("file", t == null ? "" : Text.nz(t.file()));
        List<Object> rows = new ArrayList<>();
        int covered = 0;
        if (t != null) {
            for (Map.Entry<TargetEntry, List<ApiGroup>> en : Reports.coverage(t, ui.engine.groups()).entrySet()) {
                TargetEntry te = en.getKey();
                List<ApiGroup> found = en.getValue();
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("row", te.rowNo());
                a.put("stt", te.sttText());
                a.put("method", te.methodLabel());
                a.put("path", Text.nz(te.path()));
                a.put("position", Text.nz(te.position()));
                List<Object> ids = new ArrayList<>();
                List<String> branches = new ArrayList<>();
                for (ApiGroup g : found) {
                    ids.add(g.gid());
                    if (!branches.contains(g.branch())) {
                        branches.add(g.branch());
                    }
                }
                a.put("apis", ids);
                a.put("branches", String.join(", ", branches));
                a.put("found", !found.isEmpty());
                if (!found.isEmpty()) {
                    covered++;
                }
                rows.add(a);
            }
        }
        o.put("rows", rows);
        o.put("covered", covered);
        int extra = 0;
        for (ApiGroup g : ui.engine.groups()) {
            if (g.target() == null) {
                extra++;
            }
        }
        o.put("notInExcel", extra);
        return o;
    }

    private Map<String, Object> server() {
        TrackingService tr = ui.tracking;
        TrackingConfig cfg = tr.config();
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("ready", tr.ready());
        o.put("round", cfg == null ? "" : Text.nz(cfg.round()));
        o.put("address", cfg == null ? "" : Text.nz(cfg.baseUrl()));
        o.put("myUser", cfg == null ? "" : Text.nz(cfg.myServerUser()));
        o.put("refreshMin", cfg == null ? 0 : cfg.refreshMinutes());
        o.put("proxy", cfg == null ? "" : Text.nz(cfg.proxy()));
        o.put("protect", cfg != null && cfg.protectRound());
        o.put("token", Text.nz(tr.tokens.get()));
        o.put("status", Text.nz(tr.status()));
        o.put("error", tr.error());
        o.put("line", tr.statusLine());
        o.put("fetchedAt", tr.fetchedAt());
        Reconcile.Result r = tr.result();
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("synced", r == null ? 0 : r.count(Reconcile.State.SYNCED));
        n.put("mismatch", r == null ? 0 : r.count(Reconcile.State.MISMATCH));
        n.put("missing", r == null ? 0 : r.count(Reconcile.State.MISSING));
        n.put("serverOnly", r == null ? 0 : r.serverOnly().size());
        o.put("counts", n);
        o.put("statusCounts", new LinkedHashMap<>(tr.statusCounts()));
        List<Object> items = new ArrayList<>();
        for (ServerItem it : tr.items()) {
            if (items.size() >= MAX_ROWS) {
                break;
            }
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("id", Text.nz(it.id()));
            a.put("method", Text.nz(it.method()));
            a.put("path", Text.nz(it.path()));
            a.put("host", Text.nz(it.host()));
            a.put("name", Text.nz(it.name()));
            a.put("note", Text.nz(it.note()));
            a.put("status", Text.nz(it.status()));
            a.put("code", it.statusCode());
            a.put("user", Text.nz(it.user()));
            a.put("owner", Text.nz(it.owner()));
            a.put("vuln", it.vulnerable());
            a.put("es", it.esCount());
            a.put("time", Text.nz(it.time()));
            Reconcile.Link link = r == null ? null : r.linkOf(it);
            a.put("api", link == null ? null : link.gid());
            items.add(a);
        }
        o.put("items", items);
        List<Object> missing = new ArrayList<>();
        if (r != null) {
            for (ApiGroup g : ui.engine.groups()) {
                Reconcile.GroupState gs = r.of(g.gid());
                if (gs != null && gs.state() != Reconcile.State.SYNCED) {
                    Map<String, Object> a = apiRow(g, false);
                    a.put("note", Text.nz(gs.note()));
                    missing.add(a);
                }
            }
        }
        o.put("todo", missing);
        o.put("autoPush", ui.autoPush.statusLine());
        o.put("autoPushCfg", ui.autoPush.settings().toMap());
        ElasticPush.Config ec = ui.autoPush.elastic();
        Map<String, Object> em = new LinkedHashMap<>();
        em.put("protocol", ec.protocol());
        em.put("host", ec.host());
        em.put("port", ec.port());
        em.put("auth", ec.auth());
        em.put("username", ec.username());
        em.put("apiKeyId", ec.apiKeyId());
        em.put("proxy", ec.proxy());
        em.put("secret", Text.nz(ui.autoPush.secret.get()));
        o.put("elasticCfg", em);
        return o;
    }

    private List<Object> log() {
        List<Logbook.Line> lines = ui.engine.logbook().system();
        List<Object> out = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 0 && out.size() < 500; i--) {
            Logbook.Line l = lines.get(i);
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("time", Text.nz(l.time()));
            a.put("text", Text.nz(l.text()));
            a.put("api", l.gid());
            out.add(a);
        }
        return out;
    }

    private Map<String, Object> settings() {
        Config c = ui.engine.config();
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("config", c.toMap());
        List<Object> profiles = new ArrayList<>();
        for (Config.SendProfile p : Config.SendProfile.values()) {
            profiles.add(Map.of("key", p.name(), "label", p.label, "delayMs", p.delayMs, "jitterPct", p.jitterPct, "concurrency", p.concurrency));
        }
        List<Object> queryModes = new ArrayList<>();
        for (Config.QueryModeOption q : Config.QueryModeOption.values()) {
            queryModes.add(Map.of("key", q.name(), "label", q.label));
        }
        List<Object> copyFallbacks = new ArrayList<>();
        for (Config.CopyFallback f : Config.CopyFallback.values()) {
            copyFallbacks.add(Map.of("key", f.name(), "label", f.label));
        }
        List<Object> refreshPolicies = new ArrayList<>();
        for (Config.RefreshPolicy rp : Config.RefreshPolicy.values()) {
            refreshPolicies.add(Map.of("key", rp.name(), "label", rp.label));
        }
        o.put("sendProfiles", profiles);
        o.put("queryModes", queryModes);
        o.put("copyFallbacks", copyFallbacks);
        o.put("refreshPolicies", refreshPolicies);
        List<Object> actionModes = new ArrayList<>();
        for (ActionEngine.ActionMode a : ActionEngine.ActionMode.values()) {
            actionModes.add(Map.of("key", a.name(), "label", a.label));
        }
        List<Object> lock2xx = new ArrayList<>();
        for (ActionEngine.Lock2xxStrategy l : ActionEngine.Lock2xxStrategy.values()) {
            lock2xx.add(Map.of("key", l.name(), "label", l.label));
        }
        o.put("actionModes", actionModes);
        o.put("lock2xx", lock2xx);
        o.put("workspaceName", ui.engine.workspaceName());
        o.put("workspacePath", ui.engine.workspaceLocation());
        return o;
    }

    // ------------------------------------------------------------------------------------------------ actions
    private Map<String, Object> capture(boolean on) {
        ui.update(x -> x.captureEnabled = on);
        ui.shellChanged();
        ui.engine.log("WCrawl Web: " + (on ? "bật" : "tắt") + " Ghi API", null);
        return result(true, on ? "Đã bật Ghi API" : "Đã tắt Ghi API");
    }

    private Map<String, Object> autoSend(boolean on) {
        ui.update(x -> x.autoSend = on);
        int queued = on ? ui.engine.sendAllUnsent() : 0;
        ui.shellChanged();
        ui.engine.log("WCrawl Web: " + (on ? "bật Tự gửi theo vai trò" : "chỉ ghi API, tắt Tự gửi"), null);
        return result(true, on ? ("Đã bật Tự gửi" + (queued > 0 ? " (xếp hàng " + queued + " request)" : "")) : "Đã tắt Tự gửi");
    }

    private Map<String, Object> crawlAccount(String role) {
        String clean = Text.blank(role) ? null : role.trim();
        ui.engine.setCrawlRoleOverride(clean);
        matrixCache = null;
        ui.syncHeader();
        ui.shellChanged();
        return result(true, clean == null ? "Tài khoản crawl: Tự nhận diện" : "Tài khoản crawl: " + clean);
    }

    private Map<String, Object> queueCancel() {
        int n = ui.engine.cancelPending("Đã hủy từ WCrawl Web");
        ui.syncHeader();
        ui.shellChanged();
        return result(true, n > 0 ? "Đã hủy " + n + " request đang chờ gửi" : "Hàng đợi gửi đang trống");
    }

    private Map<String, Object> gateToggle(boolean on) {
        if (on) {
            ui.engine.setProxyGate(ui.engine.proxyGate().withOn(true));
        } else {
            ui.engine.toggleQuickActionFromHeader(false);
        }
        ui.syncHeader();
        ui.settings.load();
        ui.shellChanged();
        return result(true, on ? "Đã bật Cổng chặn: " + ui.engine.proxyGate().sentence() : "Đã tắt Cổng chặn");
    }

    private Map<String, Object> gateSave(Map<String, Object> body) {
        boolean on = Json.bool(body, "on", true);
        ProxyGate.Scope scope = enumOf(ProxyGate.Scope.class, Json.str(body, "scope", ""), ProxyGate.Scope.ALL_HOSTS);
        ProxyGate.Effect effect = enumOf(ProxyGate.Effect.class, Json.str(body, "effect", ""), ProxyGate.Effect.ASK);
        String host = Json.str(body, "host", "");
        String path = Json.str(body, "path", "");
        String branch = Json.str(body, "branch", "");
        Set<String> methods = new LinkedHashSet<>();
        for (Object m : Json.list(body, "methods")) {
            if (m != null && !String.valueOf(m).isBlank()) {
                methods.add(String.valueOf(m).trim().toUpperCase(Locale.ROOT));
            }
        }
        ProxyGate.Settings s = new ProxyGate.Settings(on, scope, host, path, branch, methods, effect);
        String problem = on ? s.problem() : null;
        if (problem != null) {
            return result(false, problem);
        }
        ui.engine.setProxyGate(s);
        ui.syncHeader();
        ui.settings.load();
        ui.shellChanged();
        return result(true, s.sentence());
    }

    private Map<String, Object> held(Map<String, Object> body) {
        String what = Json.str(body, "do", "");
        ProxyInterceptQueue.ResolutionKind kind = WebNames.HELD_ACTIONS.get(what);
        if (kind == null) {
            return result(false, "Không rõ thao tác");
        }
        if (Json.bool(body, "all", false)) {
            List<ProxyInterceptQueue.PendingRequest> all = new ArrayList<>(ui.engine.proxyQueue().pending());
            if (all.isEmpty()) {
                return result(false, "Không có request nào đang chặn");
            }
            int done = 0;
            for (ProxyInterceptQueue.PendingRequest pr : all) {
                ui.engine.releaseHeld(pr, kind, pr.originalRequest());
                done++;
            }
            ui.syncHeader();
            ui.shellChanged();
            return result(true, WebNames.held(kind) + " " + done + " request");
        }
        long id = (long) Json.num(body, "id", -1);
        ProxyInterceptQueue.PendingRequest pr = ui.engine.proxyQueue().find(id);
        if (pr == null) {
            return result(false, "Request #" + id + " không còn trong hàng chờ");
        }
        String edited = body.containsKey("request") ? Json.str(body, "request", "") : null;
        byte[] payload = (edited != null && !edited.isBlank())
                ? ProxyInterceptDialog.normalizeRawHttpRequest(edited)
                : pr.originalRequest();
        Engine.HeldRelease r = ui.engine.releaseHeld(pr, kind, payload);
        ui.syncHeader();
        ui.shellChanged();
        ui.engine.log("WCrawl Web: " + WebNames.held(kind) + " #" + id + " " + pr.method() + " " + Text.shortPath(pr.path(), 60), null);
        return result(r == Engine.HeldRelease.RELEASED || r == Engine.HeldRelease.SENT_LATE || r == Engine.HeldRelease.KEPT_ON_TREE,
                r == Engine.HeldRelease.RELEASED ? WebNames.held(kind) + ": #" + id : Engine.releaseNote(r, kind, pr));
    }

    private Map<String, Object> push(List<Object> ids, boolean yes, boolean remember) {
        List<Long> want = new ArrayList<>();
        for (Object o : ids) {
            if (o instanceof Number n) {
                want.add(n.longValue());
            }
        }
        List<AutoPushService.Pending> pick = new ArrayList<>();
        for (AutoPushService.Pending p : ui.autoPush.pending()) {
            if (want.contains(p.id())) {
                pick.add(p);
            }
        }
        if (pick.isEmpty()) {
            return result(false, "Không còn mục nào trong Chờ đẩy");
        }
        if (yes) {
            ui.autoPush.approve(pick, remember);
        } else {
            ui.autoPush.reject(pick, remember);
        }
        ui.shellChanged();
        return result(true, (yes ? "Đang đẩy " : "Đã bỏ qua ") + pick.size() + " mục");
    }

    private Map<String, Object> branchSelect(String name) {
        if (Text.blank(name)) {
            return result(false, "Tên nhánh không được để trống");
        }
        Branch b = ui.engine.setDestination(name.trim());
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đang ghi vào nhánh: " + b.name());
    }

    private Map<String, Object> branchCreate(String name, boolean select) {
        if (Text.blank(name)) {
            return result(false, "Nhập tên nhánh cần tạo");
        }
        Branch b = select ? ui.engine.setDestination(name.trim()) : ui.engine.startNewBranch(name.trim());
        ui.syncHeader();
        ui.shellChanged();
        return result(true, (select ? "Đã tạo & chọn nhánh: " : "Đã tạo nhánh: ") + b.name());
    }

    private Map<String, Object> branchRename(Map<String, Object> body) {
        String oldPath = Json.str(body, "oldPath", "");
        String newLeaf = Json.str(body, "newLeaf", "");
        String fullPath = Json.str(body, "fullPath", "");
        boolean fullMode = Json.bool(body, "fullMode", false);
        RenameBranchDialog.Plan plan = RenameBranchDialog.plan(ui.engine, oldPath, newLeaf, fullPath, fullMode);
        if (Json.bool(body, "previewOnly", false)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ok", plan.ok());
            m.put("newPath", Text.nz(plan.newPath()));
            m.put("subBranches", plan.subBranches());
            m.put("apis", plan.apis());
            m.put("merges", plan.mergesIntoExisting());
            m.put("note", Text.nz(plan.problem()));
            return m;
        }
        if (!plan.ok()) {
            return result(false, plan.problem());
        }
        ui.engine.renamePrefix(oldPath, plan.newPath());
        matrixCache = null;
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đã đổi nhánh thành: " + plan.newPath());
    }

    private Map<String, Object> branchDelete(String path, boolean deleteApis) {
        if (Text.blank(path)) {
            return result(false, "Chưa chọn nhánh cần xóa");
        }
        if (Hierarchy.normalize(path).equalsIgnoreCase(Hierarchy.ROOT)) {
            return result(false, "Không thể xóa nhánh gốc Toppage");
        }
        ui.engine.deletePrefix(path.trim(), deleteApis);
        matrixCache = null;
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đã xóa nhánh: " + path.trim());
    }

    private Map<String, Object> apiAct(Map<String, Object> body) {
        String op = Json.str(body, "op", "");
        List<ApiGroup> gs = new ArrayList<>();
        for (Object rawId : Json.list(body, "ids")) {
            if (rawId instanceof Number n) {
                ApiGroup g = findGroup(n.intValue());
                if (g != null) {
                    gs.add(g);
                }
            }
        }
        if (gs.isEmpty() && !"replay-untested".equals(op) && !"replay-all".equals(op)) {
            return result(false, "Chọn ít nhất 1 API trước");
        }
        String note;
        switch (op) {
            case "confirm" -> {
                int n = ui.engine.confirm(gs, "");
                note = "Đã xác nhận vị trí " + n + " API";
            }
            case "keep-dup" -> {
                int n = ui.engine.keepDuplicates(gs);
                note = "Đã giữ " + n + " bản API trùng";
            }
            case "move" -> {
                String target = Json.str(body, "branch", "").trim();
                if (target.isEmpty()) {
                    return result(false, "Chọn nhánh đích cần chuyển tới");
                }
                int n = ui.engine.moveToPath(gs, target, "");
                note = "Đã chuyển " + n + " API sang " + target;
            }
            case "hide" -> {
                int n = ui.engine.hide(gs, "");
                note = "Đã ẩn " + n + " API";
            }
            case "show" -> {
                int n = ui.engine.show(gs);
                note = "Đã hiện lại " + n + " API";
            }
            case "delete" -> {
                ui.engine.remove(gs, "");
                note = "Đã xóa " + gs.size() + " API";
            }
            case "repeater" -> {
                int sent = 0;
                for (ApiGroup g : gs) {
                    ui.engine.toRepeater(g, ui.engine.defaultTargets(g, true), false);
                    sent++;
                }
                note = "Đã đẩy " + sent + " API sang Burp Repeater";
            }
            case "restore-orig" -> {
                int restored = 0;
                for (ApiGroup g : gs) {
                    if (ui.engine.restoreCapturedRequest(g)) {
                        restored++;
                    }
                }
                note = restored > 0 ? "Đã khôi phục request lúc bắt cho " + restored + " API" : "API đang dùng bản gốc chưa sửa";
            }
            case "replay" -> {
                Set<String> roleFilter = new LinkedHashSet<>();
                for (Object r : Json.list(body, "roles")) {
                    if (r != null && !String.valueOf(r).isBlank()) {
                        roleFilter.add(String.valueOf(r));
                    }
                }
                int count = 0;
                for (ApiGroup g : gs) {
                    List<RoleResult> targets = roleFilter.isEmpty()
                            ? ui.engine.defaultTargets(g, false)
                            : Engine.selectTargets(g, roleFilter.contains(Role.ORIGINAL_LABEL), roleFilter, false);
                    if (!targets.isEmpty()) {
                        ui.engine.replay(g, targets);
                        count += targets.size();
                    }
                }
                note = count > 0 ? "Đang gửi Test quyền (" + count + " lượt vai trò)" : "Chưa có vai trò nào đang bật để gửi";
            }
            case "replay-untested" -> {
                int n = ui.engine.sendAllUnsent();
                note = n > 0 ? "Đang gửi " + n + " lượt vai trò chưa test" : "Mọi vai trò đang bật đều đã được test";
            }
            case "replay-all" -> {
                int count = 0;
                for (ApiGroup g : ui.engine.groups()) {
                    List<RoleResult> targets = ui.engine.defaultTargets(g, false);
                    if (!targets.isEmpty()) {
                        ui.engine.replay(g, targets);
                        count += targets.size();
                    }
                }
                note = count > 0 ? "Đang gửi lại toàn bộ (" + count + " lượt vai trò)" : "Chưa có API hoặc vai trò để gửi";
            }
            default -> {
                return result(false, "Thao tác API không hợp lệ: " + op);
            }
        }
        matrixCache = null;
        ui.syncHeader();
        ui.shellChanged();
        return result(true, note);
    }

    /** Runs HTTP send off the EDT on the JCrawl-web worker thread. */
    private Map<String, Object> composerSend(Map<String, Object> body) throws Exception {
        int gid = (int) Json.num(body, "id", -1);
        String roleName = Json.str(body, "role", "").trim();
        String rawText = Json.str(body, "request", "");
        if (rawText.isBlank()) {
            return result(false, "Nội dung request đang trống");
        }
        record Target(ApiGroup group, Service service, Role role) {
        }
        Target target = onEdt(() -> {
            ApiGroup g = findGroup(gid);
            if (g == null) {
                return null;
            }
            Role found = null;
            if (!roleName.isEmpty()) {
                for (Role r : ui.engine.roles().all()) {
                    if (r.name().equals(roleName)) {
                        found = r;
                        break;
                    }
                }
            }
            return new Target(g, g.service(), found);
        });
        if (target == null) {
            return result(false, "Không tìm thấy API #" + gid);
        }
        byte[] wire = ProxyInterceptDialog.normalizeRawHttpRequest(rawText);
        Engine.AdHocSendResult res = ui.engine.sendAdHocRequest(
                target.service(), wire, target.role(), target.group(), ActionEngine.ActionMode.NONE);
        onEdt(() -> {
            ui.syncHeader();
            ui.shellChanged();
            return null;
        });
        boolean ok = res.error() == null || res.error().isEmpty();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", ok);
        out.put("status", res.status());
        out.put("bodyLength", res.bodyLength());
        out.put("elapsedMs", res.elapsedMs());
        out.put("requestSent", text(res.requestSent()));
        out.put("response", text(res.response()));
        out.put("note", ok
                ? ("HTTP " + res.status() + " (" + res.elapsedMs() + " ms, " + res.bodyLength() + " B)")
                : ("Lỗi gửi: " + res.error()));
        return out;
    }

    private Map<String, Object> composerSave(Map<String, Object> body) {
        int gid = (int) Json.num(body, "id", -1);
        ApiGroup g = findGroup(gid);
        if (g == null) {
            return result(false, "Không tìm thấy API #" + gid);
        }
        String roleName = Json.str(body, "role", "").trim();
        String rawReq = Json.str(body, "request", "");
        String rawResp = Json.str(body, "response", "");
        if (rawReq.isBlank()) {
            return result(false, "Nội dung request không được để trống");
        }
        RoleResult targetRow = g.origResult();
        if (!roleName.isEmpty()) {
            for (RoleResult rr : g.results()) {
                if (!rr.original() && rr.roleName().equals(roleName)) {
                    targetRow = rr;
                    break;
                }
            }
        }
        byte[] wireReq = ProxyInterceptDialog.normalizeRawHttpRequest(rawReq);
        byte[] wireResp = rawResp.isBlank() ? null : rawResp.getBytes(StandardCharsets.UTF_8);
        boolean ok = ui.engine.updateApiRequestFromComposer(g, targetRow, g.service(), wireReq, wireResp);
        matrixCache = null;
        ui.syncHeader();
        ui.shellChanged();
        return result(ok, ok
                ? ("Đã lưu request cho API #" + gid + (roleName.isEmpty() ? " (tài khoản crawl)" : " [" + roleName + "]"))
                : "Không lưu được request");
    }

    private Map<String, Object> bugSave(Map<String, Object> body) {
        int gid = (int) Json.num(body, "id", -1);
        ApiGroup g = findGroup(gid);
        if (g == null) {
            return result(false, "Chọn 1 API hợp lệ để ghi lỗi");
        }
        String bugId = Json.str(body, "bugId", "").trim();
        BugMark.Type type = enumOf(BugMark.Type.class, Json.str(body, "type", ""), BugMark.Type.PRIVILEGE);
        BugMark.Severity sev = enumOf(BugMark.Severity.class, Json.str(body, "severity", ""), BugMark.Severity.HIGH);
        BugMark.Status st = enumOf(BugMark.Status.class, Json.str(body, "status", ""), BugMark.Status.SUSPECT);
        String role = Json.str(body, "role", "").trim();
        String note = Json.str(body, "note", "").trim();
        String by = Json.str(body, "by", ui.engine.workspaceName()).trim();
        BugMark existing = null;
        if (!bugId.isEmpty()) {
            for (BugMark b : g.bugs()) {
                if (b.id().equals(bugId)) {
                    existing = b;
                    break;
                }
            }
        }
        BugMark next = existing != null
                ? existing.with(type, sev, st, role, note)
                : BugMark.create(type, sev, st, role, note, by.isEmpty() ? "tester" : by);
        ui.engine.putBug(g, next);
        ui.syncHeader();
        ui.shellChanged();
        return result(true, existing != null ? "Đã cập nhật lỗi trên API #" + gid : "Đã ghi lỗi mới trên API #" + gid);
    }

    private Map<String, Object> bugDelete(int gid, String bugId) {
        ApiGroup g = findGroup(gid);
        if (g == null || Text.blank(bugId)) {
            return result(false, "Không tìm thấy lỗi cần xóa");
        }
        boolean ok = ui.engine.removeBug(g, bugId.trim());
        ui.syncHeader();
        ui.shellChanged();
        return result(ok, ok ? "Đã xóa lỗi khỏi API #" + gid : "Lỗi không còn tồn tại");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> roleSave(Map<String, Object> body) {
        int index = (int) Json.num(body, "index", -1);
        String name = Json.str(body, "name", "").trim();
        if (name.isEmpty()) {
            return result(false, "Tên vai trò không được để trống");
        }
        boolean enabled = Json.bool(body, "enabled", true);
        String tierStr = Json.str(body, "tier", "");
        List<HeaderRule> rules = new ArrayList<>();
        for (Object item : Json.list(body, "headers")) {
            if (item instanceof Map<?, ?> m) {
                Map<String, Object> hm = (Map<String, Object>) m;
                String hn = Json.str(hm, "name", "").trim();
                String hv = Json.str(hm, "value", "");
                String mode = Json.str(hm, "mode", "REPLACE");
                if (!hn.isEmpty()) {
                    rules.add(HeaderRule.of(hn, hv, mode));
                }
            }
        }
        Role.Tier tier = tierStr.isEmpty() ? Role.Tier.infer(name, rules) : enumOf(Role.Tier.class, tierStr, Role.Tier.infer(name, rules));
        Role nextRole = new Role(name, enabled, rules, tier);
        List<Role> all = new ArrayList<>(ui.engine.roles().all());
        for (int i = 0; i < all.size(); i++) {
            if (i != index && all.get(i).name().equalsIgnoreCase(name)) {
                return result(false, "Đã có vai trò mang tên: " + name);
            }
        }
        if (index >= 0 && index < all.size()) {
            all.set(index, nextRole);
        } else {
            all.add(nextRole);
        }
        ui.engine.roles().setAll(all);
        ui.engine.saveRoles();
        for (ApiGroup g : ui.engine.groups()) {
            ui.engine.syncRoles(g);
        }
        matrixCache = null;
        ui.roles.reload();
        ui.syncHeader();
        ui.shellChanged();
        return result(true, (index >= 0 ? "Đã cập nhật vai trò: " : "Đã thêm vai trò mới: ") + name);
    }

    private Map<String, Object> roleToggle(int index, boolean enabled) {
        List<Role> all = new ArrayList<>(ui.engine.roles().all());
        if (index < 0 || index >= all.size()) {
            return result(false, "Không tìm thấy vai trò");
        }
        Role updated = all.get(index).withEnabled(enabled);
        all.set(index, updated);
        ui.engine.roles().setAll(all);
        ui.engine.saveRoles();
        matrixCache = null;
        ui.roles.reload();
        ui.syncHeader();
        ui.shellChanged();
        return result(true, (enabled ? "Đã bật vai trò: " : "Đã tắt vai trò: ") + updated.name());
    }

    private Map<String, Object> roleDelete(int index) {
        List<Role> all = new ArrayList<>(ui.engine.roles().all());
        if (index < 0 || index >= all.size()) {
            return result(false, "Không tìm thấy vai trò cần xóa");
        }
        Role removed = all.remove(index);
        ui.engine.roles().setAll(all);
        ui.engine.saveRoles();
        for (ApiGroup g : ui.engine.groups()) {
            ui.engine.syncRoles(g);
        }
        matrixCache = null;
        ui.roles.reload();
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đã xóa vai trò: " + removed.name());
    }

    private Map<String, Object> excelLoadTsv(Map<String, Object> body) {
        if (Json.bool(body, "clear", false)) {
            ui.engine.setTargets(null);
            ui.excel.reload();
            ui.syncHeader();
            ui.shellChanged();
            return result(true, "Đã gỡ danh sách Excel");
        }
        String raw = Json.str(body, "tsv", "");
        String sourceName = Json.str(body, "sourceName", "danh_sach_web.tsv").trim();
        if (raw.isBlank()) {
            return result(false, "Dán bảng danh sách API (cột STT, Method, Path, Vị trí) hoặc nhập đường dẫn file .xlsx");
        }
        List<List<Object>> rows = parseTableText(raw);
        TargetList tl = TargetList.fromRows(rows, sourceName.isEmpty() ? "danh_sach_web.tsv" : sourceName, "Web");
        if (tl.size() == 0) {
            return result(false, "Không nhận diện được dòng API nào. Bảng cần có dòng tiêu đề gồm cột PATH (bắt đầu bằng '/')");
        }
        ui.engine.setTargets(tl);
        ui.excel.reload();
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đã nạp " + tl.size() + " dòng API từ bảng vừa dán");
    }

    private Map<String, Object> excelLoadFile(Map<String, Object> body) throws Exception {
        String pathStr = Json.str(body, "filePath", "").trim();
        int sheetIdx = Math.max(0, (int) Json.num(body, "sheetIndex", 0));
        Path p = Path.of(pathStr);
        if (!Files.isRegularFile(p)) {
            return result(false, "Không tìm thấy file: " + pathStr);
        }
        TargetList tl;
        String lower = p.getFileName().toString().toLowerCase(Locale.ROOT);
        if (lower.endsWith(".csv") || lower.endsWith(".tsv") || lower.endsWith(".txt")) {
            String content = Files.readString(p, StandardCharsets.UTF_8);
            tl = TargetList.fromRows(parseTableText(content), p.getFileName().toString(), "Sheet1")
                    .withFile(p.toAbsolutePath().toString(), "", 0);
        } else {
            Xlsx.Sheet s = Xlsx.read(p, sheetIdx);
            tl = TargetList.fromRows(s.rows(), p.getFileName().toString(), s.name())
                    .withFile(p.toAbsolutePath().toString(), "", sheetIdx);
        }
        if (tl.size() == 0) {
            return result(false, "File không có dòng API hợp lệ (cần cột PATH bắt đầu bằng '/')");
        }
        final TargetList loaded = tl;
        return onEdt(() -> {
            ui.engine.setTargets(loaded);
            ui.excel.reload();
            ui.syncHeader();
            ui.shellChanged();
            return result(true, "Đã nạp " + loaded.size() + " dòng API từ " + loaded.source());
        });
    }

    private static List<List<Object>> parseTableText(String raw) {
        String[] lines = raw.split("\r?\n");
        boolean hasTab = raw.contains("\t");
        List<List<Object>> rows = new ArrayList<>();
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            String[] cols = hasTab ? line.split("\t", -1) : line.split(",", -1);
            List<Object> row = new ArrayList<>(cols.length);
            for (String c : cols) {
                String clean = c.trim();
                if (clean.length() >= 2 && clean.startsWith("\"") && clean.endsWith("\"")) {
                    clean = clean.substring(1, clean.length() - 1).replace("\"\"", "\"");
                }
                row.add(clean);
            }
            rows.add(row);
        }
        return rows;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> serverConfig(Map<String, Object> body) {
        TrackingConfig prev = ui.tracking.config();
        TrackingConfig next = new TrackingConfig(
                Json.str(body, "baseUrl", prev.baseUrl()),
                prev.pathTemplate(),
                prev.headerName(),
                prev.headerValue(),
                Json.str(body, "round", prev.round()),
                Json.str(body, "myUser", prev.myServerUser()),
                (int) Json.num(body, "refreshMin", prev.refreshMinutes()),
                prev.loggerDelaySec(),
                Json.bool(body, "protect", prev.protectRound()),
                prev.skipTests(),
                prev.skipDupQuery(),
                Json.str(body, "proxy", prev.proxy()));
        ui.tracking.setConfig(next);
        if (body.containsKey("token")) {
            ui.tracking.tokens.set(Json.str(body, "token", ""), false);
        }
        if (body.get("elastic") instanceof Map<?, ?> emRaw) {
            Map<String, Object> em = (Map<String, Object>) emRaw;
            ElasticPush.Config ec = new ElasticPush.Config(
                    Json.str(em, "protocol", "https"),
                    Json.str(em, "host", ""),
                    (int) Json.num(em, "port", 443),
                    Json.str(em, "auth", "BASIC"),
                    Json.str(em, "username", ""),
                    Json.str(em, "apiKeyId", ""),
                    Json.str(em, "proxy", next.proxy()));
            ui.autoPush.setElastic(ec);
            if (em.containsKey("secret")) {
                ui.autoPush.secret.set(Json.str(em, "secret", ""), false);
            }
        }
        if (body.get("autoPush") instanceof Map<?, ?> apRaw) {
            AutoPush.Settings ap = AutoPush.Settings.fromJson(Json.write(apRaw));
            ui.autoPush.setSettings(ap);
        }
        ui.syncHeader();
        ui.shellChanged();
        return result(true, "Đã lưu cấu hình Server & Tự đẩy");
    }

    private Map<String, Object> serverFetch() {
        if (!ui.tracking.ready()) {
            return result(false, "Hãy nhập Địa chỉ Server, Round và Token trước khi đọc");
        }
        ui.tracking.refresh(false);
        return result(true, "Đang đọc dữ liệu Round " + ui.tracking.config().round() + " từ server...");
    }

    private Map<String, Object> serverPatch(Map<String, Object> body) throws Exception {
        String itemId = Json.str(body, "itemId", "").trim();
        if (itemId.isEmpty()) {
            return result(false, "Thiếu mã item trên server");
        }
        record PatchJob(TrackingConfig cfg, ServerItem item, Map<String, String> fields) {
        }
        PatchJob job = onEdt(() -> {
            ServerItem found = null;
            for (ServerItem it : ui.tracking.items()) {
                if (itemId.equals(it.id())) {
                    found = it;
                    break;
                }
            }
            if (found == null) {
                return null;
            }
            Map<String, String> fields = new LinkedHashMap<>();
            if (body.containsKey("name")) {
                fields.put("name", Json.str(body, "name", "").trim());
            }
            if (body.containsKey("note")) {
                fields.put("note", Json.str(body, "note", "").trim());
            }
            if (body.containsKey("owner")) {
                fields.put("owner", Json.str(body, "owner", "").trim());
            }
            return new PatchJob(ui.tracking.config(), found, fields);
        });
        if (job == null) {
            return result(false, "Không tìm thấy dòng #" + itemId + " trong danh sách round hiện tại");
        }
        if (job.fields().isEmpty()) {
            return result(false, "Không có trường nào thay đổi");
        }
        String err = ui.tracking.writeNow(job.cfg(), job.item(), job.fields(), false);
        onEdt(() -> {
            ui.syncHeader();
            ui.shellChanged();
            return null;
        });
        return result(err == null, err == null ? "Đã cập nhật thông tin trên Server" : err);
    }

    private Map<String, Object> configSave(Map<String, Object> body) {
        if (Json.bool(body, "resetDefaults", false)) {
            Config def = new Config();
            def.captureEnabled = ui.engine.config().captureEnabled;
            ui.engine.applyConfig(def);
            ui.settings.load();
            ui.syncHeader();
            ui.shellChanged();
            return result(true, "Đã khôi phục cài đặt mặc định");
        }
        Map<String, Object> merged = ui.engine.config().toMap();
        for (Map.Entry<String, Object> e : body.entrySet()) {
            if (merged.containsKey(e.getKey())) {
                merged.put(e.getKey(), e.getValue());
            }
        }
        Config next = Config.fromMap(merged);
        if (next.apiRegexEnabled && !next.apiRegex.isBlank()) {
            try {
                java.util.regex.Pattern.compile(next.apiRegex);
            } catch (java.util.regex.PatternSyntaxException ex) {
                return result(false, "Regex API không hợp lệ: " + ex.getDescription());
            }
        }
        String regexErr = ui.engine.applyConfig(next);
        ui.settings.load();
        ui.syncHeader();
        ui.shellChanged();
        if (regexErr != null && next.apiRegexEnabled) {
            return result(false, "Regex API không hợp lệ: " + regexErr);
        }
        return result(true, "Đã lưu cài đặt thành công");
    }

    private static <E extends Enum<E>> E enumOf(Class<E> cls, String raw, E fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Enum.valueOf(cls, raw.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static Map<String, Object> result(boolean ok, String note) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", ok);
        m.put("note", note);
        return m;
    }

    // ------------------------------------------------------------------------------------------------ helpers
    private AccessMatrix matrixOf(Collection<ApiGroup> gs) {
        long now = System.currentTimeMillis();
        if (matrixCache == null || now - matrixAt > 1500 || matrixSize != gs.size()) {
            matrixCache = AccessMatrix.build(ui.engine, gs);
            matrixAt = now;
            matrixSize = gs.size();
        }
        return matrixCache;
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

    private int inboxTotal() {
        Engine e = ui.engine;
        Reconcile.Result r = ui.tracking.result();
        return e.proxyQueue().pendingCount() + e.pendingGroups().size() + ui.autoPush.pending().size()
                + (r == null ? 0 : r.count(Reconcile.State.MISSING)) + openBugs();
    }

    private static int intOf(String s) {
        try {
            return Integer.parseInt(Text.nz(s).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
