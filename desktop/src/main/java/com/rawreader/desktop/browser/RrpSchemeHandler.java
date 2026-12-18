package com.rawreader.desktop.browser;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.client.RrpUrl;
import com.rawreader.core.util.RrpException;
import com.rawreader.desktop.AppContext;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.callback.CefCallback;
import org.cef.callback.CefResourceReadCallback;
import org.cef.callback.CefResourceSkipCallback;
import org.cef.callback.CefSchemeHandlerFactory;
import org.cef.handler.CefResourceHandler;
import org.cef.misc.BoolRef;
import org.cef.misc.IntRef;
import org.cef.misc.LongRef;
import org.cef.misc.StringRef;
import org.cef.network.CefRequest;
import org.cef.network.CefResponse;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * JCEF 自定义 scheme rr:// 的处理器：页面及所有子资源请求都交给 core 的 RRP 客户端取回，
 * 不经过任何 HTTP 网络访问；返回内容直接流给 Chromium 内核。
 */
public final class RrpSchemeHandler implements CefSchemeHandlerFactory {
    private final AppContext ctx;

    public RrpSchemeHandler(AppContext ctx) {
        this.ctx = ctx;
    }

    @Override
    public CefResourceHandler create(CefBrowser browser, CefFrame frame, String schemeName, CefRequest request) {
        return new Handler(ctx, request.getURL(), request.getMethod());
    }

    static final class Handler implements CefResourceHandler {
        private final AppContext ctx;
        private final String url;
        private final String method;
        private final AtomicBoolean started = new AtomicBoolean();
        private volatile byte[] body = new byte[0];
        private volatile String mime = "text/html; charset=utf-8";
        private volatile int status = 502;
        private int pos = 0;

        Handler(AppContext ctx, String url, String method) {
            this.ctx = ctx;
            this.url = url;
            this.method = method == null ? "GET" : method;
        }

        private void begin(CefCallback callback) {
            if (started.compareAndSet(false, true)) {
                Thread t = new Thread(() -> {
                    fetch();
                    try {
                        callback.Continue();
                    } catch (Exception ignored) {
                    }
                }, "rrp-resource-" + url);
                t.setDaemon(true);
                t.start();
            }
        }

        private void fetch() {
            try {
                RrpUrl u = RrpUrl.parse(url);
                if (!"GET".equalsIgnoreCase(method)) {
                    status = 405;
                    mime = "text/html; charset=utf-8";
                    body = page("405", "该方法暂不支持", "当前版本只支持读取资源（GET）。").getBytes(StandardCharsets.UTF_8);
                    return;
                }
                RrpClient client = ctx.clientFor(u.scheme, u.host, u.port);
                RrpClient.Response r = client.get(u.path);
                status = r.status;
                mime = r.mime == null ? "application/octet-stream" : r.mime;
                body = r.body == null ? new byte[0] : r.body;
            } catch (RrpException e) {
                status = 502;
                mime = "text/html; charset=utf-8";
                String msg = e.getMessage() == null ? "请求失败" : e.getMessage();
                String hint = "auth failed".equalsIgnoreCase(msg.trim()) || msg.contains("认证") || msg.contains("挑战")
                        ? "<p>站点开启了“需要私钥访问”。请到右上角【凭据设置】里填写该站点的客户端私钥，并把你的客户端公钥加到服务端的允许列表。</p>" : "";
                body = page("无法加载", "RRP 请求失败：" + msg, hint).getBytes(StandardCharsets.UTF_8);
            } catch (Exception e) {
                status = 502;
                mime = "text/html; charset=utf-8";
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                body = page("无法连接", "连接站点失败：" + msg, "<p>检查地址、端口、FRP 映射以及网络是否可达。</p>")
                        .getBytes(StandardCharsets.UTF_8);
            }
        }

        private static String page(String title, String line, String extraHtml) {
            return "<!doctype html><html><head><meta charset=\"utf-8\"><title>" + esc(title) + "</title></head>"
                    + "<body style=\"font-family:system-ui,'Microsoft YaHei',sans-serif;padding:48px;color:#1e293b;background:#f8fafc\">"
                    + "<div style=\"max-width:620px;margin:auto;background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:28px 30px\">"
                    + "<h2 style=\"margin:0 0 12px\">" + esc(title) + "</h2>"
                    + "<p style=\"line-height:1.7;color:#334155\">" + esc(line) + "</p>" + extraHtml
                    + "<p style=\"margin-top:18px;color:#94a3b8;font-size:12px;word-break:break-all\">" + esc(title) + " · " + "</p>"
                    + "</div></body></html>";
        }

        private static String esc(String s) {
            return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }

        @Override
        public boolean processRequest(CefRequest request, CefCallback callback) {
            begin(callback);
            return true;
        }

        @Override
        public boolean open(CefRequest request, BoolRef handleRequest, CefCallback callback) {
            handleRequest.set(true);
            begin(callback);
            return true;
        }

        @Override
        public void getResponseHeaders(CefResponse response, IntRef responseLength, StringRef redirectUrl) {
            response.setStatus(status);
            response.setStatusText(status == 200 ? "OK" : String.valueOf(status));
            String m = mime;
            int semi = m.indexOf(';');
            response.setMimeType(semi > 0 ? m.substring(0, semi) : m);
            response.setHeaderByName("Content-Type", m, true);
            response.setHeaderByName("Cache-Control", "no-store", true);
            responseLength.set(body.length);
        }

        private int copyOut(byte[] dataOut, int bytesToRead) {
            int remaining = body.length - pos;
            if (remaining <= 0) return 0;
            int n = Math.min(bytesToRead, remaining);
            System.arraycopy(body, pos, dataOut, 0, n);
            pos += n;
            return n;
        }

        @Override
        public boolean readResponse(byte[] dataOut, int bytesToRead, IntRef bytesRead, CefCallback callback) {
            int n = copyOut(dataOut, bytesToRead);
            bytesRead.set(n);
            return n > 0;
        }

        @Override
        public boolean read(byte[] dataOut, int bytesToRead, IntRef bytesRead, CefResourceReadCallback callback) {
            int n = copyOut(dataOut, bytesToRead);
            bytesRead.set(n);
            return n > 0;
        }

        @Override
        public boolean skip(long bytesToSkip, LongRef bytesSkipped, CefResourceSkipCallback callback) {
            int remaining = body.length - pos;
            int n = (int) Math.min(Math.max(0, bytesToSkip), Math.max(0, remaining));
            pos += n;
            bytesSkipped.set(n);
            return n > 0;
        }

        @Override
        public void cancel() {
        }
    }
}
