using System.Drawing;
using System.Text;

namespace RawReader.Desktop;

/// <summary>“我的站点”：客户端内建站（快速 / 自定义）+ 开服 / 停服 / 访问控制。</summary>
internal sealed class SitesForm : Form
{
    private readonly BridgeClient bridge;
    private readonly ListBox list = new();
    private readonly TextBox nameField = new();
    private readonly TextBox dirField = new();
    private readonly TextBox portField = new();
    private readonly ComboBox accessBox = new();
    private readonly TextBox allowArea = new();
    private readonly TextBox infoArea = new();
    private readonly string dataDir;
    private bool loading;

    private StationInfo? SelectedStation => list.SelectedItem as StationInfo;

    public SitesForm(BridgeClient bridge, IWin32Window owner)
    {
        this.bridge = bridge;
        Text = "我的站点 · 客户端内建站";
        StartPosition = FormStartPosition.CenterParent;
        ShowInTaskbar = false;
        MinimizeBox = false;
        MaximizeBox = false;
        AutoScaleMode = AutoScaleMode.Font;
        ClientSize = new Size(980, 660);
        MinimumSize = new Size(820, 560);

        try
        {
            dataDir = bridge.DataDir();
        }
        catch
        {
            dataDir = "";
        }

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(10),
            ColumnCount = 2,
            RowCount = 2
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 270));
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var leftGroup = new GroupBox { Text = "站点列表", Dock = DockStyle.Fill, Padding = new Padding(8) };
        list.Dock = DockStyle.Fill;
        list.IntegralHeight = false;
        list.Font = new Font(Font.FontFamily, 10f);
        list.SelectedIndexChanged += (_, _) => { if (!loading) LoadSelected(); };
        leftGroup.Controls.Add(list);
        root.Controls.Add(leftGroup, 0, 0);

        var form = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(8, 0, 0, 0),
            ColumnCount = 2,
            RowCount = 8
        };
        form.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        form.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.Absolute, 108));
        form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles.Add(new RowStyle(SizeType.Percent, 100));

        AddField(form, 0, "站点名称", nameField);
        dirField.ReadOnly = true;
        AddField(form, 1, "站点目录", dirField);
        AddField(form, 2, "端口（TCP+UDP）", portField);

        accessBox.DropDownStyle = ComboBoxStyle.DropDownList;
        accessBox.Items.AddRange(new object[] { "开放访问（无需私钥，仍全程加密）", "需要私钥访问（双层签名信封）" });
        accessBox.SelectedIndex = 0;
        AddField(form, 3, "访问模式", accessBox);

        var allowLabel = new Label
        {
            Text = "允许的客户端公钥（每行一个 RRPUB1…，仅“需要私钥访问”时生效）",
            AutoSize = true,
            Margin = new Padding(0, 6, 0, 2)
        };
        form.Controls.Add(allowLabel, 0, 4);
        form.SetColumnSpan(allowLabel, 2);

        allowArea.Multiline = true;
        allowArea.ScrollBars = ScrollBars.Vertical;
        allowArea.AcceptsReturn = true;
        allowArea.WordWrap = true;
        allowArea.Dock = DockStyle.Fill;
        allowArea.Font = new Font(FontFamily.GenericMonospace, 9f);
        form.Controls.Add(allowArea, 0, 5);
        form.SetColumnSpan(allowArea, 2);

        var infoLabel = new Label { Text = "运行状态 / 访问地址 / 服务端公钥", AutoSize = true, Margin = new Padding(0, 6, 0, 2) };
        form.Controls.Add(infoLabel, 0, 6);
        form.SetColumnSpan(infoLabel, 2);

        infoArea.Multiline = true;
        infoArea.ReadOnly = true;
        infoArea.ScrollBars = ScrollBars.Vertical;
        infoArea.Dock = DockStyle.Fill;
        infoArea.Font = new Font(FontFamily.GenericMonospace, 9.5f);
        infoArea.BackColor = SystemColors.Window;
        form.Controls.Add(infoArea, 0, 7);
        form.SetColumnSpan(infoArea, 2);

        root.Controls.Add(form, 1, 0);

        var buttons = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            WrapContents = true,
            Padding = new Padding(0, 8, 0, 0)
        };
        var quick = MakeButton("快速建站…", "用内置模板生成站点并保存");
        quick.Click += (_, _) => QuickCreate();
        var custom = MakeButton("自定义建站…", "选择一个包含 main.html 的目录作为站点根");
        custom.Click += (_, _) => CustomCreate();
        var start = MakeButton("启动", "启动所选站点的 TCP + UDP 服务");
        start.Click += (_, _) => StartSelected();
        var stop = MakeButton("停止", "停止所选站点");
        stop.Click += (_, _) => StopSelected();
        var save = MakeButton("保存修改", "保存名称/端口/访问模式/允许列表");
        save.Click += (_, _) => SaveSelected();
        var copyAddr = MakeButton("复制访问地址", "复制局域网 rr:// 地址");
        copyAddr.Click += (_, _) => CopyAddress();
        var copyPub = MakeButton("复制服务端公钥", "生成并复制服务端公钥");
        copyPub.Click += (_, _) => CopyServerPub();
        var del = MakeButton("删除", "删除站点配置（不删文件）");
        del.Click += (_, _) => DeleteSelected();
        var close = MakeButton("关闭", "关闭窗口");
        close.Click += (_, _) => Close();
        buttons.Controls.AddRange(new Control[] { quick, custom, start, stop, save, copyAddr, copyPub, del, close });
        root.Controls.Add(buttons, 0, 1);
        root.SetColumnSpan(buttons, 2);

        Controls.Add(root);
        RefreshStations(null);
    }

    private static Button MakeButton(string text, string tip) => new Button
    {
        Text = text,
        AutoSize = true,
        MinimumSize = new Size(72, 30),
        Margin = new Padding(0, 0, 6, 4),
        TabStop = false
    }.WithTooltip(tip);

    private static void AddField(TableLayoutPanel panel, int row, string label, Control control)
    {
        panel.Controls.Add(new Label { Text = label, AutoSize = true, Anchor = AnchorStyles.Left, Margin = new Padding(0, 5, 10, 5) }, 0, row);
        control.Dock = DockStyle.Fill;
        control.Margin = new Padding(0, 4, 0, 4);
        panel.Controls.Add(control, 1, row);
    }

    private void RefreshStations(string? selectId)
    {
        List<StationInfo> stations;
        try
        {
            stations = bridge.Stations();
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "读取站点列表失败：" + ex.Message);
            return;
        }
        loading = true;
        list.BeginUpdate();
        list.Items.Clear();
        foreach (var s in stations) list.Items.Add(s);
        list.EndUpdate();
        var idx = 0;
        if (!string.IsNullOrEmpty(selectId))
        {
            var found = stations.FindIndex(s => s.Id == selectId);
            if (found >= 0) idx = found;
        }
        if (stations.Count > 0) list.SelectedIndex = idx;
        else list.ClearSelected();
        loading = false;
        LoadSelected();
    }

    private void LoadSelected()
    {
        var st = SelectedStation;
        if (st == null)
        {
            nameField.Text = "";
            dirField.Text = "";
            portField.Text = "";
            accessBox.SelectedIndex = 0;
            allowArea.Text = "";
            infoArea.Text = "选择左侧站点，或点击【快速建站…】/【自定义建站…】新建。\r\n\r\n目录约定：站点根目录下的 main.html 即网站主页，页面可引用目录内其它文件；上传的文件保存在 uploads/ 目录，通过 /uploads/文件名 访问。";
            return;
        }
        nameField.Text = st.Name;
        dirField.Text = st.Dir;
        portField.Text = st.Port.ToString();
        accessBox.SelectedIndex = st.KeyAccess ? 1 : 0;
        allowArea.Text = st.AllowClients;

        var sb = new StringBuilder();
        sb.Append("状态: ").Append(st.Running ? "运行中 ✔" : "未启动").Append('\n');
        sb.Append("目录: ").Append(st.Dir).Append('\n');
        sb.Append("访问地址: ").Append(string.IsNullOrEmpty(st.Url) ? "（未找到局域网 IPv4）" : st.Url).Append('\n');
        sb.Append("UDP 地址: ").Append(string.IsNullOrEmpty(st.Url) ? "" : st.Url.Replace("rr://", "rr+udp://")).Append('\n');
        sb.Append("模式: ").Append(st.KeyAccess ? "需要私钥访问" : "开放访问").Append('\n');
        if (!string.IsNullOrEmpty(st.ServerPub)) sb.Append("服务端公钥:\n").Append(st.ServerPub).Append('\n');
        else sb.Append("服务端公钥: 首次启动时自动生成\n");
        sb.Append("数据目录: ").Append(dataDir);
        infoArea.Text = sb.ToString().Replace("\r\n", "\n").Replace("\n", Environment.NewLine);
        infoArea.SelectionStart = 0;
        infoArea.ScrollToCaret();
    }

    private void QuickCreate()
    {
        var name = Ui.Prompt(this, "快速建站", "站点名称（同时作为快速模板标题）：", "我的站点");
        if (name == null) return;
        name = name.Trim();
        if (name.Length == 0) name = "我的站点";
        var port = AskPort();
        if (port == null) return;
        var key = Ui.Confirm(this, "访问模式",
            "这个站点是否需要“私钥才能访问”？\n选“否”为开放访问（客户端无需私钥，但数据流仍然加密）。");
        try
        {
            var id = bridge.QuickStation(name, port.Value, key ? "key" : "open");
            RefreshStations(id);
            var st = SelectedStation;
            Ui.Info(this, "已生成站点目录：\n" + (st?.Dir ?? "") + "\n\n其中 main.html 为主页，可直接编辑后重新访问。");
            StartSelected();
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "快速建站失败：" + ex.Message);
        }
    }

    private void CustomCreate()
    {
        using var picker = new FolderBrowserDialog
        {
            Description = "选择站点根目录（根目录里需要有 main.html）",
            UseDescriptionForTitle = true
        };
        if (picker.ShowDialog(this) != DialogResult.OK) return;
        var dir = picker.SelectedPath;
        try
        {
            bridge.ValidateSite(dir);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "不是有效的站点目录", ex.Message);
            return;
        }
        var name = Ui.Prompt(this, "自定义建站", "站点名称：", new DirectoryInfo(dir).Name);
        if (name == null) return;
        var port = AskPort();
        if (port == null) return;
        var key = Ui.Confirm(this, "访问模式", "这个站点是否需要“私钥才能访问”？");
        try
        {
            var id = bridge.AddStation(name, dir, port.Value, key ? "key" : "open");
            RefreshStations(id);
            StartSelected();
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "保存失败：" + ex.Message);
        }
    }

    private int? AskPort()
    {
        while (true)
        {
            var s = Ui.Prompt(this, "监听端口", "监听端口（TCP 与 UDP 使用同一端口号，1-65535）：", "9527");
            if (s == null) return null;
            if (int.TryParse(s.Trim(), out var p) && p >= 1 && p <= 65535) return p;
            Ui.Info(this, "端口无效，请输入 1-65535 的数字。");
        }
    }

    private void StartSelected()
    {
        var st = SelectedStation;
        if (st == null) return;
        if (st.Running)
        {
            Ui.Info(this, "该站点已经在运行中。");
            return;
        }
        try
        {
            bridge.StartStation(st.Id);
            RefreshStations(st.Id);
            var cur = SelectedStation ?? st;
            var extra = cur.KeyAccess
                ? "\n访问模式：需要私钥。请把【服务端公钥】填到客户端凭据里，并把客户端公钥粘到本页的允许列表后点【保存修改】。"
                : "\n访问模式：开放（仍全程加密）。";
            var msg = "站点已启动。\n本机访问：rr://127.0.0.1:" + cur.Port + "/\n"
                      + (string.IsNullOrEmpty(cur.Url) ? "" : "局域网访问：" + cur.Url + "\n") + extra;
            Ui.Info(this, msg);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "启动失败：" + ex.Message);
        }
    }

    private void StopSelected()
    {
        var st = SelectedStation;
        if (st == null) return;
        try
        {
            bridge.StopStation(st.Id);
            RefreshStations(st.Id);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "停止失败：" + ex.Message);
        }
    }

    private void SaveSelected()
    {
        var st = SelectedStation;
        if (st == null) return;
        if (!int.TryParse(portField.Text.Trim(), out var port) || port < 1 || port > 65535)
        {
            Ui.Info(this, "端口无效。");
            return;
        }
        var access = accessBox.SelectedIndex == 1 ? "key" : "open";
        var allow = allowArea.Text.Trim();
        try
        {
            var wasRunning = bridge.SaveStation(st.Id, nameField.Text.Trim(), port, access, allow);
            RefreshStations(st.Id);
            if (wasRunning) StartSelected();
            else Ui.Info(this, "已保存。");
        }
        catch (Exception ex)
        {
            Ui.Error(this, "配置有误", ex.Message);
        }
    }

    private void CopyAddress()
    {
        var st = SelectedStation;
        if (st == null) return;
        if (string.IsNullOrEmpty(st.Url))
        {
            Ui.Info(this, "当前没有可用的局域网地址，请先查看本机网络。");
            return;
        }
        try
        {
            Clipboard.SetText(st.Url);
            Ui.Info(this, "已复制：\n" + st.Url);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "复制失败：" + ex.Message);
        }
    }

    private void CopyServerPub()
    {
        var st = SelectedStation;
        if (st == null) return;
        try
        {
            var pub = bridge.StationPub(st.Id);
            RefreshStations(st.Id);
            Clipboard.SetText(pub);
            Ui.Info(this, "服务端公钥已复制到剪贴板，请填到客户端的【凭据设置】中对应站点的“服务端公钥”里。\n\n" + pub);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "生成/读取密钥失败：" + ex.Message);
        }
    }

    private void DeleteSelected()
    {
        var st = SelectedStation;
        if (st == null) return;
        if (!Ui.Confirm(this, "删除站点", "确定删除站点“" + st.Name + "”的配置吗？\n（不会删除站点目录里的文件）")) return;
        try
        {
            bridge.DeleteStation(st.Id);
            RefreshStations(null);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "删除失败：" + ex.Message);
        }
    }
}

internal static class ControlExtensions
{
    private static readonly List<ToolTip> Tips = new();

    public static T WithTooltip<T>(this T control, string tip) where T : Control
    {
        var tooltip = new ToolTip();
        tooltip.SetToolTip(control, tip);
        Tips.Add(tooltip);
        return control;
    }
}
