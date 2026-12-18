package com.rawreader.desktop.ui;

import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.station.StationManager;
import com.rawreader.core.store.StationStore;
import com.rawreader.desktop.AppContext;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** “我的站点”：客户端内建站（快速 / 自定义）+ 开服 / 停服 / 访问控制。 */
public final class SitesDialog extends JDialog {
    private final AppContext ctx;
    private final DefaultListModel<StationStore.Station> model = new DefaultListModel<>();
    private final JList<StationStore.Station> list = new JList<>(model);
    private final JTextField nameField = new JTextField();
    private final JTextField dirField = new JTextField();
    private final JTextField portField = new JTextField();
    private final JComboBox<String> accessBox = new JComboBox<>(new String[]{"开放访问（无需私钥，仍全程加密）", "需要私钥访问（双层签名信封）"});
    private final JTextArea allowArea = new JTextArea(6, 30);
    private final JTextArea infoArea = new JTextArea(8, 30);
    private boolean loading = false;

    public SitesDialog(BrowserFrame owner, AppContext ctx) {
        super(owner, "我的站点 · 客户端内建站", true);
        this.ctx = ctx;
        setSize(960, 640);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(10, 10));
        ((JPanel) getContentPane()).setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFont(list.getFont().deriveFont(13f));
        list.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) loadSelected();
        });
        JScrollPane left = new JScrollPane(list);
        left.setPreferredSize(new Dimension(250, 0));
        left.setBorder(BorderFactory.createTitledBorder("站点列表"));
        add(left, BorderLayout.WEST);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("站点配置"));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(5, 6, 5, 6);
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.gridx = 0;
        gc.gridy = 0;
        gc.weightx = 0;
        form.add(new JLabel("站点名称"), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        form.add(nameField, gc);
        gc.gridx = 0;
        gc.gridy++;
        gc.weightx = 0;
        form.add(new JLabel("站点目录"), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        dirField.setEditable(false);
        form.add(dirField, gc);
        gc.gridx = 0;
        gc.gridy++;
        gc.weightx = 0;
        form.add(new JLabel("端口（TCP+UDP）"), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        form.add(portField, gc);
        gc.gridx = 0;
        gc.gridy++;
        gc.weightx = 0;
        form.add(new JLabel("访问模式"), gc);
        gc.gridx = 1;
        gc.weightx = 1;
        form.add(accessBox, gc);

        gc.gridx = 0;
        gc.gridy++;
        gc.gridwidth = 2;
        gc.weighty = 0;
        JLabel allowTip = new JLabel("允许的客户端公钥（每行一个 RRPUB1…，仅“需要私钥访问”时生效）");
        form.add(allowTip, gc);
        gc.gridy++;
        allowArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 11));
        allowArea.setLineWrap(true);
        allowArea.setWrapStyleWord(false);
        JScrollPane allowScroll = new JScrollPane(allowArea);
        allowScroll.setPreferredSize(new Dimension(100, 110));
        form.add(allowScroll, gc);

        gc.gridy++;
        infoArea.setEditable(false);
        infoArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        infoArea.setLineWrap(true);
        JScrollPane infoScroll = new JScrollPane(infoArea);
        infoScroll.setPreferredSize(new Dimension(100, 130));
        infoScroll.setBorder(BorderFactory.createTitledBorder("运行状态 / 访问地址 / 服务端公钥"));
        form.add(infoScroll, gc);

        add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton quick = new JButton("快速建站…");
        quick.setToolTipText("用内置模板生成站点并保存");
        quick.addActionListener(e -> quickCreate());
        JButton custom = new JButton("自定义建站…");
        custom.setToolTipText("选择一个包含 main.html 的目录作为站点根");
        custom.addActionListener(e -> customCreate());
        JButton start = new JButton("启动");
        start.addActionListener(e -> startSelected());
        JButton stop = new JButton("停止");
        stop.addActionListener(e -> stopSelected());
        JButton save = new JButton("保存修改");
        save.addActionListener(e -> saveSelected(true));
        JButton copyAddr = new JButton("复制访问地址");
        copyAddr.addActionListener(e -> {
            StationStore.Station st = list.getSelectedValue();
            if (st == null) return;
            String addr = stationUrl(st);
            if (addr == null) {
                JOptionPane.showMessageDialog(this, "当前没有可用的局域网地址，请先查看本机网络。");
                return;
            }
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(addr), null);
            JOptionPane.showMessageDialog(this, "已复制：\n" + addr);
        });
        JButton copyPub = new JButton("复制服务端公钥");
        copyPub.addActionListener(e -> copyServerPub());
        JButton del = new JButton("删除");
        del.addActionListener(e -> deleteSelected());
        JButton close = new JButton("关闭");
        close.addActionListener(e -> dispose());
        buttons.add(quick);
        buttons.add(custom);
        buttons.add(start);
        buttons.add(stop);
        buttons.add(save);
        buttons.add(copyAddr);
        buttons.add(copyPub);
        buttons.add(del);
        buttons.add(close);
        add(buttons, BorderLayout.SOUTH);

        refresh(null);
    }

    private void refresh(String selectId) {
        StationStore.Station keep = selectId == null ? list.getSelectedValue() : findById(selectId);
        model.clear();
        for (StationStore.Station s : ctx.stations.list()) model.addElement(s);
        if (model.isEmpty()) {
            loadSelected();
            return;
        }
        int idx = 0;
        if (keep != null) {
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).id.equals(keep.id)) {
                    idx = i;
                    break;
                }
            }
        }
        list.setSelectedIndex(idx);
        loadSelected();
    }

    private StationStore.Station findById(String id) {
        for (int i = 0; i < model.size(); i++) {
            if (model.get(i).id.equals(id)) return model.get(i);
        }
        return null;
    }

    private void loadSelected() {
        StationStore.Station st = list.getSelectedValue();
        loading = true;
        try {
            if (st == null) {
                nameField.setText("");
                dirField.setText("");
                portField.setText("");
                accessBox.setSelectedIndex(0);
                allowArea.setText("");
                infoArea.setText("选择左侧站点，或点击【快速建站…】/【自定义建站…】新建。\n\n目录约定：站点根目录下的 main.html 即网站主页，页面可引用目录内其它文件；上传的文件保存在 uploads/ 目录，通过 /uploads/文件名 访问。");
                return;
            }
            nameField.setText(st.name == null ? "" : st.name);
            dirField.setText(st.dir == null ? "" : st.dir);
            portField.setText(String.valueOf(st.port));
            accessBox.setSelectedIndex("key".equals(st.access) ? 1 : 0);
            allowArea.setText(st.allowClients == null ? "" : st.allowClients);
            StringBuilder sb = new StringBuilder();
            ServerEngine running = ctx.running.get(st.id);
            sb.append("状态: ").append(running != null ? "运行中 ✔" : "未启动").append('\n');
            sb.append("目录: ").append(st.dir).append('\n');
            String url = stationUrl(st);
            sb.append("访问地址: ").append(url == null ? "（未找到局域网 IPv4）" : url).append('\n');
            sb.append("UDP 地址: ").append(url == null ? "" : url.replace("rr://", "rr+udp://")).append('\n');
            sb.append("模式: ").append("key".equals(st.access) ? "需要私钥访问" : "开放访问").append('\n');
            String pub = "";
            try {
                if (st.serverKey != null && !st.serverKey.trim().isEmpty()) {
                    pub = KeyBundle.decode(st.serverKey).encodePublic();
                }
            } catch (RuntimeException ignored) {
            }
            if (!pub.isEmpty()) sb.append("服务端公钥:\n").append(pub).append('\n');
            else sb.append("服务端公钥: 首次启动时自动生成\n");
            sb.append("数据目录: ").append(ctx.dataDir.getAbsolutePath());
            infoArea.setText(sb.toString());
            infoArea.setCaretPosition(0);
        } finally {
            loading = false;
        }
    }

    private static String stationUrl(StationStore.Station st) {
        String ip = firstLanIpv4();
        return ip == null ? null : "rr://" + ip + ":" + st.port + "/";
    }

    private static String firstLanIpv4() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address)) continue;
                    String ip = a.getHostAddress();
                    if (ip.startsWith("169.254.")) continue;
                    return ip;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void quickCreate() {
        String name = JOptionPane.showInputDialog(this, "站点名称（同时作为快速模板标题）：", "我的站点");
        if (name == null) return;
        name = name.trim();
        if (name.isEmpty()) name = "我的站点";
        Integer port = askPort();
        if (port == null) return;
        int choice = JOptionPane.showConfirmDialog(this, "这个站点是否需要“私钥才能访问”？\n选“否”为开放访问（客户端无需私钥，但数据流仍然加密）。",
                "访问模式", JOptionPane.YES_NO_OPTION);
        if (choice == JOptionPane.CLOSED_OPTION) return;
        try {
            File dir = StationManager.newQuickSiteDir(new File(ctx.dataDir, "sites"), name);
            StationManager.writeQuickTemplate(dir, name);
            StationStore.Station st = new StationStore.Station();
            st.name = name;
            st.dir = dir.getAbsolutePath();
            st.port = port;
            st.access = choice == JOptionPane.YES_OPTION ? "key" : "open";
            ctx.stations.upsert(st);
            ctx.stations.save();
            refresh(st.id);
            JOptionPane.showMessageDialog(this, "已生成站点目录：\n" + dir.getAbsolutePath() + "\n\n其中 main.html 为主页，可直接编辑后重新访问。");
            startSelected();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "快速建站失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void customCreate() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("选择站点根目录（根目录里需要有 main.html）");
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File dir = fc.getSelectedFile();
        try {
            StationManager.validateCustomSite(dir);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "不是有效的站点目录", JOptionPane.ERROR_MESSAGE);
            return;
        }
        String name = JOptionPane.showInputDialog(this, "站点名称：", dir.getName());
        if (name == null) return;
        Integer port = askPort();
        if (port == null) return;
        int choice = JOptionPane.showConfirmDialog(this, "这个站点是否需要“私钥才能访问”？", "访问模式", JOptionPane.YES_NO_OPTION);
        if (choice == JOptionPane.CLOSED_OPTION) return;
        StationStore.Station st = new StationStore.Station();
        st.name = name.trim().isEmpty() ? dir.getName() : name.trim();
        st.dir = dir.getAbsolutePath();
        st.port = port;
        st.access = choice == JOptionPane.YES_OPTION ? "key" : "open";
        try {
            ctx.stations.upsert(st);
            ctx.stations.save();
            refresh(st.id);
            startSelected();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private Integer askPort() {
        while (true) {
            String s = JOptionPane.showInputDialog(this, "监听端口（TCP 与 UDP 使用同一端口号，1-65535）：", "9527");
            if (s == null) return null;
            try {
                int p = Integer.parseInt(s.trim());
                if (p >= 1 && p <= 65535) return p;
            } catch (NumberFormatException ignored) {
            }
            JOptionPane.showMessageDialog(this, "端口无效，请输入 1-65535 的数字。");
        }
    }

    private void startSelected() {
        StationStore.Station st = list.getSelectedValue();
        if (st == null || loading) return;
        if (ctx.running.containsKey(st.id)) {
            JOptionPane.showMessageDialog(this, "该站点已经在运行中。");
            return;
        }
        try {
            ServerEngine engine = StationManager.start(st);
            ctx.stations.upsert(st);
            ctx.stations.save();
            ctx.running.put(st.id, engine);
            loadSelected();
            refresh(st.id);
            String url = stationUrl(st);
            String extra = "key".equals(st.access)
                    ? "\n访问模式：需要私钥。请把【服务端公钥】填到客户端凭据里，并把客户端公钥粘到本页的允许列表后点【保存修改】。"
                    : "\n访问模式：开放（仍全程加密）。";
            JOptionPane.showMessageDialog(this, "站点已启动。\n本机访问：rr://127.0.0.1:" + engine.getPort() + "/\n"
                    + (url == null ? "" : "局域网访问：" + url + "\n") + extra);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "启动失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void stopSelected() {
        StationStore.Station st = list.getSelectedValue();
        if (st == null) return;
        ServerEngine engine = ctx.running.remove(st.id);
        if (engine != null) engine.close();
        refresh(st.id);
    }

    private void saveSelected(boolean restartIfRunning) {
        StationStore.Station st = list.getSelectedValue();
        if (st == null) return;
        Integer port;
        try {
            port = Integer.parseInt(portField.getText().trim());
            if (port < 1 || port > 65535) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            JOptionPane.showMessageDialog(this, "端口无效。");
            return;
        }
        String access = accessBox.getSelectedIndex() == 1 ? "key" : "open";
        String allowText = allowArea.getText().trim();
        try {
            java.util.Map<String, KeyBundle> check = StationManager.parseAllowedClients(allowText);
            if ("key".equals(access) && check.isEmpty()) {
                throw new IllegalArgumentException("需要私钥访问时，至少要填一个允许的客户端公钥（RRPUB1…）");
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage(), "配置有误", JOptionPane.ERROR_MESSAGE);
            return;
        }
        boolean wasRunning = ctx.running.containsKey(st.id);
        if (wasRunning) {
            ServerEngine e = ctx.running.remove(st.id);
            if (e != null) e.close();
        }
        st.name = nameField.getText().trim();
        st.port = port;
        st.access = access;
        st.allowClients = allowText;
        try {
            ctx.stations.upsert(st);
            ctx.stations.save();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage());
        }
        refresh(st.id);
        if (wasRunning && restartIfRunning) {
            startSelected();
        } else {
            JOptionPane.showMessageDialog(this, "已保存。");
        }
    }

    private void copyServerPub() {
        StationStore.Station st = list.getSelectedValue();
        if (st == null) return;
        try {
            KeyBundle k = StationManager.ensureServerKeys(st);
            ctx.stations.upsert(st);
            ctx.stations.save();
            String pub = k.encodePublic();
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(pub), null);
            loadSelected();
            JOptionPane.showMessageDialog(this, "服务端公钥已复制到剪贴板，请填到客户端的【凭据设置】中对应站点的“服务端公钥”里。\n\n" + pub);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "生成/读取密钥失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        StationStore.Station st = list.getSelectedValue();
        if (st == null) return;
        int r = JOptionPane.showConfirmDialog(this, "确定删除站点“" + st.name + "”的配置吗？\n（不会删除站点目录里的文件）", "删除站点", JOptionPane.YES_NO_OPTION);
        if (r != JOptionPane.YES_OPTION) return;
        ServerEngine e = ctx.running.remove(st.id);
        if (e != null) e.close();
        ctx.stations.remove(st.id);
        try {
            ctx.stations.save();
        } catch (Exception ignored) {
        }
        refresh(null);
    }
}
