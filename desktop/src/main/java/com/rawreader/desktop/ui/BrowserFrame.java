package com.rawreader.desktop.ui;

import com.rawreader.core.client.RrpUrl;
import com.rawreader.desktop.AppContext;
import com.rawreader.desktop.browser.BrowserTab;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.MatteBorder;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 桌面端浏览器外壳：标签条 + 工具栏（前进/后退/刷新/地址栏）+ 内容区 + 状态栏。 */
public final class BrowserFrame extends ImeFreeFrame {
    private static final Color TAB_ACTIVE = new Color(0xFFFFFF);
    private static final Color TAB_IDLE = new Color(0xE7EBF0);
    private static final Color TAB_BORDER = new Color(0xC5CCD6);
    private static final Color ACCENT = new Color(0x2563EB);

    private final AppContext ctx;
    private final JPanel tabStrip = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
    private final JPanel cards = new JPanel(new CardLayout());
    private final CardLayout cardLayout = (CardLayout) cards.getLayout();
    private final JTextField addressField = new JTextField();
    private final JLabel statusLabel = new JLabel("就绪");
    private final List<BrowserTab> tabs = new ArrayList<>();
    private final Map<BrowserTab, JPanel> tabHeaders = new LinkedHashMap<>();
    private BrowserTab active;
    private int tabSeq = 0;
    private JButton backBtn;
    private JButton forwardBtn;
    private volatile boolean exiting = false;

