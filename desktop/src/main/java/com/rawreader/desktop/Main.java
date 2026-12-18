package com.rawreader.desktop;

import com.rawreader.desktop.browser.RrpSchemeHandler;
import com.rawreader.desktop.ui.BrowserFrame;
import com.rawreader.desktop.ui.Dialogs;
import me.friwi.jcefmaven.CefAppBuilder;
import me.friwi.jcefmaven.MavenCefAppHandlerAdapter;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.callback.CefSchemeRegistrar;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.EventQueue;
import java.awt.Toolkit;
import java.io.File;

/**
 * Windows 桌面端入口：初始化 JCEF（注册 rr:// 自定义 scheme）后打开浏览器外壳。
 * 注意：jcefmaven 的 build() 只做预初始化，真正的 CEF 初始化发生在第一次 createClient()，
 * 因此 scheme handler factory 必须在 onContextInitialized 里注册（或 createClient 之后再注册）。
 */
public final class Main {
    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        final AppContext ctx = new AppContext();
        try {
            CefAppBuilder builder = new CefAppBuilder();
            File bundled = findBundledJcef();
            builder.setInstallDir(bundled != null ? bundled : new File(ctx.dataDir, "jcef-bundle"));
            builder.setAppHandler(new MavenCefAppHandlerAdapter() {
                @Override
                public void onRegisterCustomSchemes(CefSchemeRegistrar registrar) {
                    // rr:// 注册为标准、安全、支持 fetch 的自定义 scheme
                    registrar.addCustomScheme("rr", true, false, false, true, true, false, true);
                }

                @Override
                public void onContextInitialized() {
                    if (ctx.cefApp != null) {
                        ctx.cefApp.registerSchemeHandlerFactory("rr", "", new RrpSchemeHandler(ctx));
                    }
                }
            });
            CefApp app = builder.build();
            ctx.cefApp = app;
            // 触发真正的 CEF 初始化（同步），onContextInitialized 中完成 rr:// handler 注册
            ctx.warmClient = app.createClient();
        } catch (Throwable t) {
            String msg = "JCEF 内嵌浏览器内核初始化失败：\n" + t + "\n\n首次运行会自动下载 Chromium 原生包到：\n"
                    + new File(ctx.dataDir, "jcef-bundle") + "\n请检查网络后重试。";
            System.err.println(msg);
            t.printStackTrace();
            try {
                Dialogs.error(null, "RawReader 启动失败", msg);
            } catch (Throwable ignored) {
            }
            return;
        }
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                ctx.shutdown();
            } catch (Throwable ignored) {
            }
        }));
        SwingUtilities.invokeLater(() -> {
            // 用兜底事件队列替换默认队列：丢弃 Windows 输入法适配层的 InvocationEvent（JDK-8305479）
            try {
                EventQueue queue = Toolkit.getDefaultToolkit().getSystemEventQueue();
                queue.push(new SafeEventQueue());
            } catch (Throwable ignored) {
            }
            BrowserFrame frame = new BrowserFrame(ctx);
            frame.setVisible(true);
        });
    }

    /**
     * 优先使用随发布包内置的 JCEF 内核（exe 同目录 / 当前目录下的 jcef-bundle，需带 install.lock 与 build_meta.json），
     * 找不到时返回 null，退回应用数据目录由 jcefmaven 联网下载。
     */
    private static File findBundledJcef() {
        java.util.List<File> candidates = new java.util.ArrayList<>();
        String override = System.getProperty("rawreader.jcef.dir");
        if (override != null && !override.trim().isEmpty()) candidates.add(new File(override.trim()));
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isEmpty()) {
            File exe = new File(appPath).getAbsoluteFile();
            File dir = exe.getParentFile();
            if (dir != null) {
                candidates.add(new File(dir, "jcef-bundle"));
                if (dir.getParentFile() != null) candidates.add(new File(dir.getParentFile(), "jcef-bundle"));
            }
        }
        candidates.add(new File("jcef-bundle"));
        candidates.add(new File(System.getProperty("user.dir", "."), "jcef-bundle"));
        for (File d : candidates) {
            if (new File(d, "install.lock").isFile() && new File(d, "build_meta.json").isFile()) {
                System.out.println("RawReader: using bundled JCEF at " + d.getAbsolutePath());
                return d;
            }
        }
        return null;
    }
}
