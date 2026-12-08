package themythofcrawl.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import themythofcrawl.app.Engine;
import themythofcrawl.app.Prefs;
import themythofcrawl.core.ActionEngine;
import themythofcrawl.core.Config;
import themythofcrawl.core.ProxyGate;
import themythofcrawl.core.ProxyInterceptQueue;
import themythofcrawl.excel.TargetList;
import themythofcrawl.model.ApiGroup;
import themythofcrawl.model.Service;
import themythofcrawl.store.Workspaces;

/**
 * V_16.12 integration tests covering bidirectional {@link WebBridge} operations
 * (branches, APIs, composer, unmasked roles, bugs, proxy gate, held intercept queue,
 * Excel TSV load/clear, settings validation) and anti-jitter web UI asset invariants.
 */
class V1612WebAndUiTest {

    private static String resource(String path) throws Exception {
        try (InputStream in = V1612WebAndUiTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "Missing resource: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void webBridgeSupportsFullBidirectionalOperationsWithoutMasking(@TempDir Path dir) throws Exception {
        Prefs prefs = Prefs.memory();
        Workspaces ws = new Workspaces(prefs, Prefs.memory(), dir.resolve("wcrawl.jar").toString());
        ws.setRoot(dir);
        Engine e = new Engine(new UiPreview.DemoBridge(), prefs, null);
        e.open(ws.start("demo1612", "Demo 16.12"));
        Config cfg = e.config().copy();
        cfg.captureEnabled = true;
        cfg.sendProfile = Config.SendProfile.CUSTOM;
        cfg.sendDelayMs = 0;
        cfg.sendJitterPct = 0;
        e.applyConfig(cfg);

        e.setDestination("Toppage > Đơn hàng");
        e.process(UiSmokeTest.msg("GET", "/api/v1/orders"), "Proxy", true, e.activeBranch().id());
        e.process(UiSmokeTest.msg("POST", "/api/v1/orders/create"), "Proxy", true, e.activeBranch().id());

        MainPanel[] holder = new MainPanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new MainPanel(e, ws, new UiSmokeTest.HeadlessHost(), "demo1612"));
        MainPanel ui = holder[0];
        try {
            WebBridge wb = ui.web;

            // 1. Settings read includes actionModes and lock2xx enums
            Map<String, Object> settings = (Map<String, Object>) wb.read("settings", Map.of());
            List<Map<String, Object>> actionModes = (List<Map<String, Object>>) settings.get("actionModes");
            List<Map<String, Object>> lock2xx = (List<Map<String, Object>>) settings.get("lock2xx");
            assertNotNull(actionModes);
            assertNotNull(lock2xx);
            assertEquals(ActionEngine.ActionMode.values().length, actionModes.size());
            assertEquals(ActionEngine.Lock2xxStrategy.values().length, lock2xx.size());
            assertTrue(actionModes.stream().allMatch(m -> m.get("key") != null && m.get("label") != null));
            assertTrue(lock2xx.stream().allMatch(m -> m.get("key") != null && m.get("label") != null));

            // 2. Branch create, select, rename (preview & real), delete
            assertTrue((Boolean) wb.act("branch-create", Map.of("name", "Đơn hàng > Chi tiết", "select", true)).get("ok"));
            assertEquals("Đơn hàng > Chi tiết", e.activeBranch().name());
            e.process(UiSmokeTest.msg("GET", "/api/v1/orders/78/items"), "Proxy", true, e.activeBranch().id());

            Map<String, Object> renamePreview = wb.act("branch-rename", Map.of(
                    "oldPath", "Đơn hàng > Chi tiết",
                    "newLeaf", "Chi tiết mới",
                    "fullPath", "",
                    "fullMode", false,
                    "previewOnly", true));
            assertTrue((Boolean) renamePreview.get("ok"));
            assertEquals("Đơn hàng > Chi tiết mới", renamePreview.get("newPath"));

            Map<String, Object> renameDo = wb.act("branch-rename", Map.of(
                    "oldPath", "Đơn hàng > Chi tiết",
                    "newLeaf", "Chi tiết mới",
                    "fullPath", "",
                    "fullMode", false,
                    "previewOnly", false));
            assertTrue((Boolean) renameDo.get("ok"));
            assertTrue(e.branches().stream().anyMatch(b -> "Đơn hàng > Chi tiết mới".equals(b.name())));

            assertFalse((Boolean) wb.act("branch-delete", Map.of("path", "Toppage", "deleteApis", false)).get("ok"));
            assertTrue((Boolean) wb.act("branch-delete", Map.of("path", "Đơn hàng > Chi tiết mới", "deleteApis", false)).get("ok"));
            assertTrue((Boolean) wb.act("branch-select", Map.of("name", "Toppage")).get("ok"));
            assertEquals("Toppage", e.activeBranch().name());

            // 3. API actions (confirm, move, hide, show, replay) & Composer save/send
            List<ApiGroup> gs = e.groups();
            assertFalse(gs.isEmpty());
            int gid = gs.get(0).gid();
            assertTrue((Boolean) wb.act("api-act", Map.of("op", "confirm", "ids", List.of(gid))).get("ok"));
            assertTrue((Boolean) wb.act("api-act", Map.of("op", "move", "ids", List.of(gid), "branch", "Toppage > Đã chuyển")).get("ok"));
            assertEquals("Toppage > Đã chuyển", e.group(gid).branch());
            assertTrue((Boolean) wb.act("api-act", Map.of("op", "hide", "ids", List.of(gid))).get("ok"));
            assertTrue(e.hiddenGroups().stream().anyMatch(g -> g.gid() == gid));
            assertTrue((Boolean) wb.act("api-act", Map.of("op", "show", "ids", List.of(gid))).get("ok"));
            assertNotNull(e.group(gid));
            assertTrue((Boolean) wb.act("api-act", Map.of("op", "replay", "ids", List.of(gid))).get("ok"));

            String editedRaw = "GET /api/v1/orders?edited=1 HTTP/1.1\r\nHost: api.example.test\r\nAuthorization: Bearer ADMIN_TOKEN_RAW_EDIT_TOKEN\r\n\r\n";
            Map<String, Object> compSave = wb.act("composer-save", Map.of(
                    "id", gid,
                    "role", "",
                    "request", editedRaw,
                    "response", "HTTP/1.1 200 OK\r\n\r\n{\"saved\":true}"));
            assertTrue((Boolean) compSave.get("ok"));
            Map<String, Object> apiDetail = (Map<String, Object>) wb.read("api", Map.of("id", String.valueOf(gid)));
            assertTrue(String.valueOf(apiDetail.get("request")).contains("RAW_EDIT_TOKEN"));

            Map<String, Object> compSend = wb.act("composer-send", Map.of(
                    "id", gid,
                    "role", "",
                    "request", editedRaw));
            assertTrue((Boolean) compSend.get("ok"));
            assertEquals(200, ((Number) compSend.get("status")).intValue());

            // 4. Role CRUD & unmasked secrets verification
            String unmaskedSecret = "Bearer FULL_RAW_SECRET_TOKEN_XYZ_987654";
            String unmaskedCookie = "sid=FULL_UNMASKED_COOKIE_VALUE; role=tester";
            assertTrue((Boolean) wb.act("role-save", Map.of(
                    "index", -1,
                    "name", "08_CustomTester",
                    "enabled", true,
                    "tier", "USER",
                    "headers", List.of(
                            Map.of("name", "Authorization", "value", unmaskedSecret, "mode", "REPLACE"),
                            Map.of("name", "Cookie", "value", unmaskedCookie, "mode", "REPLACE")))).get("ok"));

            Map<String, Object> rolesRead = (Map<String, Object>) wb.read("roles", Map.of());
            List<Map<String, Object>> roleList = (List<Map<String, Object>>) rolesRead.get("list");
            Map<String, Object> createdRole = roleList.stream()
                    .filter(r -> "08_CustomTester".equals(r.get("name")))
                    .findFirst()
                    .orElseThrow();
            int roleIndex = ((Number) createdRole.get("index")).intValue();
            List<Map<String, Object>> roleHeaders = (List<Map<String, Object>>) createdRole.get("headers");
            String joinedHeaderValues = roleHeaders.stream()
                    .map(h -> String.valueOf(h.get("value")))
                    .reduce("", (a, b) -> a + " " + b);
            assertTrue(joinedHeaderValues.contains(unmaskedSecret));
            assertTrue(joinedHeaderValues.contains(unmaskedCookie));
            assertFalse(joinedHeaderValues.contains("\u2022"));

            assertTrue((Boolean) wb.act("role-toggle", Map.of("index", roleIndex, "enabled", false)).get("ok"));
            assertFalse(e.roles().all().get(roleIndex).enabled());
            assertTrue((Boolean) wb.act("role-delete", Map.of("index", roleIndex)).get("ok"));

            // 5. Bug save & delete
            assertTrue((Boolean) wb.act("bug-save", Map.of(
                    "id", gid,
                    "bugId", "",
                    "type", "IDOR",
                    "severity", "HIGH",
                    "status", "CONFIRMED",
                    "role", "05_User",
                    "note", "Verified IDOR note")).get("ok"));
            Map<String, Object> bugsRead = (Map<String, Object>) wb.read("bugs", Map.of());
            List<Map<String, Object>> bugList = (List<Map<String, Object>>) bugsRead.get("list");
            assertFalse(bugList.isEmpty());
            String bugId = String.valueOf(bugList.get(0).get("bugId"));
            assertTrue((Boolean) wb.act("bug-delete", Map.of("id", gid, "bugId", bugId)).get("ok"));

            // 6. Proxy gate save validation & success
            Map<String, Object> gateErr = wb.act("gate-save", Map.of(
                    "on", true,
                    "scope", ProxyGate.Scope.HOST.name(),
                    "host", "",
                    "path", "",
                    "branch", "",
                    "methods", List.of("DELETE"),
                    "effect", ProxyGate.Effect.ASK.name()));
            assertFalse((Boolean) gateErr.get("ok"));

            Map<String, Object> gateOk = wb.act("gate-save", Map.of(
                    "on", true,
                    "scope", ProxyGate.Scope.HOST.name(),
                    "host", "api.example.test",
                    "path", "",
                    "branch", "",
                    "methods", List.of("DELETE"),
                    "effect", ProxyGate.Effect.ASK.name()));
            assertTrue((Boolean) gateOk.get("ok"));
            assertTrue(e.proxyGate().on());

            // 7. Held queue edit & pass resolution
            Service svc = new Service("api.example.test", 443, true);
            byte[] origHeld = "DELETE /api/v1/orders/78 HTTP/1.1\r\nHost: api.example.test\r\n\r\n"
                    .getBytes(StandardCharsets.ISO_8859_1);
            ProxyInterceptQueue.PendingRequest pr = e.proxyQueue().enqueue(
                    svc, "DELETE", "/api/v1/orders/78", "https://api.example.test/api/v1/orders/78",
                    "Toppage", "Rule", null, origHeld);
            String editedHeldReq = "DELETE /api/v1/orders/78?force=true HTTP/1.1\r\nHost: api.example.test\r\nX-Check: yes\r\n\r\n";
            Map<String, Object> heldRes = wb.act("held", Map.of(
                    "id", pr.id(),
                    "do", "pass",
                    "request", editedHeldReq));
            assertTrue((Boolean) heldRes.get("ok"));
            ProxyInterceptQueue.Resolution resolved = pr.resolution();
            assertNotNull(resolved);
            assertEquals(ProxyInterceptQueue.ResolutionKind.FORWARD, resolved.kind());
            String sentEdited = new String(resolved.editedRequest(), StandardCharsets.ISO_8859_1);
            assertTrue(sentEdited.contains("force=true"));
            assertTrue(sentEdited.contains("X-Check: yes"));

            // 8. Excel TSV load & clear
            Map<String, Object> excelOk = wb.act("excel-load", Map.of(
                    "tsv", "STT\tMethod\tPath\tVị trí\n1\tGET\t/api/v1/orders\tĐơn hàng\n2\tPOST\t/api/v1/orders/create\tĐơn hàng",
                    "sourceName", "test_web.tsv"));
            assertTrue((Boolean) excelOk.get("ok"));
            TargetList loadedTargets = e.targets();
            assertNotNull(loadedTargets);
            assertEquals(2, loadedTargets.size());

            assertTrue((Boolean) wb.act("excel-load", Map.of("clear", true)).get("ok"));
            assertEquals(null, e.targets());

            Map<String, Object> badCfg = wb.act("config-save", Map.of(
                    "api_regex_enabled", true,
                    "api_regex", "[unclosed"));
            assertFalse((Boolean) badCfg.get("ok"));
            assertEquals(Config.DEFAULT_API_REGEX, e.config().apiRegex);

            assertTrue((Boolean) wb.act("config-save", Map.of("short_path_len", 55)).get("ok"));
            assertEquals(55, e.config().shortPathLen);

            assertTrue((Boolean) wb.act("config-save", Map.of("resetDefaults", true)).get("ok"));
            assertEquals(new Config().shortPathLen, e.config().shortPathLen);
            assertEquals(Config.DEFAULT_API_REGEX, e.config().apiRegex);
        } finally {
            SwingUtilities.invokeAndWait(ui::dispose);
            e.close();
        }
    }

