package com.rawreader.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.Toast;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.client.RrpUrl;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** Android 浏览器风格主界面：标签条 + 地址栏 + WebView（rr:// 资源全部走 RRP）。 */
public class MainActivity extends Activity {
    private static final String FAKE_ORIGIN = "https://rr.local";
    private static final String FAKE_HOST = "rr.local";

    private AppRuntime rt;
    private LinearLayout tabContainer;
    private EditText addressBar;
    private FrameLayout content;
    private final List<Tab> tabs = new ArrayList<>();
    private Tab active;
    private int tabSeq = 0;

    private static final class Tab {
        int id;
        WebView web;
        Button tabButton;
        volatile String title = "新标签页";
        volatile String url = "";
        volatile String baseRrp = "";   // 形如 rr://host:port 或 rr+udp://host:port
        volatile String scheme = "tcp";
        volatile String host = "";
        volatile int port = 9527;
        final List<String> history = new ArrayList<>();
        int histIndex = -1;
        int loadToken = 0;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rt = AppRuntime.get(this);
        setContentView(R.layout.activity_main);
        tabContainer = findViewById(R.id.tabContainer);
        addressBar = findViewById(R.id.addressBar);
        content = findViewById(R.id.content);

        findViewById(R.id.btnNewTab).setOnClickListener(v -> {
            newWelcomeTab();
            addressBar.requestFocus();
        });
        findViewById(R.id.btnGo).setOnClickListener(v -> navigateFromAddressBar());
        addressBar.setOnEditorActionListener((v, actionId, event) -> {
            navigateFromAddressBar();
            return true;
        });
        findViewById(R.id.btnBack).setOnClickListener(v -> goBackTab());
        findViewById(R.id.btnForward).setOnClickListener(v -> goForwardTab());
        findViewById(R.id.btnReload).setOnClickListener(v -> reloadTab());
        findViewById(R.id.btnSites).setOnClickListener(v -> startActivity(new Intent(this, SitesActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        findViewById(R.id.btnTransfer).setOnClickListener(v -> {
            Intent i = new Intent(this, TransferActivity.class);
            if (active != null && !active.url.isEmpty()) i.putExtra("url", active.url);
            startActivity(i);
        });

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 9);
            } catch (Exception ignored) {
            }
        }
        newWelcomeTab();
    }

    private void navigateFromAddressBar() {
        if (active == null) return;
        String raw = addressBar.getText().toString().trim();
        if (raw.isEmpty()) return;
        String target;
        if (raw.startsWith("rr://") || raw.startsWith("rr+tcp://") || raw.startsWith("rr+udp://")) {
            target = raw;
        } else if (raw.contains("://")) {
            toast("只支持 rr:// 地址（不使用 HTTP）");
            return;
        } else if (raw.startsWith("/") && !active.baseRrp.isEmpty()) {
            target = active.baseRrp + raw;
        } else {
            target = "rr://" + raw;
        }
        loadPage(active, target, true);
    }

    // ---------------- 标签页 ----------------

