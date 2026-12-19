using System.Drawing;
using System.Text;

namespace RawReader.Desktop;

/// <summary>Small WinForms message/prompt helpers shared by the dialogs.</summary>
internal static class Ui
{
    public static void Info(IWin32Window? owner, string message) => Info(owner, "提示", message);

    public static void Info(IWin32Window? owner, string title, string message) =>
        MessageBox.Show(owner, WrapLongLines(message), title, MessageBoxButtons.OK, MessageBoxIcon.Information);

    public static void Error(IWin32Window? owner, string title, string message) =>
        MessageBox.Show(owner, WrapLongLines(message), title, MessageBoxButtons.OK, MessageBoxIcon.Error);

    /// <summary>
    /// WinForms MessageBox does not wrap very long unbroken tokens (keys, URLs) and turns into a tall column;
    /// insert hard line breaks at a readable width for display only.
    /// </summary>
    private static string WrapLongLines(string text, int width = 72)
    {
        if (string.IsNullOrEmpty(text)) return text;
        var normalized = text.Replace("\r\n", "\n").Replace('\r', '\n');
        var sb = new StringBuilder();
        foreach (var rawLine in normalized.Split('\n'))
        {
            var line = rawLine;
            if (line.Length <= width)
            {
                sb.AppendLine(line);
                continue;
            }
            for (var i = 0; i < line.Length; i += width)
            {
                sb.AppendLine(line.Substring(i, Math.Min(width, line.Length - i)));
            }
        }
        return sb.ToString().TrimEnd();
    }

    public static bool Confirm(IWin32Window? owner, string title, string message) =>
        MessageBox.Show(owner, message, title, MessageBoxButtons.YesNo, MessageBoxIcon.Question,
            MessageBoxDefaultButton.Button2) == DialogResult.Yes;

    public static string? Prompt(IWin32Window? owner, string title, string message, string initial = "")
    {
        using var dialog = new InputDialog(title, message, initial);
        return dialog.ShowDialog(owner) == DialogResult.OK ? dialog.Value : null;
    }
}

internal sealed class InputDialog : Form
{
    private readonly TextBox box;

    public string Value => box.Text;

    public InputDialog(string title, string message, string initial)
    {
        Text = title;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        MinimizeBox = false;
        ShowInTaskbar = false;
        StartPosition = FormStartPosition.CenterParent;
        AutoScaleMode = AutoScaleMode.Font;
        ClientSize = new Size(480, 190);

        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(14, 12, 14, 10),
            ColumnCount = 1,
            RowCount = 3
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        var label = new Label
        {
            Text = message,
            AutoSize = true,
            MaximumSize = new Size(452, 0),
            Margin = new Padding(0, 0, 0, 8)
        };
        box = new TextBox
        {
            Text = initial ?? "",
            Dock = DockStyle.Fill,
            Margin = new Padding(0, 0, 0, 8)
        };
        var buttons = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            FlowDirection = FlowDirection.RightToLeft,
            AutoSize = true,
            Margin = new Padding(0, 4, 0, 0)
        };
        var ok = new Button { Text = "确定", DialogResult = DialogResult.OK, Width = 88, Height = 30, Margin = new Padding(6, 0, 0, 0) };
        var cancel = new Button { Text = "取消", DialogResult = DialogResult.Cancel, Width = 88, Height = 30 };
        buttons.Controls.Add(ok);
        buttons.Controls.Add(cancel);

        root.Controls.Add(label, 0, 0);
        root.Controls.Add(box, 0, 1);
        root.Controls.Add(buttons, 0, 2);
        Controls.Add(root);
        AcceptButton = ok;
        CancelButton = cancel;
        Shown += (_, _) => { box.Focus(); box.SelectAll(); };
    }
}
