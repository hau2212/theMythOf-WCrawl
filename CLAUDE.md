# CLAUDE.md

Guidance for Claude Code (claude.ai/code) working in this repository.

theMythOf-JCrawl is a Burp Suite extension (Montoya API) for crawling a web app by feature: it captures browser
traffic into a tree of branches ("nhánh") and APIs, replays every API per role, holds action requests at a Proxy
gate until the user decides, and keeps an Excel / project workbook in step with a team and a tracking server.
The UI and every user-facing string are Vietnamese.

## Commands

```bash
./gradlew build          # compile, all tests, jar + verifyJar (no Montoya class bundled)
./gradlew test --tests 'themythofcrawl.burp.V128GateTest'   # one test class
./gradlew jar            # build/libs/theMythOf-JCrawl.jar, load it in Burp: Extensions > Add
```

UI screenshots outside Burp (Xvfb): `java -Donly=<tab index | rename | prj...> -cp <classes+test classes+flatlaf+montoya>
themythofcrawl.ui.UiPreview <outDir>`; `-Dlaf=com.formdev.flatlaf.FlatDarkLaf` for the dark theme.

## Architecture

- `burp/` is the only package that talks to Burp. `Extension.initialize()` is the composition root: it builds the
  `Engine`, the UI on the EDT, and registers one class per hook: `ProxyGateHandler` (Proxy requests, the gate),
  `SpoofHttpHandler`, `ProxyCaptureHandler`, `CloneMenuProvider`; the unloading handler stops every thread.
  `MontoyaBridge` is the only place that sends through Burp's HTTP client.
- `app/Engine` is the core (capture, branches, replay per role, held requests, logging). It reaches Burp only
  through the `Bridge` interface, so it is tested with a stub bridge.
- `core/` pure rules and helpers (Config, Hierarchy, ProxyInterceptQueue, ForwardDeliveryGuard, BranchColors...).
- `ui/` Swing UI (`MainPanel` + one class per tab) using Linear/Vercel minimalist Design System tokens from
  `ui/theme/Theme` (compact header `<= 1100px`, 6–10 px radii, calm tree rows).
- `web/` WCrawl web UI (beta, V_16.12): `WebServer` (JDK HttpServer on 127.0.0.1, threads `JCrawl-web-N`), `WebGuard`
  (Host / secret cookie / Origin + `X-WCrawl` checks), `WebModel`; `ui/WebBridge` implements full bidirectional sync
  with `Engine` (fast state reads/mutations on the EDT; blocking `composer-send`, `server-patch`, and file reads on the
  `JCrawl-web-N` thread). Static UI in `src/main/resources/web/` (plain JS, zero build step, zero external URLs,
  untrusted HTTP content rendered only via `textContent`). Full request/role/server values are shown unmasked locally
  on `127.0.0.1` for the owner's personal debugging.
- `project/`, `collab/`, `server/`, `excel/` team project, Google Sheet / shared folder sync, tracking server,
  Excel read/write. `store/` workspaces on disk.

## Rules (see docs/STANDARDS.md for the why)

- Nothing slow on the EDT or in a Proxy / HTTP handler. Network, disk and Excel work go to a named background
  thread or a `SwingWorker`; the result comes back with `SwingUtilities.invokeLater`. The one documented exception
  is the "Hỏi tôi trước" wait in `ProxyGateHandler` (bounded by `Config.heldWaitMinutes`).
- Every thread is named `JCrawl-...` and is stopped on unload (`ExtensionLoadTest` checks it).
- Montoya static factories (`ProxyRequestReceivedAction.drop()`...) need a running Burp: put them behind a seam
  (`ProxyGateHandler.Actions`) and test with JDK `Proxy` fakes. Never use `burp.api.montoya.internal`.
- Montoya is `compileOnly`; the jar must not bundle it (`verifyJar`).
- UI sources: no `new Color(`, no `Palette.`, no FlatLaf imports, no literal symbols/emoji (`ThemeContrastTest`),
  no banned terms (`V93TermsTest`). Dialogs are owned by the Burp window (`Ui.ownerWindow(root)` /
  `swingUtils().suiteFrame()`).
- Keep logic unchanged when restructuring; every behaviour change gets a test named after the version (`V128...`).
- Secrets: the tracking token never goes to files, logs, exports or the Google Sheet. Tests use synthetic data only,
  never a real client round.

## Versioning and release

- `version.properties` (`versionName`, `releaseTag` `V_<major>.<minor>`, `jarName`), `Extension.VERSION`,
  `ui/Diagnostics.VERSION` must agree (tests check it).
- An architecture change bumps the MAJOR number; a feature or a fix bumps the MINOR number.
- Merging a PR into `main` makes CI (`.github/workflows/build.yml`) build, test and publish the release for the tag.
- Each version has a plan in `docs/V<major>_<minor>_PLAN.md` written before the work.