    @Test
    void webAssetsEnforceIsolatedOverlayLayersAndAntiJitterCss() throws Exception {
        String html = resource("/web/index.html");
        int mainClose = html.indexOf("</main>");
        int modalIdx = html.indexOf("id=\"modalRoot\"");
        int paletteIdx = html.indexOf("id=\"paletteRoot\"");
        assertTrue(mainClose > 0, "</main> must exist");
        assertTrue(modalIdx > mainClose, "#modalRoot must live outside #main so polling never closes modals");
        assertTrue(paletteIdx > mainClose, "#paletteRoot must live outside #main");

        String css = resource("/web/app.css");
        assertTrue(css.contains("[hidden]{display:none!important}"), "General [hidden] rule required for flex/grid fields");
        assertTrue(css.contains("scrollbar-gutter:stable"), "Anti-jitter scrollbar-gutter required");
        assertTrue(css.contains("font-variant-numeric:tabular-nums"), "Tabular numbers required to prevent number jitter");

        String js = resource("/web/app.js");
        assertTrue(js.contains("S.draftBase"), "Settings draft state must track S.draftBase");
        assertTrue(js.contains("actionModes") && js.contains("lock2xx"), "Settings UI must expose actionModes and lock2xx");

        assertFalse(WebBridge.launchBrowser(null));
        assertFalse(WebBridge.launchBrowser("https://example.com"));
        assertFalse(WebBridge.launchBrowser("file:///etc/passwd"));
    }

