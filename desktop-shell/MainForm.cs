using System.Drawing;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace RawReader.Desktop;

/// <summary>
/// Windows 原生 C# 外壳：WinForms + WebView2 渲染界面，RRP 协议由后台 Java 桥接进程处理。
/// 页面统一从虚拟源 https://rr.local/{route}/... 加载，由 WebResourceRequested 转成 rr:// 请求。
/// </summary>
internal sealed class MainForm : Form
{
    private const string VirtualHost = "rr.local";
    private readonly WebView2 browser = new() { Dock = DockStyle.Fill };
    private readonly TextBox address = new() { Dock = DockStyle.Fill };
    private readonly Label status = new()
    {
        Dock = DockStyle.Fill,
        Text = "就绪",
        TextAlign = ContentAlignment.MiddleLeft,
        Padding = new Padding(10, 0, 0, 0),
        BackColor = Color.FromArgb(0xF5, 0xF7, 0xFA),
        ForeColor = Color.FromArgb(0x47, 0x55, 0x69)
    };
    private readonly FlowLayoutPanel tabStrip = new()
    {
        Dock = DockStyle.Fill,
        WrapContents = false,
        AutoScroll = true,
        BackColor = Color.FromArgb(0xEE, 0xF1, 0xF5),
        Padding = new Padding(4, 4, 4, 0)
    };
    private readonly List<TabState> tabs = new();
    private readonly Dictionary<string, RrpTarget> routes = new(StringComparer.Ordinal);
    private readonly Button backBtn;
    private readonly Button forwardBtn;
    private readonly Button reloadBtn;
    private BridgeClient? bridge;
    private CoreWebView2Environment? environment;
    private TabState? active;
    private string? allowVirtualRoute;
    private bool initialized;