    private WebView createWebView() {
        WebView w = new WebView(this);
        w.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setBlockNetworkLoads(false);
        w.setBackgroundColor(Color.WHITE);
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                Tab t = tabOf(view);
                if (t != null && title != null && !title.trim().isEmpty()) {
                    t.title = title.trim();
                    refreshTabButton(t);
                }
            }
        });
        w.setWebViewClient(new TabClient());
        return w;
    }

    private final class TabClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Tab t = tabOf(view);
            if (t == null) return true;
            Uri uri = request.getUrl();
            String u = uri == null ? "" : uri.toString();
            if (u.startsWith("https://" + FAKE_HOST + "/") || u.startsWith("http://" + FAKE_HOST + "/")) {
                String path = uri.getPath() == null || uri.getPath().isEmpty() ? "/" : uri.getPath();
                if (uri.getEncodedQuery() != null) { /* 页面路由把 query 作为路径一部分忽略，不参与 RRP 请求 */ }
                if (t.baseRrp.isEmpty()) return true;
                loadPage(t, t.baseRrp + path, true);
                return true;
            }
            if (RrpUrl.isRrpUrl(u)) {
                loadPage(t, u, true);
                return true;
            }
            if (u.startsWith("about:") || u.startsWith("data:") || u.startsWith("javascript:")) return false;
            toast("不支持 HTTP 访问，请使用 rr:// 地址");
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Tab t = tabOf(view);
            Uri uri = request.getUrl();
            if (t == null || uri == null) return blocked("no-tab");
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!FAKE_HOST.equals(host)) return blocked("外部网络资源已拦截（不使用 HTTP）");
            String path = uri.getPath();
            if (path == null || path.isEmpty()) path = "/";
            if (t.baseRrp.isEmpty()) return blocked("当前是起始页，没有站点");
            if (!"GET".equalsIgnoreCase(request.getMethod())) {
                return simpleResponse(405, "Method Not Allowed", "当前版本只支持 GET 资源请求");
            }
            try {
                RrpClient c = rt.clientFor(t.scheme, t.host, t.port);
                RrpClient.Response r = c.get(path);
                String mime = r.mime == null ? "application/octet-stream" : r.mime;
                int semi = mime.indexOf(';');
                String bare = semi > 0 ? mime.substring(0, semi).trim() : mime;
                return new WebResourceResponse(bare, "utf-8", r.status, reasonOf(r.status),
                        new HashMap<>(), new ByteArrayInputStream(r.body == null ? new byte[0] : r.body));
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                return simpleResponse(502, "Bad Gateway", "RRP 请求失败：" + msg);
            }
        }
    }

    private WebResourceResponse blocked(String why) {
        return simpleResponse(403, "Forbidden", why);
    }

    private WebResourceResponse simpleResponse(int status, String reason, String text) {
        byte[] body = ("<!doctype html><meta charset=\"utf-8\"><body style=\"font-family:sans-serif;padding:28px;color:#334155\"><h3>"
                + esc(reason) + "</h3><p>" + esc(text) + "</p></body>").getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse("text/html", "utf-8", status, reason, new HashMap<>(), new ByteArrayInputStream(body));
    }

    private static String reasonOf(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            default:
                return "Status " + status;
        }
    }

    private Tab tabOf(WebView w) {
        for (Tab t : tabs) {
            if (t.web == w) return t;
        }
        return null;
    }

    private void newWelcomeTab() {
        final Tab t = new Tab();
        t.id = ++tabSeq;
        t.web = createWebView();
        t.tabButton = new Button(this);
        t.tabButton.setAllCaps(false);
        t.tabButton.setTextSize(12);
        t.tabButton.setSingleLine(true);
        t.tabButton.setPadding(24, 0, 24, 0);
        t.tabButton.setText("新标签页");
        t.tabButton.setOnClickListener(v -> switchTab(t));
        t.tabButton.setOnLongClickListener(v -> {
            closeTab(t);
            return true;
        });

        tabs.add(t);
        content.addView(t.web);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = 4;
        tabContainer.addView(t.tabButton, lp);

        t.web.loadDataWithBaseURL(FAKE_ORIGIN + "/", welcomeHtml, "text/html", "utf-8", null);
        switchTab(t);
        refreshTabButton(t);
    }

    private void loadPage(final Tab t, final String rrUrl, final boolean pushHistory) {
        final RrpUrl u;
        try {
            u = RrpUrl.parse(rrUrl);
        } catch (Exception e) {
            toast("地址无效：" + e.getMessage());
            return;
        }
        t.scheme = u.scheme;
        t.host = u.host;
        t.port = u.port;
        t.baseRrp = ("udp".equals(u.scheme) ? "rr+udp://" : "rr://") + (u.host.contains(":") ? "[" + u.host + "]" : u.host) + ":" + u.port;
        t.url = rrUrl;
        if (pushHistory) {
            while (t.history.size() > t.histIndex + 1) t.history.remove(t.history.size() - 1);
            t.history.add(rrUrl);
            t.histIndex = t.history.size() - 1;
        }
        final int token = ++t.loadToken;
        if (t == active) addressBar.setText(rrUrl);
        final String path = u.path;
        new Thread(() -> {
            String html;
            String mime = "text/html";
            int status = 200;
            try {
                RrpClient c = rt.clientFor(u.scheme, u.host, u.port);
                RrpClient.Response r = c.get(path);
                status = r.status;
                mime = r.mime == null ? "text/html" : r.mime;
                byte[] body = r.body == null ? new byte[0] : r.body;
                if (status != 200) {
                    html = errorHtml("页面加载失败（" + status + "）", "服务端返回状态码 " + status, null);
                } else if (isTextLike(mime)) {
                    html = new String(body, StandardCharsets.UTF_8);
                } else {
                    html = errorHtml("二进制资源", "该地址不是网页（" + mime + "），请在【传输】里用下载功能保存。", null);
                }
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                String hint = null;
                if (msg.contains("auth") || msg.contains("认证") || msg.contains("挑战")) {
                    hint = "站点开启了“需要私钥访问”。请到【设置】填写该站点的客户端私钥，并把客户端公钥加入服务端的允许列表。";
                }
                html = errorHtml("无法加载页面", "RRP 请求失败：" + msg, hint);
            }
            final String finalHtml = html;
            runOnUiThread(() -> {
                if (t.loadToken != token || !tabs.contains(t)) return;
                t.web.loadDataWithBaseURL(FAKE_ORIGIN + "/", finalHtml, "text/html", "utf-8", null);
                refreshTabButton(t);
            });
        }, "rrp-load").start();
    }

    private static boolean isTextLike(String mime) {
        String m = mime.toLowerCase(Locale.ROOT);
        return m.startsWith("text/") || m.contains("html") || m.contains("json") || m.contains("xml") || m.contains("javascript");
    }

    private String errorHtml(String title, String detail, String hint) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>" + esc(title) + "</title></head>"
                + "<body style=\"font-family:system-ui,sans-serif;padding:24px;color:#1e293b;background:#f8fafc\">"
                + "<div style=\"background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:20px 18px\">"
                + "<h2 style=\"margin:0 0 10px;font-size:20px\">" + esc(title) + "</h2>"
                + "<p style=\"line-height:1.7;color:#334155;word-break:break-all\">" + esc(detail) + "</p>"
                + (hint == null ? "" : "<p style=\"line-height:1.7;color:#0f766e\">" + esc(hint) + "</p>")
                + "<p style=\"color:#94a3b8;font-size:12px\">检查地址、端口、FRP 映射、网络以及凭据设置。</p>"
                + "</div></body></html>";
    }

    private void switchTab(Tab t) {
        if (t == null || !tabs.contains(t)) return;
        active = t;
        for (Tab x : tabs) {
            x.web.setVisibility(x == t ? View.VISIBLE : View.GONE);
        }
        for (Tab x : tabs) {
            x.tabButton.setBackgroundColor(x == t ? Color.WHITE : Color.TRANSPARENT);
            x.tabButton.setTextColor(x == t ? Color.parseColor("#0F172A") : Color.parseColor("#475569"));
        }
        addressBar.setText(t.url == null ? "" : t.url);
        refreshTabButton(t);
    }

    private void refreshTabButton(Tab t) {
        if (t.tabButton == null) return;
        String label = t.title == null || t.title.isEmpty() ? "新标签页" : t.title;
        if (label.length() > 9) label = label.substring(0, 8) + "…";
        t.tabButton.setText(label);
        // 把当前标签滚动到可见区域
        if (tabContainer != null && t.tabButton.getParent() != null) {
            try {
                tabContainer.requestChildFocus(t.tabButton, t.tabButton);
            } catch (Exception ignored) {
            }
        }
    }

    private void closeTab(Tab t) {
        if (!tabs.contains(t)) return;
        if (tabs.size() == 1) {
            // 保留最后一个标签页，重置为起始页
            t.title = "新标签页";
            t.url = "";
            t.baseRrp = "";
            t.history.clear();
            t.histIndex = -1;
            t.loadToken++;
            t.web.loadDataWithBaseURL(FAKE_ORIGIN + "/", welcomeHtml, "text/html", "utf-8", null);
            addressBar.setText("");
            refreshTabButton(t);
            return;
        }
        int idx = tabs.indexOf(t);
        tabs.remove(t);
        content.removeView(t.web);
        try {
            t.web.destroy();
        } catch (Exception ignored) {
        }
        tabContainer.removeView(t.tabButton);
        if (active == t) {
            switchTab(tabs.get(Math.max(0, idx - 1)));
        }
    }

    private void goBackTab() {
        if (active == null) return;
        if (active.histIndex > 0) {
            active.histIndex--;
            loadPage(active, active.history.get(active.histIndex), false);
        } else {
            toast("没有上一页");
        }
    }

    private void goForwardTab() {
        if (active == null) return;
        if (active.histIndex < active.history.size() - 1) {
            active.histIndex++;
            loadPage(active, active.history.get(active.histIndex), false);
        } else {
            toast("没有下一页");
        }
    }

    private void reloadTab() {
        if (active == null) return;
        if (active.url == null || active.url.isEmpty()) {
            newWelcomeTab();
            closeTab(active);
        } else {
            loadPage(active, active.url, false);
        }
    }

    @Override
    public void onBackPressed() {
        if (active != null && active.histIndex > 0) {
            goBackTab();
            return;
        }
        if (tabs.size() > 1 && active != null) {
            closeTab(active);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final String welcomeHtml = "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>RawReader 起始页</title>"
            + "<style>body{margin:0;font-family:system-ui,sans-serif;background:#f1f5f9;color:#0f172a}"
            + ".wrap{padding:26px 18px}.badge{display:inline-block;font-size:11px;letter-spacing:.1em;color:#2563eb;border:1px solid #93c5fd;border-radius:999px;padding:2px 10px}"
            + "h1{font-size:24px;margin:14px 0 6px}p{line-height:1.7;color:#334155;font-size:14px}"
            + ".card{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:14px 16px;margin:12px 0}"
            + "code{background:#f1f5f9;border:1px solid #e2e8f0;border-radius:5px;padding:1px 6px;color:#1d4ed8;font-size:12px}"
            + "li{line-height:1.9;color:#334155;font-size:14px}</style></head><body><div class=\"wrap\">"
            + "<div class=\"badge\">RAWREADER · RRP</div><h1>RawReader</h1>"
            + "<p>基于自定义 RRP 协议的浏览器：无 HTTP，全程 AES-256-GCM 加密，握手使用 ML-KEM-768 + X25519 与 ML-DSA-65 + Ed25519。</p>"
            + "<div class=\"card\"><b>使用步骤</b><ul>"
            + "<li>顶部地址栏输入 <code>rr://主机:端口/</code>（UDP 写 <code>rr+udp://</code>）后回车</li>"
            + "<li>底部【站点】：客户端内建站（快速 / 自定义目录），一键开服</li>"
            + "<li>底部【设置】：站点凭据字典（私钥 / 服务端公钥），支持生成密钥对</li>"
            + "<li>底部【传输】：上传 / 下载文件（上传的文件在 <code>/uploads/文件名</code>）</li>"
            + "<li>标签条：长按标签可关闭</li></ul></div></div></body></html>";
}
