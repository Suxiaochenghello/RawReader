package com.rawreader.desktop.ui;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.client.RrpUrl;
import com.rawreader.desktop.AppContext;
import com.rawreader.desktop.browser.BrowserTab;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.io.File;

/** 文件传输：通过当前标签页站点的 RRP 会话下载 / 上传（分块 + SHA-256 校验）。 */
public final class TransferDialog extends JDialog {
    private final BrowserFrame owner;
    private final AppContext ctx;
    private final JTextField pathField = new JTextField();
    private final JProgressBar bar = new JProgressBar(0, 100);
    private final JTextArea log = new JTextArea(8, 50);
    private final JButton downloadBtn = new JButton("下载到…");
    private final JButton uploadBtn = new JButton("上传文件…");
    private boolean busy = false;

    public TransferDialog(BrowserFrame owner, AppContext ctx) {
        super(owner, "文件传输", true);
        this.owner = owner;
        this.ctx = ctx;
        setSize(640, 440);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(8, 8));
        ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel top = new JPanel(new BorderLayout(6, 6));
        JLabel tip = new JLabel("远程路径（相对站点根目录，如 /main.html、/uploads/a.txt）：");
        top.add(tip, BorderLayout.NORTH);

        BrowserTab tab = owner.getActiveTab();
        String defaultPath = "/";
        if (tab != null && tab.url != null) {
            try {
                defaultPath = RrpUrl.parse(tab.url).path;
            } catch (Exception ignored) {
            }
        }
        pathField.setText(defaultPath);
        top.add(pathField, BorderLayout.CENTER);

        JPanel ops = new JPanel(new GridLayout(1, 2, 6, 6));
        ops.add(downloadBtn);
        ops.add(uploadBtn);
        top.add(ops, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);

        JPanel mid = new JPanel(new BorderLayout(4, 4));
        mid.add(bar, BorderLayout.NORTH);
        log.setEditable(false);
        mid.add(new JScrollPane(log), BorderLayout.CENTER);
        add(mid, BorderLayout.CENTER);

        downloadBtn.addActionListener(e -> doDownload());
        uploadBtn.addActionListener(e -> doUpload());

        log("当前标签页地址：" + (tab == null ? "-" : tab.url));
        log("说明：传输走当前标签页所在站点的 RRP 会话（AES-256-GCM 加密）；上传文件保存在站点目录 uploads/ 下，可通过 /uploads/文件名 访问。");
    }

    private void log(String s) {
        SwingUtilities.invokeLater(() -> {
            log.append(s + "\n");
            log.setCaretPosition(log.getDocument().getLength());
        });
    }

    private RrpUrl currentSite() throws Exception {
        BrowserTab tab = owner.getActiveTab();
        if (tab == null || tab.url == null || !RrpUrl.isRrpUrl(tab.url)) {
            throw new IllegalStateException("当前标签页不是 rr:// 站点页面");
        }
        return RrpUrl.parse(tab.url);
    }

    private void setBusy(boolean b) {
        busy = b;
        downloadBtn.setEnabled(!b);
        uploadBtn.setEnabled(!b);
        bar.setIndeterminate(false);
        if (!b) bar.setValue(0);
    }

    private void doDownload() {
        if (busy) return;
        String path = pathField.getText().trim();
        if (path.isEmpty()) path = "/";
        if (!path.startsWith("/")) path = "/" + path;
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("保存到…");
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty()) name = "index.html";
        fc.setSelectedFile(new File(name));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dest = fc.getSelectedFile();
        final String remotePath = path;
        setBusy(true);
        log("开始下载 " + remotePath + " → " + dest.getAbsolutePath());
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                RrpUrl u = currentSite();
                RrpClient client = ctx.clientFor(u.scheme, u.host, u.port);
                client.download(remotePath, dest, (done, total) -> SwingUtilities.invokeLater(() -> {
                    if (total > 0) {
                        bar.setValue((int) Math.min(100, done * 100 / total));
                        bar.setStringPainted(true);
                    } else {
                        bar.setIndeterminate(true);
                    }
                }));
                return null;
            }

            @Override
            protected void done() {
                setBusy(false);
                try {
                    get();
                    log("下载完成：" + dest.getAbsolutePath() + "  (" + dest.length() + " 字节)");
                } catch (Exception ex) {
                    Throwable c = ex.getCause() == null ? ex : ex.getCause();
                    log("下载失败：" + c.getMessage());
                    JOptionPane.showMessageDialog(TransferDialog.this, "下载失败：" + c.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void doUpload() {
        if (busy) return;
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("选择要上传的文件");
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File src = fc.getSelectedFile();
        String remote = JOptionPane.showInputDialog(this, "上传到站点内的相对路径：", "uploads/" + src.getName());
        if (remote == null) return;
        final String remotePath = remote.trim();
        if (remotePath.isEmpty()) return;
        setBusy(true);
        log("开始上传 " + src.getAbsolutePath() + " → " + remotePath);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                RrpUrl u = currentSite();
                RrpClient client = ctx.clientFor(u.scheme, u.host, u.port);
                client.upload(src, remotePath, (done, total) -> SwingUtilities.invokeLater(() -> {
                    if (total > 0) {
                        bar.setValue((int) Math.min(100, done * 100 / total));
                        bar.setStringPainted(true);
                    }
                }));
                return null;
            }

            @Override
            protected void done() {
                setBusy(false);
                try {
                    get();
                    log("上传完成：" + remotePath + "，访问地址 " + pathField.getText() + " 所在站点的 /" + remotePath.replaceFirst("^/+", ""));
                } catch (Exception ex) {
                    Throwable c = ex.getCause() == null ? ex : ex.getCause();
                    log("上传失败：" + c.getMessage());
                    JOptionPane.showMessageDialog(TransferDialog.this, "上传失败：" + c.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }
}
