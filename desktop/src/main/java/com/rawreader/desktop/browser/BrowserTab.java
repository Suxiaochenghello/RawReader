package com.rawreader.desktop.browser;

import com.rawreader.desktop.AppContext;
import com.rawreader.desktop.ui.BrowserFrame;
import org.cef.CefClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefContextMenuParams;
import org.cef.callback.CefMenuModel;
import org.cef.handler.CefContextMenuHandler;
import org.cef.handler.CefDisplayHandler;
import org.cef.handler.CefLifeSpanHandler;
import org.cef.handler.CefLoadHandler;
import org.cef.network.CefRequest;

import javax.swing.SwingUtilities;
import java.awt.Component;

/** 一个标签页：独立的 CefClient + CefBrowser，标题/地址通过回调同步给 BrowserFrame。 */
public final class BrowserTab {
    public final BrowserFrame owner;
    public final String cardName;
    public final CefBrowser browser;
    public final Component uiComponent;
    public volatile String title = "新标签页";
    public volatile String url = "";

    public BrowserTab(BrowserFrame owner, AppContext ctx, String cardName, String initialUrl) {
        this.owner = owner;
        this.cardName = cardName;
        CefClient client = ctx.cefApp.createClient();

        client.addContextMenuHandler(new CefContextMenuHandler() {
            @Override
            public void onBeforeContextMenu(CefBrowser b, CefFrame f, CefContextMenuParams params, CefMenuModel model) {
                model.clear();
                model.addItem(1000, "后退");
                model.addItem(1001, "前进");
                model.addItem(1002, "重新加载");
                model.addSeparator();
                model.addItem(1003, "复制页面地址");
            }

            @Override
            public boolean onContextMenuCommand(CefBrowser b, CefFrame f, CefContextMenuParams params, int commandId, int eventFlags) {
                switch (commandId) {
                    case 1000:
                        b.goBack();
                        return true;
                    case 1001:
                        b.goForward();
                        return true;
                    case 1002:
                        b.reload();
                        return true;
                    case 1003:
                        owner.copyToClipboard(b.getURL());
                        return true;
                    default:
                        return false;
                }
            }

            @Override
            public void onContextMenuDismissed(CefBrowser b, CefFrame f) {
            }
        });

        client.addDisplayHandler(new CefDisplayHandler() {
            @Override
            public void onAddressChange(CefBrowser b, CefFrame f, String address) {
                if (f != null && f.isMain()) {
                    url = address == null ? "" : address;
                    SwingUtilities.invokeLater(() -> owner.onAddressChanged(BrowserTab.this, url));
                }
            }

            @Override
            public void onTitleChange(CefBrowser b, String newTitle) {
                title = (newTitle == null || newTitle.trim().isEmpty()) ? "新标签页" : newTitle.trim();
                SwingUtilities.invokeLater(() -> owner.onTitleChanged(BrowserTab.this, title));
            }

            @Override
            public void onFullscreenModeChange(CefBrowser b, boolean fullscreen) {
            }

            @Override
            public boolean onTooltip(CefBrowser b, String text) {
                return false;
            }

            @Override
            public void onStatusMessage(CefBrowser b, String value) {
                SwingUtilities.invokeLater(() -> owner.onStatusMessage(value));
            }

            @Override
            public boolean onConsoleMessage(CefBrowser b, CefSettings.LogSeverity level, String message, String source, int line) {
                return false;
            }

            @Override
            public boolean onCursorChange(CefBrowser b, int cursorType) {
                return false;
            }
        });

        client.addLifeSpanHandler(new CefLifeSpanHandler() {
            @Override
            public boolean onBeforePopup(CefBrowser b, CefFrame f, String targetUrl, String targetFrameName) {
                if (targetUrl != null && !targetUrl.isEmpty()) {
                    SwingUtilities.invokeLater(() -> owner.newTab(targetUrl));
                }
                return true; // 新窗口一律转到新标签页
            }

            @Override
            public void onAfterCreated(CefBrowser b) {
            }

            @Override
            public void onAfterParentChanged(CefBrowser b) {
            }

            @Override
            public boolean doClose(CefBrowser b) {
                return false;
            }

            @Override
            public void onBeforeClose(CefBrowser b) {
            }
        });

        client.addLoadHandler(new CefLoadHandler() {
            @Override
            public void onLoadingStateChange(CefBrowser b, boolean isLoading, boolean canGoBack, boolean canGoForward) {
                SwingUtilities.invokeLater(() -> owner.onLoadingChanged(BrowserTab.this, isLoading, canGoBack, canGoForward));
            }

            @Override
            public void onLoadStart(CefBrowser b, CefFrame f, CefRequest.TransitionType transitionType) {
            }

            @Override
            public void onLoadEnd(CefBrowser b, CefFrame f, int httpStatusCode) {
            }

            @Override
            public void onLoadError(CefBrowser b, CefFrame f, ErrorCode errorCode, String errorText, String failedUrl) {
                SwingUtilities.invokeLater(() -> owner.onStatusMessage("加载出错: " + errorText));
            }
        });

        this.browser = client.createBrowser(initialUrl, false, false);
        this.uiComponent = browser.getUIComponent();
    }
}