    public BrowserFrame(AppContext ctx) {
        super("RawReader");
        this.ctx = ctx;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                requestExit();
            }
        });
        setSize(1320, 840);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout());

        tabStrip.setBackground(new Color(0xEEF1F5));
        add(tabStrip, BorderLayout.NORTH);

        JPanel toolbar = new JPanel(new BorderLayout(8, 0));
        toolbar.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        toolbar.setBackground(new Color(0xF5F7FA));

        JPanel nav = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        nav.setOpaque(false);
        backBtn = navButton("←", "后退");
        forwardBtn = navButton("→", "前进");
        JButton reloadBtn = navButton("↻", "刷新");
        JButton homeBtn = navButton("首页", "打开起始页");
        backBtn.addActionListener(e -> {
            if (active != null) active.browser.goBack();
        });
        forwardBtn.addActionListener(e -> {
            if (active != null) active.browser.goForward();
        });
        reloadBtn.addActionListener(e -> {
            if (active != null) active.browser.reload();
        });
        homeBtn.addActionListener(e -> {
            if (active != null) active.browser.loadURL(welcomeUrl());
        });
        nav.add(backBtn);
        nav.add(forwardBtn);
        nav.add(reloadBtn);
        nav.add(homeBtn);
        toolbar.add(nav, BorderLayout.WEST);

        addressField.setFont(addressField.getFont().deriveFont(Font.PLAIN, 14f));
        addressField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xC5CCD6), 1, true),
                BorderFactory.createEmptyBorder(5, 10, 5, 10)));
        addressField.setToolTipText("输入 rr://主机:端口/路径 后回车（支持 rr+tcp:// 与 rr+udp://）");
        addressField.addActionListener(e -> navigate(addressField.getText()));
        toolbar.add(addressField, BorderLayout.CENTER);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        right.setOpaque(false);
        JButton goBtn = navButton("前往", "打开地址栏地址");
        goBtn.addActionListener(e -> navigate(addressField.getText()));
        JButton sitesBtn = navButton("我的站点", "在客户端内建站 / 开服");
        sitesBtn.addActionListener(e -> new SitesDialog(this, ctx).setVisible(true));
        JButton credBtn = navButton("凭据设置", "站点 → 私钥 / 公钥 字典");
        credBtn.addActionListener(e -> {
            new CredentialsDialog(this, ctx).setVisible(true);
            ctx.dropClients();
        });
        JButton transferBtn = navButton("传输", "上传 / 下载文件");
        transferBtn.addActionListener(e -> new TransferDialog(this, ctx).setVisible(true));
        right.add(goBtn);
        right.add(Box.createHorizontalStrut(8));
        right.add(sitesBtn);
        right.add(credBtn);
        right.add(transferBtn);
        toolbar.add(right, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout());
        north.add(tabStrip, BorderLayout.NORTH);
        north.add(toolbar, BorderLayout.SOUTH);
        remove(tabStrip);
        add(north, BorderLayout.NORTH);

        add(cards, BorderLayout.CENTER);

        statusLabel.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        statusLabel.setForeground(new Color(0x475569));
        statusLabel.setBackground(new Color(0xF5F7FA));
        statusLabel.setOpaque(true);
        add(statusLabel, BorderLayout.SOUTH);

        newTab(welcomeUrl());
        addressField.requestFocusInWindow();
    }

    private JButton navButton(String text, String tip) {
        JButton b = new JButton(text);
        b.setToolTipText(tip);
        b.setFocusable(false);
        b.setFont(b.getFont().deriveFont(Font.PLAIN, 13f));
        return b;
    }

    public static String welcomeUrl() {
        String html = "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>RawReader 起始页</title>"
                + "<style>body{margin:0;font-family:system-ui,'Microsoft YaHei',sans-serif;background:#f1f5f9;color:#0f172a}"
                + ".wrap{max-width:760px;margin:0 auto;padding:56px 24px}.badge{display:inline-block;font-size:12px;letter-spacing:.12em;color:#2563eb;border:1px solid #93c5fd;border-radius:999px;padding:3px 12px}"
                + "h1{font-size:30px;margin:18px 0 8px}p{line-height:1.75;color:#334155}.card{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:18px 22px;margin:14px 0}"
                + "code{background:#f1f5f9;border:1px solid #e2e8f0;border-radius:6px;padding:1px 7px;color:#1d4ed8;font-family:Consolas,monospace;font-size:13px}"
                + "li{line-height:1.95;color:#334155}</style></head><body><div class=\"wrap\">"
                + "<div class=\"badge\">RAWREADER · RRP</div><h1>RawReader</h1>"
                + "<p>基于自定义 RRP 协议的浏览器客户端：无 HTTP，页面资源经 ML-KEM-768 + X25519 协商的会话密钥以 AES-256-GCM 加密传输。访问地址形如 <code>rr://主机:端口/</code>，UDP 传输在地址栏把前缀写成 <code>rr+udp://</code>。</p>"
                + "<div class=\"card\"><b>开始使用</b><ul>"
                + "<li>右上角【我的站点】：快速建站或选目录自定义建站（根目录需有 <code>main.html</code>），一键开服</li>"
                + "<li>右上角【凭据设置】：站点 → 客户端私钥 + 服务端公钥 字典，服务端设为“需要私钥访问”时填写</li>"
                + "<li>右上角【传输】：通过当前站点上传 / 下载文件</li>"
                + "<li>地址栏直接输入 <code>rr://127.0.0.1:9527/</code> 或 FRP 映射后的地址即可访问</li></ul></div>"
                + "<p style=\"color:#64748b;font-size:13px\">当前访问的站点在服务端目录下以 <code>main.html</code> 为主页，页面内相对路径、CSS/JS/图片、fetch 请求都会通过 rr:// 回到本协议取回。</p>"
                + "</div></body></html>";
        return "data:text/html;charset=utf-8," + percentEncode(html);
    }

    private static String percentEncode(String s) {
        StringBuilder sb = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~') {
                sb.append((char) c);
            } else {
                sb.append('%').append(String.format("%02X", c));
            }
        }
        return sb.toString();
    }

    // ---------------- 标签管理 ----------------

    public BrowserTab newTab(String url) {
        BrowserTab tab = new BrowserTab(this, ctx, "tab" + (++tabSeq), url == null ? "about:blank" : url);
        tabs.add(tab);
        cards.add((Component) tab.uiComponent, tab.cardName);
        tab.url = url == null ? "" : url;
        rebuildTabStrip();
        if (url != null && url.startsWith("rr")) addressField.setText(url);
        setActive(tab);
        return tab;
    }

    public BrowserTab getActiveTab() {
        return active;
    }

    private void setActive(BrowserTab tab) {
        if (tab == null) return;
        active = tab;
        cardLayout.show(cards, tab.cardName);
        rebuildTabStrip();
        addressField.setText(tab.url == null ? "" : tab.url);
        setTitle(tab.title + " - RawReader");
        updateNavState();
    }

    private void closeTab(BrowserTab tab) {
        try {
            tab.browser.close(true);
        } catch (Exception ignored) {
        }
        tabs.remove(tab);
        cards.remove((Component) tab.uiComponent);
        if (tabs.isEmpty()) {
            requestExit();
            return;
        }
        if (active == tab) setActive(tabs.get(tabs.size() - 1));
        else rebuildTabStrip();
    }

    /**
     * 统一退出入口：先立刻隐藏并释放窗口（用户马上看到窗口关闭），
     * 再由独立线程去关 JCEF 浏览器和本地站点引擎；看门狗 2 秒后强制结束进程，
     * 即使 JCEF 或引擎关闭过程阻塞，窗口也一定能关掉。
     */
    private void requestExit() {
        if (exiting) return;
        exiting = true;
        Thread watchdog = new Thread(() -> {
            try {
                Thread.sleep(2000L);
            } catch (InterruptedException ignored) {
            }
            Runtime.getRuntime().halt(0);
        }, "rr-exit-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
        try {
            setVisible(false);
            dispose();
        } catch (Throwable ignored) {
        }
        final List<BrowserTab> snapshot = new ArrayList<>(tabs);
        Thread closer = new Thread(() -> {
            for (BrowserTab t : snapshot) {
                try {
                    t.browser.close(true);
                } catch (Throwable ignored) {
                }
            }
            try {
                ctx.shutdown();
            } catch (Throwable ignored) {
            }
            Runtime.getRuntime().exit(0);
        }, "rr-shutdown");
        closer.setDaemon(true);
        closer.start();
    }

    private void rebuildTabStrip() {
        tabStrip.removeAll();
        tabHeaders.clear();
        for (BrowserTab t : tabs) {
            boolean isActive = t == active;
            JPanel header = new JPanel(new BorderLayout(6, 0));
            header.setBorder(BorderFactory.createCompoundBorder(
                    new MatteBorder(1, 1, 1, 1, TAB_BORDER),
                    BorderFactory.createEmptyBorder(4, 10, 4, 6)));
            header.setBackground(isActive ? TAB_ACTIVE : TAB_IDLE);
            String label = t.title == null ? "新标签页" : t.title;
            if (label.length() > 18) label = label.substring(0, 17) + "…";
            JLabel name = new JLabel(label);
            name.setFont(name.getFont().deriveFont(isActive ? Font.BOLD : Font.PLAIN, 12f));
            name.setForeground(isActive ? new Color(0x0F172A) : new Color(0x475569));
            JButton x = new JButton("×");
            x.setMargin(new java.awt.Insets(0, 4, 0, 4));
            x.setBorderPainted(false);
            x.setContentAreaFilled(false);
            x.setFocusable(false);
            x.setForeground(new Color(0x64748B));
            x.setToolTipText("关闭标签页");
            x.addActionListener(e -> closeTab(t));
            header.add(name, BorderLayout.CENTER);
            header.add(x, BorderLayout.EAST);
            header.setPreferredSize(new Dimension(Math.max(120, Math.min(220, 40 + label.length() * 14)), 32));
            MouseAdapter click = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    setActive(t);
                }
            };
            header.addMouseListener(click);
            name.addMouseListener(click);
            tabHeaders.put(t, header);
            tabStrip.add(header);
        }
        JButton plus = new JButton("＋");
        plus.setToolTipText("新建标签页");
        plus.setFocusable(false);
        plus.setMargin(new java.awt.Insets(2, 10, 2, 10));
        plus.addActionListener(e -> newTab(welcomeUrl()));
        tabStrip.add(plus);
        tabStrip.revalidate();
        tabStrip.repaint();
    }

    // ---------------- 导航 ----------------

    public void navigate(String raw) {
        if (active == null || raw == null) return;
        String s = raw.trim();
        if (s.isEmpty()) return;
        String target;
        try {
            if (s.startsWith("rr://") || s.startsWith("rr+tcp://") || s.startsWith("rr+udp://")) {
                target = s;
            } else if (s.contains("://")) {
                statusLabel.setText("只支持 rr:// 地址（不支持 HTTP）");
                return;
            } else if (s.startsWith("/") && RrpUrl.isRrpUrl(active.url)) {
                RrpUrl base = RrpUrl.parse(active.url);
                String schemePrefix = "udp".equals(base.scheme) ? "rr+udp://" : "rr://";
                target = schemePrefix + base.host + ":" + base.port + s;
            } else if (s.startsWith("data:") || s.equals("about:blank")) {
                target = s;
            } else {
                target = "rr://" + s;
            }
        } catch (Exception e) {
            statusLabel.setText("地址无效: " + e.getMessage());
            return;
        }
        active.url = target;
        addressField.setText(target);
        active.browser.loadURL(target);
    }

    public void onAddressChanged(BrowserTab tab, String url) {
        if (tab == active) {
            if (!addressField.hasFocus()) addressField.setText(url == null ? "" : url);
        }
    }

    public void onTitleChanged(BrowserTab tab, String title) {
        if (tab == active) setTitle(title + " - RawReader");
        rebuildTabStrip();
    }

    public void onLoadingChanged(BrowserTab tab, boolean loading, boolean canBack, boolean canForward) {
        if (tab != active) {
            if (loading) tab.title = "加载中…";
            rebuildTabStrip();
            return;
        }
        statusLabel.setText(loading ? "正在加载…" : "就绪");
        backBtn.setEnabled(canBack);
        forwardBtn.setEnabled(canForward);
        if (!loading) rebuildTabStrip();
    }

    private void updateNavState() {
        // 初始状态由 onLoadingChanged 更新
        backBtn.setEnabled(false);
        forwardBtn.setEnabled(false);
    }

    public void onStatusMessage(String msg) {
        if (msg != null && !msg.isEmpty()) statusLabel.setText(msg);
    }

    public void copyToClipboard(String text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            statusLabel.setText("已复制到剪贴板");
        } catch (Exception ignored) {
        }
    }
}
