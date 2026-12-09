package themythofcrawl.burp;

import java.awt.Component;
import java.lang.reflect.Method;

import javax.swing.SwingUtilities;

import burp.api.montoya.BurpExtension;
import burp.api.montoya.MontoyaApi;
import burp.api.montoya.http.handler.RequestToBeSentAction;
import burp.api.montoya.http.message.responses.HttpResponse;
import themythofcrawl.app.Engine;
import themythofcrawl.app.Prefs;
import themythofcrawl.core.ProxyInterceptQueue;
import themythofcrawl.core.Text;
import themythofcrawl.rolereq.RoleRules;
import themythofcrawl.store.FileStorage;
import themythofcrawl.store.Workspaces;
import themythofcrawl.ui.MainPanel;

/** Burp entry point (Montoya API). */
public final class Extension implements BurpExtension {
    public static final String VERSION = "16.15-beta";

    private static final Method SPOOF_METHOD = resolveStaticMethod(
            RequestToBeSentAction.class, "spoof", HttpResponse.class);
    private static final Method DROP_METHOD = resolveStaticMethod(
            RequestToBeSentAction.class, "drop");

    /** True when the host Burp Suite Montoya runtime supports {@code RequestToBeSentAction.spoof(HttpResponse)}. */
    public static boolean supportsSpoof() {
        return SPOOF_METHOD != null;
    }

    /** True when the host Burp Suite Montoya runtime supports {@code RequestToBeSentAction.drop()}. */
    public static boolean supportsHttpDrop() {
        return DROP_METHOD != null;
    }

    private static Method resolveStaticMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            return owner.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static RequestToBeSentAction invokeSpoof(HttpResponse response) {
        if (SPOOF_METHOD == null || response == null) {
            return null;
        }
        try {
            Object res = SPOOF_METHOD.invoke(null, response);
            return res instanceof RequestToBeSentAction act ? act : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static RequestToBeSentAction invokeDrop() {
        if (DROP_METHOD == null) {
            return null;
        }
        try {
            Object res = DROP_METHOD.invoke(null);
            return res instanceof RequestToBeSentAction act ? act : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    public void initialize(MontoyaApi api) {
        api.extension().setName(Text.EXT_NAME);
        Prefs prefs = MontoyaPrefs.of(api.persistence().preferences());
        Prefs project = null;
        try {
            project = MontoyaPrefs.of(api.persistence().extensionData());
        } catch (RuntimeException ignored) {
            // Community edition / temporary project: no project storage
        }
        Engine engine = new Engine(new MontoyaBridge(api), prefs, RoleRules.INSTANCE);
        Workspaces workspaces = new Workspaces(prefs, project, safeFilename(api));
        // V_12.9: a recent list outside Burp's settings, so removing / re-adding the jar never loses the workspace
        workspaces.useRecentFile(Workspaces.defaultRecentFile());
        String projectId = projectId(api);
        String projectName = new MontoyaUiHost(api).projectName();
        try {
            FileStorage st = workspaces.start(projectId, projectName);
            engine.open(st);
            // V_11.6: a workspace of ANOTHER Burp project is only a guess: not linked until the user confirms it
            if (workspaces.lastStartReason() != Workspaces.StartReason.LAST_ANY) {
                workspaces.remember(projectId, st);
            }
        } catch (RuntimeException e) {
            api.logging().logToError(Text.EXT_NAME + ": không mở được workspace (" + e + "), dữ liệu chỉ nằm trong bộ nhớ.");
        }

        MainPanel[] panel = new MainPanel[1];
        String[] loadLine = new String[1];
        Runnable build = () -> {
            panel[0] = new MainPanel(engine, workspaces, new MontoyaUiHost(api), projectId);
            api.userInterface().registerSuiteTab(Text.EXT_NAME, panel[0].root());
            loadLine[0] = themythofcrawl.ui.Diagnostics.loadLogLine();
            SwingUtilities.invokeLater(() -> panel[0].askAboutGuessedProject());
        };
        try {
            SwingUtilities.invokeAndWait(build);
        } catch (Exception e) {
            api.logging().logToError(Text.EXT_NAME + ": lỗi dựng giao diện: " + e);
        }

        // V_12.8: every handler is its own class; initialize() only wires them (composition root)
        java.util.function.Consumer<String> errorLog = api.logging()::logToError;
        ProxyGateHandler gate = new ProxyGateHandler(engine, new MontoyaGateActions(), errorLog);
        api.proxy().registerRequestHandler(gate);
        api.http().registerHttpHandler(new SpoofHttpHandler(gate, errorLog));
        api.proxy().registerResponseHandler(new ProxyCaptureHandler(engine, gate, errorLog));
        api.userInterface().registerContextMenuItemsProvider(new CloneMenuProvider(engine, () -> dialogParent(api, panel[0]), () -> panel[0]));

        api.extension().registerUnloadingHandler(() -> {
            // free every held browser request first, then stop every JCrawl thread (BApp: unload leaves nothing behind)
            engine.proxyQueue().releaseAll(ProxyInterceptQueue.ResolutionKind.DROP);
            gate.close();
            if (panel[0] != null) {
                panel[0].dispose();
            }
            engine.close();
        });
        engine.log(loadLine[0] != null ? loadLine[0] : themythofcrawl.ui.Diagnostics.loadLogLine(), null);
    }

    /** Burp's main window as the parent of dialogs (BApp: dialogs belong to the Burp frame), else the JCrawl tab. */
    static Component dialogParent(MontoyaApi api, MainPanel panel) {
        try {
            Component frame = api.userInterface().swingUtils().suiteFrame();
            if (frame != null) {
                return frame;
            }
        } catch (RuntimeException ignored) {
            // headless / older Burp
        }
        return panel == null ? null : panel.root();
    }

    private static String safeFilename(MontoyaApi api) {
        try {
            return api.extension().filename();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String projectId(MontoyaApi api) {
        try {
            return api.project().id();
        } catch (RuntimeException e) {
            return "default";
        }
    }
}