    public MainForm()
    {
        Text = "RawReader";
        StartPosition = FormStartPosition.CenterScreen;
        MinimumSize = new Size(880, 580);
        Size = new Size(1320, 840);
        AutoScaleMode = AutoScaleMode.Font;

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            RowCount = 4,
            Margin = Padding.Empty,
            Padding = Padding.Empty
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 36));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 48));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 24));

        var toolbar = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 8,
            RowCount = 1,
            BackColor = Color.FromArgb(0xF5, 0xF7, 0xFA),
            Padding = new Padding(8, 6, 8, 6),
            Margin = Padding.Empty
        };
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 38));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 38));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 38));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 62));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 94));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 94));
        toolbar.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 72));
        toolbar.RowStyles.Add(new RowStyle(SizeType.Percent, 100));

        backBtn = ToolButton("←", "后退");
        forwardBtn = ToolButton("→", "前进");
        reloadBtn = ToolButton("↻", "刷新");
        var go = ToolButton("前往", "打开地址栏地址");
        var sites = ToolButton("我的站点", "在客户端内建站 / 开服");
        var creds = ToolButton("凭据设置", "站点 → 私钥 / 公钥 字典");
        var transfer = ToolButton("传输", "上传 / 下载文件");

        address.Font = new Font(Font.FontFamily, 10.5f);
        address.Margin = new Padding(4, 0, 4, 0);
        address.PlaceholderText = "rr://主机:端口/  （UDP 写成 rr+udp://）";
        address.KeyDown += (_, e) =>
        {
            if (e.KeyCode == Keys.Enter)
            {
                e.SuppressKeyPress = true;
                NavigateAddress();
            }
        };

        toolbar.Controls.Add(backBtn, 0, 0);
        toolbar.Controls.Add(forwardBtn, 1, 0);
        toolbar.Controls.Add(reloadBtn, 2, 0);
        toolbar.Controls.Add(address, 3, 0);
        toolbar.Controls.Add(go, 4, 0);
        toolbar.Controls.Add(sites, 5, 0);
        toolbar.Controls.Add(creds, 6, 0);
        toolbar.Controls.Add(transfer, 7, 0);

        root.Controls.Add(tabStrip, 0, 0);
        root.Controls.Add(toolbar, 0, 1);
        root.Controls.Add(browser, 0, 2);
        root.Controls.Add(status, 0, 3);
        Controls.Add(root);

        backBtn.Click += (_, _) => GoBack();
        forwardBtn.Click += (_, _) => GoForward();
        reloadBtn.Click += (_, _) => ReloadActive();
        go.Click += (_, _) => NavigateAddress();
        sites.Click += (_, _) => OpenSites();
        creds.Click += (_, _) => OpenCredentials();
        transfer.Click += (_, _) => OpenTransfer();
        FormClosing += (_, _) => bridge?.Dispose();
        Shown += async (_, _) => await InitializeBrowserAsync();

        var first = new TabState();
        tabs.Add(first);
        active = first;
        BuildTabStrip();
        UpdateNavButtons();
    }

    public string? ActiveBaseUrl => active?.Current?.BaseUrl;
    public string ActiveRemotePath => active?.Current?.Path ?? "/";
    public string ActiveTargetUrl => active?.Current?.Original ?? "";

    private static Button ToolButton(string text, string tooltip)
    {
        var button = new Button
        {
            Text = text,
            Dock = DockStyle.Fill,
            Margin = new Padding(2),
            TabStop = false,
            UseVisualStyleBackColor = true
        };
        tooltipToolTip.SetToolTip(button, tooltip);
        return button;
    }

    private static readonly ToolTip tooltipToolTip = new();

    private sealed class TabState
    {
        public string Route = Guid.NewGuid().ToString("N");
        public RrpTarget? Current;
        public string Title = "新标签页";
        public readonly List<RrpTarget> History = new();
        public int HistoryIndex = -1;
    }

    // ---------------- browser bootstrap ----------------

    private async Task InitializeBrowserAsync()
    {
        try
        {
            status.Text = "正在启动 WebView2…";
            var options = new CoreWebView2EnvironmentOptions();
            // 可选：高级/受限环境可通过 RR_BROWSER_ARGS 附加 Chromium 启动参数（默认保持沙箱开启）
            var extraArgs = Environment.GetEnvironmentVariable("RR_BROWSER_ARGS");
            if (!string.IsNullOrWhiteSpace(extraArgs)) options.AdditionalBrowserArguments = extraArgs;
            var appData = Environment.GetEnvironmentVariable("APPDATA");
            if (string.IsNullOrEmpty(appData)) appData = Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData);
            var userDataDir = Path.Combine(appData, "RawReader", "WebView2");
            Directory.CreateDirectory(userDataDir);
            environment = await CoreWebView2Environment.CreateAsync(null, userDataDir, options);
            await browser.EnsureCoreWebView2Async(environment);
            var core = browser.CoreWebView2;
            core.Settings.AreDefaultContextMenusEnabled = true;
            core.Settings.AreDevToolsEnabled = true;
            core.Settings.IsStatusBarEnabled = false;
            core.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += OnWebResourceRequested;
            core.NavigationStarting += OnNavigationStarting;
            core.NavigationCompleted += OnNavigationCompleted;
            core.DocumentTitleChanged += OnDocumentTitleChanged;

            var baseDir = AppContext.BaseDirectory;
            var bridgeDir = Path.Combine(baseDir, "bridge");
            var bridgeJar = Path.Combine(bridgeDir, "rawreader-desktop.jar");
            var libDir = Path.Combine(bridgeDir, "lib");
            var java = Path.Combine(baseDir, "runtime", "bin", "java.exe");
            if (!File.Exists(java)) java = "java.exe";
            if (!File.Exists(bridgeJar) || !Directory.Exists(libDir))
                throw new FileNotFoundException("Java RRP bridge files are missing", bridgeJar);
            var jars = Directory.GetFiles(libDir, "*.jar");
            var classPath = string.Join(Path.PathSeparator, new[] { bridgeJar }.Concat(jars));
            bridge = new BridgeClient(classPath, java);
            initialized = true;

            if (active?.Current != null) NavigateVirtual(active, active.Current);
            else
            {
                allowVirtualRoute = null;
                browser.NavigateToString(WelcomeHtml());
                address.Text = "";
                status.Text = "就绪";
            }
            UpdateNavButtons();
            address.Focus();
        }
        catch (Exception ex)
        {
            status.Text = "浏览器初始化失败";
            try
            {
                browser.NavigateToString(ErrorHtml("无法启动浏览器", ex.Message));
            }
            catch
            {
            }
        }
    }

    // ---------------- tabs ----------------

    private static string Truncate(string text, int max)
    {
        if (string.IsNullOrEmpty(text)) return "新标签页";
        return text.Length > max ? text[..(max - 1)] + "…" : text;
    }

    private void BuildTabStrip()
    {
        tabStrip.SuspendLayout();
        tabStrip.Controls.Clear();
        foreach (var tab in tabs)
        {
            var isActive = tab == active;
            var title = Truncate(tab.Title, 18);
            var width = Math.Max(120, Math.Min(220, TextRenderer.MeasureText(title, Font).Width + 42));
            var header = new Panel
            {
                Height = 28,
                Width = width,
                Margin = new Padding(0, 0, 4, 0),
                BackColor = isActive ? Color.White : Color.FromArgb(0xE7, 0xEB, 0xF0),
                Cursor = Cursors.Hand,
                Padding = new Padding(8, 0, 0, 0)
            };
            var label = new Label
            {
                Text = title,
                AutoSize = false,
                Dock = DockStyle.Fill,
                TextAlign = ContentAlignment.MiddleLeft,
                BackColor = Color.Transparent,
                ForeColor = isActive ? Color.FromArgb(0x0F, 0x17, 0x2A) : Color.FromArgb(0x47, 0x55, 0x69),
                Font = new Font(Font.FontFamily, 9f, isActive ? FontStyle.Bold : FontStyle.Regular)
            };
            var close = new Button
            {
                Text = "×",
                Dock = DockStyle.Right,
                Width = 22,
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.Transparent,
                ForeColor = Color.FromArgb(0x64, 0x74, 0x8B),
                TabStop = false,
                Cursor = Cursors.Hand
            };
            close.FlatAppearance.BorderSize = 0;
            header.Click += (_, _) => SelectTab(tab);
            label.Click += (_, _) => SelectTab(tab);
            close.Click += (_, _) => CloseTab(tab);
            header.Controls.Add(label);
            header.Controls.Add(close);
            tabStrip.Controls.Add(header);
        }
        var plus = new Button
        {
            Text = "＋",
            Width = 30,
            Height = 28,
            FlatStyle = FlatStyle.Flat,
            TabStop = false,
            BackColor = Color.Transparent,
            Cursor = Cursors.Hand
        };
        plus.FlatAppearance.BorderSize = 0;
        plus.Click += (_, _) => AddTab();
        tabStrip.Controls.Add(plus);
        tabStrip.ResumeLayout();
    }

    private void AddTab()
    {
        var tab = new TabState();
        tabs.Add(tab);
        active = tab;
        BuildTabStrip();
        UpdateNavButtons();
        if (!initialized) return;
        allowVirtualRoute = null;
        browser.NavigateToString(WelcomeHtml());
        address.Text = "";
        status.Text = "就绪";
        address.Focus();
    }

    private void SelectTab(TabState tab)
    {
        if (tab == active) return;
        active = tab;
        BuildTabStrip();
        UpdateNavButtons();
        if (!initialized || browser.CoreWebView2 == null) return;
        if (tab.Current != null)
        {
            address.Text = tab.Current.Original;
            NavigateVirtual(tab, tab.Current);
        }
        else
        {
            allowVirtualRoute = null;
            browser.NavigateToString(WelcomeHtml());
            address.Text = "";
            status.Text = "就绪";
        }
    }

    private void CloseTab(TabState tab)
    {
        if (tabs.Count == 1)
        {
            Close();
            return;
        }
        var idx = tabs.IndexOf(tab);
        if (idx < 0) return;
        tabs.RemoveAt(idx);
        if (active == tab)
        {
            active = tabs[Math.Min(idx, tabs.Count - 1)];
            BuildTabStrip();
            UpdateNavButtons();
            if (initialized && browser.CoreWebView2 != null)
            {
                if (active.Current != null)
                {
                    address.Text = active.Current.Original;
                    NavigateVirtual(active, active.Current);
                }
                else
                {
                    allowVirtualRoute = null;
                    browser.NavigateToString(WelcomeHtml());
                    address.Text = "";
                    status.Text = "就绪";
                }
            }
        }
        else
        {
            BuildTabStrip();
        }
    }


    // ---------------- navigation ----------------

    private void NavigateAddress()
    {
        var raw = address.Text.Trim();
        if (raw.Length == 0 || active == null) return;
        string candidate;
        if (raw.Contains("://", StringComparison.Ordinal))
        {
            candidate = raw;
        }
        else if (raw.StartsWith('/') && active.Current != null)
        {
            candidate = active.Current.BaseUrl + raw;
        }
        else
        {
            candidate = "rr://" + raw;
        }
        if (!RrpTarget.TryParse(candidate, out var target))
        {
            status.Text = "地址无效：请输入 rr://主机:端口/路径";
            return;
        }
        RenderTarget(active, target, true);
    }

    private void RenderTarget(TabState tab, RrpTarget target, bool recordHistory)
    {
        if (recordHistory)
        {
            var keep = tab.HistoryIndex + 1;
            if (keep < 0) keep = 0;
            if (keep < tab.History.Count)
                tab.History.RemoveRange(keep, tab.History.Count - keep);
            if (tab.History.Count > 0 && tab.History[^1].Original == target.Original)
            {
                tab.History[^1] = target;
                tab.HistoryIndex = tab.History.Count - 1;
            }
            else
            {
                tab.History.Add(target);
                tab.HistoryIndex = tab.History.Count - 1;
            }
        }
        tab.Current = target;
        if (tab.Title == "新标签页") tab.Title = target.Host;
        BuildTabStrip();
        address.Text = target.Original;
        NavigateVirtual(tab, target);
        UpdateNavButtons();
    }

    private void NavigateVirtual(TabState tab, RrpTarget target)
    {
        var route = Guid.NewGuid().ToString("N");
        tab.Route = route;
        routes[route] = target;
        allowVirtualRoute = route;
        address.Text = target.Original;
        status.Text = "正在加载…";
        if (browser.CoreWebView2 != null)
        {
            browser.CoreWebView2.Navigate(VirtualUrl(route, target.Path));
        }
    }

    private void GoBack()
    {
        if (active == null || active.HistoryIndex <= 0) return;
        active.HistoryIndex--;
        RenderTarget(active, active.History[active.HistoryIndex], false);
    }

    private void GoForward()
    {
        if (active == null || active.HistoryIndex < 0 || active.HistoryIndex >= active.History.Count - 1) return;
        active.HistoryIndex++;
        RenderTarget(active, active.History[active.HistoryIndex], false);
    }

    private void ReloadActive()
    {
        if (active == null || !initialized) return;
        if (active.Current != null) RenderTarget(active, active.Current, false);
        else browser.NavigateToString(WelcomeHtml());
    }

    private void UpdateNavButtons()
    {
        backBtn.Enabled = active != null && active.HistoryIndex > 0;
        forwardBtn.Enabled = active != null && active.HistoryIndex >= 0 && active.HistoryIndex < active.History.Count - 1;
        reloadBtn.Enabled = active?.Current != null;
    }

    private static string VirtualUrl(string route, string path)
    {
        var trimmed = path.TrimStart('/');
        var escaped = string.Join("/", trimmed.Split('/').Select(Uri.EscapeDataString));
        return $"https://{VirtualHost}/{route}/{escaped}";
    }

    private static (string? Route, string RemotePath) ParseVirtual(Uri uri)
    {
        var rest = uri.AbsolutePath.TrimStart('/');
        if (rest.Length == 0) return (null, "/");
        var slash = rest.IndexOf('/');
        var route = slash >= 0 ? rest[..slash] : rest;
        var suffix = slash >= 0 ? rest[(slash + 1)..] : "";
        return (route.Length == 0 ? null : route, "/" + Uri.UnescapeDataString(suffix));
    }


    private void OnNavigationStarting(object? sender, CoreWebView2NavigationStartingEventArgs e)
    {
        if (RrpTarget.TryParse(e.Uri, out var target))
        {
            e.Cancel = true;
            if (active != null) RenderTarget(active, target, true);
            return;
        }
        if (Uri.TryCreate(e.Uri, UriKind.Absolute, out var uri)
            && uri.Host.Equals(VirtualHost, StringComparison.OrdinalIgnoreCase))
        {
            var (route, remotePath) = ParseVirtual(uri);
            if (route != null && allowVirtualRoute == route)
            {
                allowVirtualRoute = null;
                return;
            }
            if (active != null)
            {
                RrpTarget? baseTarget = null;
                if (route != null && routes.TryGetValue(route, out var mapped)) baseTarget = mapped;
                else baseTarget = active.Current;
                if (baseTarget != null)
                {
                    e.Cancel = true;
                    RenderTarget(active, baseTarget.WithPath(string.IsNullOrEmpty(remotePath) ? "/" : remotePath), true);
                    return;
                }
            }
            e.Cancel = true;
            return;
        }
        if (e.Uri.StartsWith("about:", StringComparison.OrdinalIgnoreCase)
            || e.Uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase)) return;
        e.Cancel = true;
        status.Text = "仅支持 RawReader 的 rr:// 站点（不解析 HTTP/HTTPS）";
    }

    private void OnNavigationCompleted(object? sender, CoreWebView2NavigationCompletedEventArgs e)
    {
        status.Text = e.IsSuccess ? "就绪" : "加载失败";
    }

    private void OnDocumentTitleChanged(object? sender, object e)
    {
        if (active == null || browser.CoreWebView2 == null) return;
        var title = browser.CoreWebView2.DocumentTitle;
        if (string.IsNullOrWhiteSpace(title)) return;
        active.Title = title.Trim();
        BuildTabStrip();
    }

    // ---------------- resource interception ----------------

    private async void OnWebResourceRequested(object? sender, CoreWebView2WebResourceRequestedEventArgs e)
    {
        var deferral = e.GetDeferral();
        try
        {
            if (bridge == null || environment == null)
                throw new InvalidOperationException("浏览器桥接尚未就绪");
            var uri = new Uri(e.Request.Uri);
            if (!uri.Host.Equals(VirtualHost, StringComparison.OrdinalIgnoreCase))
            {
                e.Response = environment.CreateWebResourceResponse(new MemoryStream(Array.Empty<byte>()), 403,
                    "Forbidden", "Content-Type: text/plain");
                return;
            }

            var first = uri.AbsolutePath.TrimStart('/').Split('/', 2)[0];
            RrpTarget? target = null;
            string? route = null;
            string remotePath;
            if (first.Length > 0 && routes.TryGetValue(first, out var mapped))
            {
                route = first;
                target = mapped;
                remotePath = ParseVirtual(uri).RemotePath;
            }
            else if (active?.Current != null)
            {
                route = active.Route;
                target = active.Current;
                remotePath = "/" + Uri.UnescapeDataString(uri.AbsolutePath.TrimStart('/'));
            }
            else
            {
                e.Response = environment.CreateWebResourceResponse(new MemoryStream(Encoding.UTF8.GetBytes("Unknown route")),
                    404, "Not Found", "Content-Type: text/plain");
                return;
            }
            if (string.IsNullOrEmpty(remotePath)) remotePath = "/";

            var requestUrl = target.WithPath(remotePath).Original;
            var response = await Task.Run(() => bridge!.Get(requestUrl));
            var body = response.Body;
            var mime = response.Mime;
            if (mime.Contains("html", StringComparison.OrdinalIgnoreCase))
            {
                var html = Encoding.UTF8.GetString(body);
                var dir = remotePath.EndsWith('/') ? remotePath : remotePath[..(remotePath.LastIndexOf('/') + 1)];
                if (dir.Length == 0) dir = "/";
                var baseTag = $"<base href=\"https://{VirtualHost}/{route}{dir}\">";
                var head = Regex.Match(html, "<head\\b[^>]*>", RegexOptions.IgnoreCase);
                html = head.Success
                    ? html.Insert(head.Index + head.Length, baseTag)
                    : baseTag + html;
                body = Encoding.UTF8.GetBytes(html);
            }
            e.Response = environment.CreateWebResourceResponse(new MemoryStream(body), response.Status,
                Reason(response.Status), $"Content-Type: {mime}\r\nCache-Control: no-store");
            status.Text = "就绪";
        }
        catch (Exception ex)
        {
            try
            {
                var html = ErrorHtml("RRP 请求失败", ex.Message);
                e.Response = environment!.CreateWebResourceResponse(new MemoryStream(Encoding.UTF8.GetBytes(html)),
                    502, "Bad Gateway", "Content-Type: text/html; charset=utf-8");
            }
            catch
            {
            }
            status.Text = "请求失败";
        }
        finally
        {
            deferral.Complete();
        }
    }

    private static string Reason(int status) => status switch
    {
        200 => "OK",
        400 => "Bad Request",
        403 => "Forbidden",
        404 => "Not Found",
        500 => "Internal Server Error",
        502 => "Bad Gateway",
        _ => "RRP response"
    };

    // ---------------- feature dialogs ----------------

    private bool EnsureBridge()
    {
        if (bridge != null) return true;
        Ui.Info(this, "浏览器尚未就绪，请稍后再试。");
        return false;
    }

    private void OpenSites()
    {
        if (!EnsureBridge()) return;
        using var dialog = new SitesForm(bridge!, this);
        dialog.ShowDialog(this);
    }

    private void OpenCredentials()
    {
        if (!EnsureBridge()) return;
        using var dialog = new CredentialsForm(bridge!, this);
        dialog.ShowDialog(this);
    }

    private void OpenTransfer()
    {
        if (!EnsureBridge()) return;
        if (active?.Current == null)
        {
            Ui.Info(this, "当前标签页不是 rr:// 站点页面，请先打开站点。");
            return;
        }
        using var dialog = new TransferForm(this, bridge!);
        dialog.ShowDialog(this);
    }

    // ---------------- built-in pages ----------------

    private static string WelcomeHtml()
    {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\"><title>RawReader 起始页</title>"
               + "<style>body{margin:0;font-family:'Segoe UI','Microsoft YaHei',sans-serif;background:#f1f5f9;color:#0f172a}"
               + ".wrap{max-width:760px;margin:0 auto;padding:56px 24px}.badge{display:inline-block;font-size:12px;letter-spacing:.12em;color:#2563eb;border:1px solid #93c5fd;border-radius:999px;padding:3px 12px}"
               + "h1{font-size:30px;margin:18px 0 8px}p{line-height:1.75;color:#334155}.card{background:#fff;border:1px solid #e2e8f0;border-radius:14px;padding:18px 22px;margin:14px 0}"
               + "code{background:#f1f5f9;border:1px solid #e2e8f0;border-radius:6px;padding:1px 7px;color:#1d4ed8;font-family:Consolas,monospace;font-size:13px}"
               + "li{line-height:1.95;color:#334155}</style></head><body><div class=\"wrap\">"
               + "<div class=\"badge\">RAWREADER · RRP</div><h1>RawReader</h1>"
               + "<p>Windows 原生 C# 外壳（WinForms + WebView2）+ Java RRP 核心：无 HTTP，页面资源经 ML-KEM-768 + X25519 协商的会话密钥以 AES-256-GCM 加密传输。访问地址形如 <code>rr://主机:端口/</code>，UDP 传输在地址栏把前缀写成 <code>rr+udp://</code>。</p>"
               + "<div class=\"card\"><b>开始使用</b><ul>"
               + "<li>右上角【我的站点】：快速建站或选目录自定义建站（根目录需有 <code>main.html</code>），一键开服</li>"
               + "<li>右上角【凭据设置】：站点 → 客户端私钥 + 服务端公钥 字典，服务端设为“需要私钥访问”时填写</li>"
               + "<li>右上角【传输】：通过当前站点上传 / 下载文件</li>"
               + "<li>地址栏直接输入 <code>rr://127.0.0.1:9527/</code> 或 FRP 映射后的地址即可访问</li></ul></div>"
               + "<p style=\"color:#64748b;font-size:13px\">当前访问的站点在服务端目录下以 <code>main.html</code> 为主页，页面内相对路径、CSS/JS/图片、fetch 请求都会通过 rr:// 回到本协议取回。</p>"
               + "</div></body></html>";
    }

    private static string ErrorHtml(string title, string message) =>
        $"<!doctype html><meta charset='utf-8'><title>{System.Net.WebUtility.HtmlEncode(title)}</title>"
        + "<body style='font:16px Segoe UI;padding:40px;color:#334155'>"
        + $"<h2>{System.Net.WebUtility.HtmlEncode(title)}</h2>"
        + $"<p>{System.Net.WebUtility.HtmlEncode(message)}</p></body>";
}

