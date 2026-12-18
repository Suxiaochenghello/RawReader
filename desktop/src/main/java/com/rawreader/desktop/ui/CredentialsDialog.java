package com.rawreader.desktop.ui;

import com.rawreader.core.client.RrpUrl;
import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.store.CredentialStore;
import com.rawreader.desktop.AppContext;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

/** 凭据设置：站点 → 客户端私钥 + 服务端公钥 的“字典”编辑界面。 */
public final class CredentialsDialog extends JDialog {
    private final AppContext ctx;
    private final DefaultListModel<CredentialStore.Credential> model = new DefaultListModel<>();
    private final JList<CredentialStore.Credential> list = new JList<>(model);
    private final JTextField nameField = new JTextField();
    private final JTextField urlField = new JTextField();
    private final JTextArea clientKeyArea = new JTextArea(6, 40);
    private final JTextArea serverPubArea = new JTextArea(5, 40);
    private final JTextArea clientPubArea = new JTextArea(4, 40);
    private String currentId = "";
    private boolean loading = false;

    public CredentialsDialog(BrowserFrame owner, AppContext ctx) {
        super(owner, "凭据设置 · 站点访问凭据字典", true);
        this.ctx = ctx;
        setSize(1000, 680);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(10, 10));
        ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JLabel tip = new JLabel("<html><div style='padding:2px 0 6px 0'>字典：每个站点一条记录 = <b>站点地址</b> → <b>客户端私钥</b>（RRKEY1…，访问“需要私钥”的站点时必填）+ <b>服务端公钥</b>（RRPUB1…，钉住服务端身份）。"
                + "把生成的<b>客户端公钥</b>填到服务端允许列表；服务端公钥在“我的站点 → 复制服务端公钥”里获取。地址按主机:端口匹配，rr:// 或 rr+udp:// 均可。</div></html>");
        add(tip, BorderLayout.NORTH);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                CredentialStore.Credential c = (CredentialStore.Credential) value;
                String label = (c.name == null || c.name.isEmpty() ? "未命名" : c.name)
                        + (c.url == null || c.url.isEmpty() ? "" : "  ·  " + c.url);
                return super.getListCellRendererComponent(l, label, index, isSelected, cellHasFocus);
            }
        });
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadSelected();
        });
        JScrollPane left = new JScrollPane(list);
        left.setPreferredSize(new Dimension(280, 0));
        left.setBorder(BorderFactory.createTitledBorder("站点字典"));
        add(left, BorderLayout.WEST);

        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 0));

        form.add(label("名称（备注）"));
        nameField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        form.add(nameField);
        form.add(Box.createVerticalStrut(8));

        form.add(label("站点地址（rr://主机:端口/）"));
        urlField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 30));
        form.add(urlField);
        form.add(Box.createVerticalStrut(8));

        form.add(label("客户端私钥（RRKEY1:…，需要私钥访问时填写；开放站点留空）"));
        clientKeyArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        clientKeyArea.setLineWrap(true);
        JScrollPane ck = new JScrollPane(clientKeyArea);
        ck.setPreferredSize(new Dimension(100, 130));
        form.add(ck);
        form.add(Box.createVerticalStrut(8));

        form.add(label("服务端公钥（RRPUB1:…，可选但建议填，用于校验服务端身份）"));
        serverPubArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        serverPubArea.setLineWrap(true);
        JScrollPane sp = new JScrollPane(serverPubArea);
        sp.setPreferredSize(new Dimension(100, 110));
        form.add(sp);
        form.add(Box.createVerticalStrut(8));

        form.add(label("你的客户端公钥（生成后显示在这里，复制给服务端填到“允许的客户端公钥”）"));
        clientPubArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        clientPubArea.setLineWrap(true);
        clientPubArea.setEditable(false);
        JScrollPane cp = new JScrollPane(clientPubArea);
        cp.setPreferredSize(new Dimension(100, 90));
        form.add(cp);
        add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton addBtn = new JButton("新建");
        addBtn.addActionListener(e -> {
            list.clearSelection();
            loading = true;
            currentId = "";
            nameField.setText("");
            urlField.setText("");
            clientKeyArea.setText("");
            serverPubArea.setText("");
            clientPubArea.setText("");
            loading = false;
        });
        JButton genBtn = new JButton("生成客户端密钥对");
        genBtn.addActionListener(e -> {
            KeyBundle k = HybridCrypto.generateKeyBundle();
            clientKeyArea.setText(k.encodePrivate());
            clientPubArea.setText(k.encodePublic());
            if (nameField.getText().trim().isEmpty()) nameField.setText("我的客户端密钥");
            JOptionPane.showMessageDialog(this, "已生成客户端密钥对（私钥已填入输入框，记得点【保存】）。\n\n客户端公钥（复制给服务端允许列表）：\n" + k.encodePublic());
        });
        JButton copyPubBtn = new JButton("复制客户端公钥");
        copyPubBtn.addActionListener(e -> {
            String pub = clientPubArea.getText().trim();
            if (pub.isEmpty()) {
                JOptionPane.showMessageDialog(this, "还没有客户端公钥，先点【生成客户端密钥对】或填入私钥后保存。");
                return;
            }
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(pub), null);
            JOptionPane.showMessageDialog(this, "客户端公钥已复制。");
        });
        JButton saveBtn = new JButton("保存");
        saveBtn.addActionListener(e -> saveCurrent());
        JButton delBtn = new JButton("删除");
        delBtn.addActionListener(e -> deleteCurrent());
        JButton closeBtn = new JButton("关闭");
        closeBtn.addActionListener(e -> dispose());
        buttons.add(addBtn);
        buttons.add(genBtn);
        buttons.add(copyPubBtn);
        buttons.add(saveBtn);
        buttons.add(delBtn);
        buttons.add(closeBtn);
        add(buttons, BorderLayout.SOUTH);

        refresh(null);
    }

    private JLabel label(String text) {
        JLabel l = new JLabel(text);
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        l.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
        return l;
    }

    private void refresh(String selectId) {
        model.clear();
        for (CredentialStore.Credential c : ctx.credentials.list()) model.addElement(c);
        if (model.isEmpty()) {
            loadSelected();
            return;
        }
        int idx = 0;
        if (selectId != null && !selectId.isEmpty()) {
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).id.equals(selectId)) {
                    idx = i;
                    break;
                }
            }
        }
        list.setSelectedIndex(idx);
        loadSelected();
    }

    private void loadSelected() {
        if (loading) return;
        CredentialStore.Credential c = list.getSelectedValue();
        loading = true;
        try {
            if (c == null) {
                return;
            }
            currentId = c.id;
            nameField.setText(c.name == null ? "" : c.name);
            urlField.setText(c.url == null ? "" : c.url);
            clientKeyArea.setText(c.clientKey == null ? "" : c.clientKey);
            serverPubArea.setText(c.serverPub == null ? "" : c.serverPub);
            clientPubArea.setText(publicFromPrivate(c.clientKey));
        } finally {
            loading = false;
        }
    }

    private static String publicFromPrivate(String keyText) {
        try {
            if (keyText == null || !KeyBundle.isKeyText(keyText)) return "";
            KeyBundle k = KeyBundle.decode(keyText);
            if (!k.hasPrivate()) return "";
            return k.encodePublic();
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void saveCurrent() {
        String name = nameField.getText().trim();
        String url = urlField.getText().trim();
        if (url.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请填写站点地址，例如 rr://192.168.1.10:9527/");
            return;
        }
        try {
            RrpUrl.parse(url);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "站点地址格式不正确：" + ex.getMessage());
            return;
        }
        String ck = clientKeyArea.getText().trim();
        KeyBundle clientKeys = null;
        if (!ck.isEmpty()) {
            try {
                clientKeys = KeyBundle.decode(ck);
                if (!clientKeys.hasPrivate()) {
                    JOptionPane.showMessageDialog(this, "“客户端私钥”这里必须填 RRKEY1 开头的私钥文本（RRPUB1 是公钥，不能当私钥用）。");
                    return;
                }
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(this, "客户端私钥格式错误：" + ex.getMessage());
                return;
            }
        }
        String sp = serverPubArea.getText().trim();
        if (!sp.isEmpty()) {
            try {
                KeyBundle.decode(sp);
            } catch (RuntimeException ex) {
                JOptionPane.showMessageDialog(this, "服务端公钥格式错误：" + ex.getMessage());
                return;
            }
        }
        CredentialStore.Credential c = new CredentialStore.Credential();
        c.id = currentId == null ? "" : currentId;
        c.name = name.isEmpty() ? url : name;
        c.url = url;
        c.clientKey = ck;
        c.serverPub = sp;
        ctx.credentials.upsert(c);
        try {
            ctx.credentials.save();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "保存凭据文件失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
            return;
        }
        ctx.dropClients();
        refresh(c.id);
        clientPubArea.setText(clientKeys == null ? "" : clientKeys.encodePublic());
        JOptionPane.showMessageDialog(this, "已保存。标签页重新加载后会使用新凭据。");
    }

    private void deleteCurrent() {
        if (currentId == null || currentId.isEmpty()) {
            JOptionPane.showMessageDialog(this, "请先在左侧选择一个站点记录。");
            return;
        }
        int r = JOptionPane.showConfirmDialog(this, "确定删除这条站点凭据吗？", "删除凭据", JOptionPane.YES_NO_OPTION);
        if (r != JOptionPane.YES_OPTION) return;
        ctx.credentials.remove(currentId);
        try {
            ctx.credentials.save();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage());
        }
        ctx.dropClients();
        currentId = "";
        list.clearSelection();
        loading = true;
        nameField.setText("");
        urlField.setText("");
        clientKeyArea.setText("");
        serverPubArea.setText("");
        clientPubArea.setText("");
        loading = false;
        refresh(null);
    }
}
