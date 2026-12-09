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
        int ctxIdx = html.indexOf("id=\"ctxRoot\"");
        assertTrue(mainClose > 0, "</main> must exist");
        assertTrue(modalIdx > mainClose, "#modalRoot must live outside #main so polling never closes modals");
        assertTrue(paletteIdx > mainClose, "#paletteRoot must live outside #main");
        assertTrue(ctxIdx > mainClose, "#ctxRoot right-click menu must live outside #main so polling never closes it");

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

    @Test
    @SuppressWarnings("unchecked")
    void v1615StagedButtonsTempPathLiveInterceptAndRoleStudioTest(@TempDir Path dir) throws Exception {
        Prefs prefs = Prefs.memory();
        Workspaces ws = new Workspaces(prefs, Prefs.memory(), dir.resolve("wcrawl.jar").toString());
        ws.setRoot(dir);
        Engine e = new Engine(new UiPreview.DemoBridge(), prefs, null);
        e.open(ws.start("p-1615", "V1615Test"));

        MainPanel[] ref = new MainPanel[1];
        SwingUtilities.invokeAndWait(() -> ref[0] = new MainPanel(e, ws, new UiSmokeTest.HeadlessHost(), "p-1615"));
        MainPanel ui = ref[0];
        try {
            WebBridge wb = ui.web;
            assertTrue((Boolean) wb.act("capture", Map.of("on", true)).get("ok"));
            assertTrue((Boolean) wb.act("branch-create", Map.of("name", "Đơn hàng", "select", true)).get("ok"));
            assertEquals("Đơn hàng", e.activeBranch().name());

            // 1. Pre-written UI elements (button "A", button "B"): stay OFF the branch tree until clicked & real API arrives
            Map<String, Object> stAdd = wb.act("stage-add", Map.of(
                    "parent", "Đơn hàng",
                    "nodeType", "button",
                    "label", "A, B",
                    "arm", true));
            assertTrue((Boolean) stAdd.get("ok"));
            assertEquals(2, e.stagedActions().size());
            assertNotNull(e.armedStagedAction());
            assertEquals("Đơn hàng > button \"A\"", e.armedStagedAction().fullPath());
            assertEquals(null, e.branchByName("Đơn hàng > button \"A\""),
                    "Armed button must NOT create an empty branch before a real API arrives");

            // A static image filtered out by quickReject/filterReason must NOT materialize button "A"
            Service svc = new Service("api.shop.test", 443, true);
            byte[] staticReq = "GET /static/banner.png HTTP/1.1\r\nHost: api.shop.test\r\n\r\n".getBytes(StandardCharsets.UTF_8);
            byte[] okResp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 12\r\n\r\n{\"ok\":true}\n"
                    .getBytes(StandardCharsets.UTF_8);
            e.onProxyMessage(new Engine.Message(svc, staticReq, okResp, "https://api.shop.test/static/banner.png"));
            e.awaitCaptures();
            assertEquals(null, e.branchByName("Đơn hàng > button \"A\""));
            assertEquals(0, e.armedStagedAction().hits());

            // Now user clicks button A on the website -> real API arrives -> branch materializes automatically!
            byte[] btnAReq = "POST /api/v1/orders/approve HTTP/1.1\r\nHost: api.shop.test\r\nAuthorization: Bearer tokA\r\n\r\n{\"id\":9}"
                    .getBytes(StandardCharsets.UTF_8);
            e.onProxyMessage(new Engine.Message(svc, btnAReq, okResp, "https://api.shop.test/api/v1/orders/approve"));
            e.awaitCaptures();
            assertNotNull(e.branchByName("Đơn hàng > button \"A\""), "Branch must materialize when real API arrives");
            assertEquals("button", e.nodeTypeOf("Đơn hàng > button \"A\"").id());
            assertEquals(1, e.armedStagedAction().hits());
            assertEquals(1, e.groupsUnder("Đơn hàng > button \"A\"").size());

            // Disarm staged button and clean up hit staged actions
            assertTrue((Boolean) wb.act("stage-arm", Map.of("id", "")).get("ok"));
            assertEquals(null, e.armedStagedAction());
            assertTrue((Boolean) wb.act("stage-delete", Map.of("clearHit", true)).get("ok"));
            assertEquals(1, e.stagedActions().size()); // button "B" remains waiting

            // 2. Additive Temp Path mode: routes new Proxy APIs to "Temp Path" without disturbing activeBranch ("Đơn hàng")
            assertTrue((Boolean) wb.act("temp-mode", Map.of("on", true)).get("ok"));
            assertTrue(e.isTempPathMode());
            assertEquals("Đơn hàng", e.activeBranch().name(), "Temp Path must not overwrite user's selected branch");

            byte[] tempReq = "GET /api/v1/cart/summary HTTP/1.1\r\nHost: api.shop.test\r\nCookie: sid=123; theme=dark\r\n\r\n"
                    .getBytes(StandardCharsets.UTF_8);
            e.onProxyMessage(new Engine.Message(svc, tempReq, okResp, "https://api.shop.test/api/v1/cart/summary"));
            e.awaitCaptures();
            List<ApiGroup> inTemp = e.groupsUnder(Engine.TEMP_PATH_BRANCH);
            assertEquals(1, inTemp.size());
            int tempGid = inTemp.get(0).gid();

            Map<String, Object> sum1 = (Map<String, Object>) wb.read("summary", Map.of());
            assertEquals(Boolean.TRUE, sum1.get("tempPathMode"));
            assertEquals(1, ((Number) sum1.get("tempPathCount")).intValue());

            // Pick API from Temp Path and assign it into "Đơn hàng > link \"Giỏ hàng\""
            Map<String, Object> assignOk = wb.act("temp-assign", Map.of(
                    "ids", List.of(tempGid),
                    "target", "Đơn hàng",
                    "nodeType", "link",
                    "label", "Giỏ hàng",
                    "confirm", true));
            assertTrue((Boolean) assignOk.get("ok"));
            assertEquals(0, e.groupsUnder(Engine.TEMP_PATH_BRANCH).size());
            assertEquals("Đơn hàng > link \"Giỏ hàng\"", e.group(tempGid).branch());
            assertEquals("link", e.nodeTypeOf("Đơn hàng > link \"Giỏ hàng\"").id());
            assertFalse(e.group(tempGid).pending());

            // 3. Quick Proxy endpoint rule (from right-click context menu) & Live TopHeld summary
            Map<String, Object> quickGate = wb.act("gate-quick-rule", Map.of(
                    "host", "api.shop.test",
                    "path", "/api/v1/orders/approve?draft=1",
                    "method", "POST",
                    "effect", "FAKE_200"));
            assertTrue((Boolean) quickGate.get("ok"));
            assertEquals(ProxyGate.Scope.HOST_PATH, e.proxyGate().scope());
            assertEquals("/api/v1/orders/approve", e.proxyGate().path());
            assertEquals(ProxyGate.Effect.FAKE_200, e.proxyGate().effect());

            ProxyInterceptQueue.PendingRequest held = e.proxyQueue().enqueue(
                    svc, "POST", "/api/v1/pay", "https://api.shop.test/api/v1/pay",
                    "Đơn hàng", "Cổng chặn", null, btnAReq);
            Map<String, Object> sumHeld = (Map<String, Object>) wb.read("summary", Map.of());
            List<Map<String, Object>> topHeld = (List<Map<String, Object>>) sumHeld.get("topHeld");
            assertEquals(1, topHeld.size());
            assertTrue(String.valueOf(topHeld.get(0).get("request")).contains("Bearer tokA"),
                    "Live Intercept Bar must receive full unmasked raw request");
            assertTrue((Boolean) wb.act("held", Map.of("id", held.id(), "do", "later")).get("ok"));

            // 4. Fine-grained Role Studio: role-parse (cURL + splitCookies, JSON), clone, move, guest, scope, preview
            Map<String, Object> parsedCurl = wb.act("role-parse", Map.of(
                    "text", "curl 'https://api.shop.test/api/me' -H 'Authorization: Bearer secretJwt123' -b 'sid=abc; csrf=xyz' -H 'X-Tenant-Id: t9'",
                    "splitCookies", true));
            assertTrue((Boolean) parsedCurl.get("ok"));
            assertEquals("cURL", parsedCurl.get("kind"));
            List<Map<String, Object>> pHeaders = (List<Map<String, Object>>) parsedCurl.get("headers");
            assertEquals(4, pHeaders.size()); // Authorization, X-Tenant-Id, COOKIE_SET sid, COOKIE_SET csrf
            assertTrue(pHeaders.stream().anyMatch(h -> "COOKIE_SET".equals(h.get("mode")) && "sid".equals(h.get("name")) && "abc".equals(h.get("value"))));

            Map<String, Object> parsedJson = wb.act("role-parse", Map.of(
                    "text", "{\"data\":{\"access_token\":\"myRawUnmaskedToken999\"}}",
                    "splitCookies", false));
            assertTrue((Boolean) parsedJson.get("ok"));
            List<Map<String, Object>> jHeaders = (List<Map<String, Object>>) parsedJson.get("headers");
            assertEquals("Bearer myRawUnmaskedToken999", jHeaders.get(0).get("value"));

            // Save new role, add Guest role, clone role, move roles, apply branch role scope, and preview headers
            int baseRoles = e.roles().count();
            assertTrue((Boolean) wb.act("role-save", Map.of(
                    "index", -1,
                    "name", "91_Manager_Test",
                    "enabled", true,
                    "headers", pHeaders)).get("ok"));
            assertTrue((Boolean) wb.act("role-guest", Map.of("name", "99_Guest_Test")).get("ok"));
            assertTrue((Boolean) wb.act("role-clone", Map.of("index", baseRoles, "name", "92_Staff_Test")).get("ok"));
            assertEquals(baseRoles + 3, e.roles().count());
            assertEquals("92_Staff_Test", e.roles().all().get(baseRoles + 1).name());

            assertTrue((Boolean) wb.act("role-move", Map.of("index", baseRoles + 2, "delta", -1)).get("ok"));
            assertEquals("99_Guest_Test", e.roles().all().get(baseRoles + 1).name());

            assertTrue((Boolean) wb.act("role-scope", Map.of(
                    "roles", List.of("99_Guest_Test"),
                    "enable", false,
                    "scope", "BRANCH",
                    "targets", List.of("Đơn hàng"),
                    "applyExisting", true)).get("ok"));
            assertFalse(e.branchRules().isEmpty());

            Map<String, Object> prev = wb.act("role-preview", Map.of(
                    "id", tempGid,
                    "headers", pHeaders));
            assertTrue((Boolean) prev.get("ok"));
            String afterReq = String.valueOf(prev.get("after"));
            assertTrue(afterReq.contains("Authorization: Bearer secretJwt123"));
            assertTrue(afterReq.contains("sid=abc"));
            assertTrue(afterReq.contains("csrf=xyz"));
            assertTrue(afterReq.contains("theme=dark"), "COOKIE_SET must preserve unrelated cookies on the request");
        } finally {
            SwingUtilities.invokeAndWait(ui::dispose);
            e.close();
        }
    }
}