internal sealed record RrpTarget(string Scheme, string Host, int Port, string Path, string Original)
{
    public string Authority => Host.Contains(':') ? $"[{Host}]:{Port}" : $"{Host}:{Port}";
    public string BaseUrl => $"{Scheme}://{Authority}";

    public RrpTarget WithPath(string path) => this with { Path = path, Original = $"{Scheme}://{Authority}{path}" };

    public static bool TryParse(string value, out RrpTarget target)
    {
        target = default!;
        if (!Uri.TryCreate(value, UriKind.Absolute, out var uri)) return false;
        var scheme = uri.Scheme.Equals("rr+udp", StringComparison.OrdinalIgnoreCase) ? "rr+udp"
            : uri.Scheme.Equals("rr", StringComparison.OrdinalIgnoreCase) || uri.Scheme.Equals("rr+tcp", StringComparison.OrdinalIgnoreCase) ? "rr" : null;
        if (scheme == null || string.IsNullOrWhiteSpace(uri.Host)) return false;
        var port = uri.IsDefaultPort ? 9527 : uri.Port;
        if (port is < 1 or > 65535) return false;
        var path = string.IsNullOrEmpty(uri.AbsolutePath) ? "/" : Uri.UnescapeDataString(uri.AbsolutePath);
        target = new RrpTarget(scheme, uri.Host, port, path, $"{scheme}://{authority(uri.Host, port)}{path}");
        return true;
    }

    private static string authority(string host, int port) => host.Contains(':') ? $"[{host}]:{port}" : $"{host}:{port}";
}
