using System.Drawing;

namespace RawReader.Desktop;

/// <summary>凭据设置：站点 → 客户端私钥 + 服务端公钥 的“字典”编辑界面。</summary>
internal sealed class CredentialsForm : Form
{
    private readonly BridgeClient bridge;
    private readonly ListBox list = new();
    private readonly TextBox nameField = new();
    private readonly TextBox urlField = new();
    private readonly TextBox clientKeyArea = new();
    private readonly TextBox serverPubArea = new();
    private readonly TextBox clientPubArea = new();
    private string currentId = "";
    private bool loading;

    private CredentialInfo? SelectedCredential => list.SelectedItem as CredentialInfo;

    public CredentialsForm(BridgeClient bridge, IWin32Window owner)
    {
        this.bridge = bridge;
        Text = "凭据设置 · 站点访问凭据字典";
        StartPosition = FormStartPosition.CenterParent;
        ShowInTaskbar = false;
        MinimizeBox = false;
        MaximizeBox = false;
        AutoScaleMode = AutoScaleMode.Font;
        ClientSize = new Size(1020, 690);
        MinimumSize = new Size(840, 560);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(10),
            ColumnCount = 1,
            RowCount = 3
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var tip = new Label
        {
            AutoSize = true,
            MaximumSize = new Size(980, 0),
            Text = "字典：每个站点一条记录 = 站点地址 → 客户端私钥（RRKEY1…，访问“需要私钥”的站点时必填）+ 服务端公钥（RRPUB1…，钉住服务端身份）。" +
                   "把生成的客户端公钥填到服务端允许列表；服务端公钥在“我的站点 → 复制服务端公钥”里获取。地址按主机:端口匹配，rr:// 或 rr+udp:// 均可。",
            Margin = new Padding(2, 2, 2, 8)
        };
        root.Controls.Add(tip, 0, 0);

        var body = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 2,
            RowCount = 1
        };
        body.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 290));
        body.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        body.RowStyles.Add(new RowStyle(SizeType.Percent, 100));

        var leftGroup = new GroupBox { Text = "站点字典", Dock = DockStyle.Fill, Padding = new Padding(8) };
        list.Dock = DockStyle.Fill;
        list.IntegralHeight = false;
        list.Font = new Font(Font.FontFamily, 10f);
        list.SelectedIndexChanged += (_, _) => { if (!loading) LoadSelected(); };
        leftGroup.Controls.Add(list);
        body.Controls.Add(leftGroup, 0, 0);

        var form = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(8, 0, 0, 0),
            ColumnCount = 1,
            RowCount = 10
        };
        form.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (var i = 0; i < 10; i++)
            form.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        form.RowStyles[5] = new RowStyle(SizeType.Absolute, 128);
        form.RowStyles[7] = new RowStyle(SizeType.Absolute, 106);
        form.RowStyles[9] = new RowStyle(SizeType.Absolute, 92);

        form.Controls.Add(MakeLabel("名称（备注）"), 0, 0);
        nameField.Dock = DockStyle.Fill;
        form.Controls.Add(nameField, 0, 1);
        form.Controls.Add(MakeLabel("站点地址（rr://主机:端口/）"), 0, 2);
        urlField.Dock = DockStyle.Fill;
        form.Controls.Add(urlField, 0, 3);
        form.Controls.Add(MakeLabel("客户端私钥（RRKEY1:…，需要私钥访问时填写；开放站点留空）"), 0, 4);
        clientKeyArea.Multiline = true;
        clientKeyArea.ScrollBars = ScrollBars.Vertical;
        clientKeyArea.WordWrap = true;
        clientKeyArea.Dock = DockStyle.Fill;
        clientKeyArea.Font = new Font(FontFamily.GenericMonospace, 9f);
        form.Controls.Add(clientKeyArea, 0, 5);
        form.Controls.Add(MakeLabel("服务端公钥（RRPUB1:…，可选但建议填，用于校验服务端身份）"), 0, 6);
        serverPubArea.Multiline = true;
        serverPubArea.ScrollBars = ScrollBars.Vertical;
        serverPubArea.WordWrap = true;
        serverPubArea.Dock = DockStyle.Fill;
        serverPubArea.Font = new Font(FontFamily.GenericMonospace, 9f);
        form.Controls.Add(serverPubArea, 0, 7);
        form.Controls.Add(MakeLabel("你的客户端公钥（生成后显示在这里，复制给服务端填到“允许的客户端公钥”）"), 0, 8);
        clientPubArea.Multiline = true;
        clientPubArea.ReadOnly = true;
        clientPubArea.ScrollBars = ScrollBars.Vertical;
        clientPubArea.WordWrap = true;
        clientPubArea.Dock = DockStyle.Fill;
        clientPubArea.Font = new Font(FontFamily.GenericMonospace, 9f);
        clientPubArea.BackColor = SystemColors.Window;
        form.Controls.Add(clientPubArea, 0, 9);

        body.Controls.Add(form, 1, 0);
        root.Controls.Add(body, 0, 1);

        var buttons = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            WrapContents = true,
            Padding = new Padding(0, 8, 0, 0)
        };
        var addBtn = MakeButton("新建");
        addBtn.Click += (_, _) => NewCredential();
        var genBtn = MakeButton("生成客户端密钥对");
        genBtn.Click += (_, _) => GenerateKey();
        var copyPubBtn = MakeButton("复制客户端公钥");
        copyPubBtn.Click += (_, _) => CopyClientPub();
        var saveBtn = MakeButton("保存");
        saveBtn.Click += (_, _) => SaveCurrent();
        var delBtn = MakeButton("删除");
        delBtn.Click += (_, _) => DeleteCurrent();
        var closeBtn = MakeButton("关闭");
        closeBtn.Click += (_, _) => Close();
        buttons.Controls.AddRange(new Control[] { addBtn, genBtn, copyPubBtn, saveBtn, delBtn, closeBtn });
        root.Controls.Add(buttons, 0, 2);

        Controls.Add(root);
        RefreshCreds(null);
    }

    private static Label MakeLabel(string text) => new()
    {
        Text = text,
        AutoSize = true,
        Margin = new Padding(0, 6, 0, 2)
    };

    private static Button MakeButton(string text) => new()
    {
        Text = text,
        AutoSize = true,
        MinimumSize = new Size(72, 30),
        Margin = new Padding(0, 0, 6, 4),
        TabStop = false
    };

    private void ClearFields()
    {
        nameField.Text = "";
        urlField.Text = "";
        clientKeyArea.Text = "";
        serverPubArea.Text = "";
        clientPubArea.Text = "";
    }

    private void RefreshCreds(string? selectId)
    {
        List<CredentialInfo> creds;
        try
        {
            creds = bridge.Credentials();
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "读取凭据失败：" + ex.Message);
            return;
        }
        loading = true;
        list.BeginUpdate();
        list.Items.Clear();
        foreach (var c in creds) list.Items.Add(c);
        list.EndUpdate();
        var idx = 0;
        if (!string.IsNullOrEmpty(selectId))
        {
            var found = creds.FindIndex(c => c.Id == selectId);
            if (found >= 0) idx = found;
        }
        if (creds.Count > 0) list.SelectedIndex = idx;
        else list.ClearSelected();
        loading = false;
        LoadSelected();
    }

    private void LoadSelected()
    {
        var c = SelectedCredential;
        if (c == null)
        {
            currentId = "";
            ClearFields();
            return;
        }
        currentId = c.Id;
        nameField.Text = c.Name;
        urlField.Text = c.Url;
        clientKeyArea.Text = c.ClientKey;
        serverPubArea.Text = c.ServerPub;
        clientPubArea.Text = c.ClientPub;
    }

    private void NewCredential()
    {
        loading = true;
        list.ClearSelected();
        currentId = "";
        loading = false;
        ClearFields();
    }

    private void GenerateKey()
    {
        try
        {
            var (priv, pub) = bridge.GenerateKey();
            clientKeyArea.Text = priv;
            clientPubArea.Text = pub;
            if (nameField.Text.Trim().Length == 0) nameField.Text = "我的客户端密钥";
            Ui.Info(this, "已生成客户端密钥对（私钥已填入输入框，记得点【保存】）。\n\n客户端公钥（复制给服务端允许列表）：\n" + pub);
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "生成密钥失败：" + ex.Message);
        }
    }

    private void CopyClientPub()
    {
        var pub = clientPubArea.Text.Trim();
        if (pub.Length == 0)
        {
            Ui.Info(this, "还没有客户端公钥，先点【生成客户端密钥对】或填入私钥后保存。");
            return;
        }
        try
        {
            Clipboard.SetText(pub);
            Ui.Info(this, "客户端公钥已复制。");
        }
        catch (Exception ex)
        {
            Ui.Error(this, "错误", "复制失败：" + ex.Message);
        }
    }

    private void SaveCurrent()
    {
        try
        {
            var id = bridge.SaveCredential(currentId, nameField.Text.Trim(), urlField.Text.Trim(),
                clientKeyArea.Text.Trim(), serverPubArea.Text.Trim());
            currentId = id;
            RefreshCreds(id);
            Ui.Info(this, "已保存。标签页重新加载后会使用新凭据。");
        }
        catch (Exception ex)
        {
            Ui.Info(this, ex.Message);
        }
    }

    private void DeleteCurrent()
    {
        if (string.IsNullOrEmpty(currentId))
        {
            Ui.Info(this, "请先在左侧选择一个站点记录。");
            return;
        }
        if (!Ui.Confirm(this, "删除凭据", "确定删除这条站点凭据吗？")) return;
        try
        {
            bridge.DeleteCredential(currentId);
        }
        catch (Exception ex)
        {
            Ui.Info(this, "保存失败：" + ex.Message);
        }
        currentId = "";
        loading = true;
        list.ClearSelected();
        loading = false;
        ClearFields();
        RefreshCreds(null);
    }
}