    @Test
    void pureJavaBaseWebServerDirectPortAccessRebindAndProxySelfBypass(@TempDir Path dir) throws Exception {
        // 1. WebServer must NEVER reference com.sun.net.httpserver (omitted in Burp Suite's bundled jlink JRE)
        String wsSrc = java.nio.file.Files.readString(Path.of("src/main/java/themythofcrawl/web/WebServer.java"), StandardCharsets.UTF_8);
        assertFalse(wsSrc.contains("import com.sun.net.httpserver"),
                "WebServer must use pure java.base ServerSocket so Burp's bundled JRE never throws NoClassDefFoundError");

        Prefs prefs = Prefs.memory();
        Workspaces ws = new Workspaces(prefs, Prefs.memory(), dir.resolve("wcrawl.jar").toString());
        ws.setRoot(dir);
        Engine e = new Engine(new UiPreview.DemoBridge(), prefs, null);
        e.open(ws.start("p-port", "PortTest"));

        MainPanel[] ref = new MainPanel[1];
        SwingUtilities.invokeAndWait(() -> ref[0] = new MainPanel(e, ws, new UiSmokeTest.HeadlessHost(), "p-port"));
        MainPanel ui = ref[0];
        try {
            WebBridge wb = ui.web;
            String direct = wb.ensureStarted();
            int p1 = wb.port();
            assertTrue(p1 > 0);
            assertEquals("http://127.0.0.1:" + p1, direct);
            assertEquals(p1, e.localWebPort());

            // 2. Direct manual browser visit to http://127.0.0.1:<port>/ WITHOUT ?k= works immediately
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection) java.net.URI.create(direct + "/").toURL().openConnection();
            conn.setInstanceFollowRedirects(false);
            assertEquals(200, conn.getResponseCode());
            String setCookie = conn.getHeaderField("Set-Cookie");
            assertNotNull(setCookie, "Direct manual port access must issue session cookie automatically");
            assertTrue(setCookie.contains("wcrawl_" + p1 + "="));
            String pageHtml;
            try (InputStream in = conn.getInputStream()) {
                pageHtml = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            assertTrue(pageHtml.contains("WCrawl"));

            // Direct /api/summary on localhost:<port> also works without ?k=
            java.net.HttpURLConnection apiConn = (java.net.HttpURLConnection)
                    java.net.URI.create("http://localhost:" + p1 + "/api/summary").toURL().openConnection();
            assertEquals(200, apiConn.getResponseCode());

            // Cross-site fetch attempt without cookie is blocked (401) — sent via raw Socket since JDK HttpURLConnection strips Sec-* headers
            try (java.net.Socket s = new java.net.Socket("127.0.0.1", p1)) {
                s.setSoTimeout(5000);
                String rawReq = "GET /api/summary HTTP/1.1\r\nHost: 127.0.0.1:" + p1
                        + "\r\nSec-Fetch-Site: cross-site\r\nConnection: close\r\n\r\n";
                s.getOutputStream().write(rawReq.getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().flush();
                String resp = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                assertTrue(resp.startsWith("HTTP/1.1 401 "), "Expected 401 on cross-site fetch, got: " + resp.split("\r\n")[0]);
            }

            // 3. Engine bypasses ProxyGate and ProxyCapture for WCrawl Web's own loopback port
            assertTrue(e.isLocalWebService(new Service("127.0.0.1", p1, false)));
            assertTrue(e.isLocalWebService(new Service("localhost", p1, false)));
            assertFalse(e.isLocalWebService(new Service("example.com", p1, false)));
            e.setProxyGate(e.proxyGate().withOn(true));
            byte[] selfPost = ("POST /api/capture HTTP/1.1\r\nHost: 127.0.0.1:" + p1 + "\r\n\r\n{\"on\":true}")
                    .getBytes(StandardCharsets.UTF_8);
            assertEquals(null, e.evaluateProxyIntercept(new Service("127.0.0.1", p1, false), selfPost, direct + "/api/capture"));

            // 4. Custom port rebinding updates port, Engine localWebPort, and header/status bar labels
            int freePort;
            try (java.net.ServerSocket probe = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
                freePort = probe.getLocalPort();
            }
            String rebound = wb.rebindPort(freePort);
            assertEquals(freePort, wb.port());
            assertEquals("http://127.0.0.1:" + freePort, rebound);
            assertEquals(freePort, e.localWebPort());
            assertEquals(String.valueOf(freePort), ui.uiPrefs.get(WebBridge.PREF_WEB_PORT));

            SwingUtilities.invokeAndWait(ui::syncWebUiState);
            java.net.HttpURLConnection c2 = (java.net.HttpURLConnection)
                    java.net.URI.create(rebound + "/api/summary").toURL().openConnection();
            assertEquals(200, c2.getResponseCode());

            wb.stopServerAndSync();
            assertEquals(0, wb.port());
            assertEquals(0, e.localWebPort());
        } finally {
            SwingUtilities.invokeAndWait(ui::dispose);
            e.close();
        }
    }
}
