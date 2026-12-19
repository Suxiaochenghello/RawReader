using System.Drawing;

namespace RawReader.Desktop;

/// <summary>文件传输：通过当前标签页站点的 RRP 会话下载 / 上传（分块 + SHA-256 校验）。</summary>
internal sealed class TransferForm : Form
{
    private readonly MainForm owner;
    private readonly BridgeClient bridge;
    private readonly TextBox pathField = new();
    private readonly ProgressBar bar = new();
    private readonly TextBox log = new();
    private readonly Button downloadBtn = new();
    private readonly Button uploadBtn = new();
    private bool busy;

    public TransferForm(MainForm owner, BridgeClient bridge)
    {
        this.owner = owner;
        this.bridge = bridge;
        Text = "文件传输";
        StartPosition = FormStartPosition.CenterParent;
        ShowInTaskbar = false;
        MinimizeBox = false;
        MaximizeBox = false;
        AutoScaleMode = AutoScaleMode.Font;
        ClientSize = new Size(680, 470);
        MinimumSize = new Size(520, 360);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(10),
            ColumnCount = 1,
            RowCount = 5
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));

        root.Controls.Add(new Label
        {
            Text = "远程路径（相对站点根目录，如 /main.html、/uploads/a.txt）：",
            AutoSize = true,
            Margin = new Padding(0, 0, 0, 4)
        }, 0, 0);

        pathField.Dock = DockStyle.Fill;
        pathField.Text = owner.ActiveRemotePath;
        root.Controls.Add(pathField, 0, 1);

        var ops = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            AutoSize = true,
            FlowDirection = FlowDirection.LeftToRight,
            Padding = new Padding(0, 6, 0, 6)
        };
        downloadBtn.Text = "下载到…";
        downloadBtn.AutoSize = true;
        downloadBtn.MinimumSize = new Size(96, 30);
        downloadBtn.Margin = new Padding(0, 0, 8, 0);
        downloadBtn.Click += async (_, _) => await DoDownloadAsync();
        uploadBtn.Text = "上传文件…";
        uploadBtn.AutoSize = true;
        uploadBtn.MinimumSize = new Size(96, 30);
        uploadBtn.Click += async (_, _) => await DoUploadAsync();
        ops.Controls.Add(downloadBtn);
        ops.Controls.Add(uploadBtn);
        root.Controls.Add(ops, 0, 2);

        bar.Dock = DockStyle.Fill;
        bar.Minimum = 0;
        bar.Maximum = 100;
        bar.Height = 20;
        bar.Margin = new Padding(0, 0, 0, 6);
        root.Controls.Add(bar, 0, 3);

        log.Multiline = true;
        log.ReadOnly = true;
        log.ScrollBars = ScrollBars.Vertical;
        log.Dock = DockStyle.Fill;
        log.Font = new Font(FontFamily.GenericMonospace, 9f);
        log.BackColor = SystemColors.Window;
        root.Controls.Add(log, 0, 4);

        Controls.Add(root);
        Log("当前标签页地址：" + (string.IsNullOrEmpty(owner.ActiveTargetUrl) ? "-" : owner.ActiveTargetUrl));
        Log("说明：传输走当前标签页所在站点的 RRP 会话（AES-256-GCM 加密）；上传文件保存在站点目录 uploads/ 下，可通过 /uploads/文件名 访问。");
    }

    private void Log(string message)
    {
        log.AppendText(message + Environment.NewLine);
        log.SelectionStart = log.TextLength;
        log.ScrollToCaret();
    }

    private void SetBusy(bool value)
    {
        busy = value;
        downloadBtn.Enabled = !value;
        uploadBtn.Enabled = !value;
        if (!value)
        {
            bar.Style = ProgressBarStyle.Continuous;
            bar.Value = 0;
        }
        else
        {
            bar.Style = ProgressBarStyle.Continuous;
            bar.Value = 0;
        }
    }

    private void OnProgress(long done, long total)
    {
        if (total > 0)
        {
            if (bar.Style != ProgressBarStyle.Continuous) bar.Style = ProgressBarStyle.Continuous;
            bar.Value = (int)Math.Min(100, done * 100 / total);
        }
        else if (bar.Style != ProgressBarStyle.Marquee)
        {
            bar.Style = ProgressBarStyle.Marquee;
        }
    }

    private async Task DoDownloadAsync()
    {
        if (busy) return;
        var path = pathField.Text.Trim();
        if (path.Length == 0) path = "/";
        if (!path.StartsWith('/')) path = "/" + path;
        var name = path[(path.LastIndexOf('/') + 1)..];
        if (name.Length == 0) name = "index.html";
        var baseUrl = owner.ActiveBaseUrl;
        if (baseUrl == null)
        {
            Ui.Error(this, "错误", "当前标签页不是 rr:// 站点页面");
            return;
        }
        using var dialog = new SaveFileDialog { Title = "保存到…", FileName = name, OverwritePrompt = true };
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        var dest = dialog.FileName;

        SetBusy(true);
        Log("开始下载 " + path + " → " + dest);
        var progress = new Progress<(long done, long total)>(p => OnProgress(p.done, p.total));
        try
        {
            await Task.Run(() => bridge.Download(baseUrl, path, dest,
                (done, total) => ((IProgress<(long, long)>)progress).Report((done, total))));
            Log("下载完成：" + dest + "  (" + new FileInfo(dest).Length + " 字节)");
        }
        catch (Exception ex)
        {
            Log("下载失败：" + ex.Message);
            Ui.Error(this, "错误", "下载失败：" + ex.Message);
        }
        finally
        {
            SetBusy(false);
        }
    }

    private async Task DoUploadAsync()
    {
        if (busy) return;
        using var dialog = new OpenFileDialog { Title = "选择要上传的文件", CheckFileExists = true };
        if (dialog.ShowDialog(this) != DialogResult.OK) return;
        var src = dialog.FileName;
        var remote = Ui.Prompt(this, "上传文件", "上传到站点内的相对路径：", "uploads/" + Path.GetFileName(src));
        if (remote == null) return;
        var remotePath = remote.Trim();
        if (remotePath.Length == 0) return;
        var baseUrl = owner.ActiveBaseUrl;
        if (baseUrl == null)
        {
            Ui.Error(this, "错误", "当前标签页不是 rr:// 站点页面");
            return;
        }

        SetBusy(true);
        Log("开始上传 " + src + " → " + remotePath);
        var progress = new Progress<(long done, long total)>(p => OnProgress(p.done, p.total));
        try
        {
            await Task.Run(() => bridge.Upload(baseUrl, src, remotePath,
                (done, total) => ((IProgress<(long, long)>)progress).Report((done, total))));
            Log("上传完成：" + remotePath + "（站点内访问路径 /" + remotePath.TrimStart('/') + "）");
        }
        catch (Exception ex)
        {
            Log("上传失败：" + ex.Message);
            Ui.Error(this, "错误", "上传失败：" + ex.Message);
        }
        finally
        {
            SetBusy(false);
        }
    }
}
