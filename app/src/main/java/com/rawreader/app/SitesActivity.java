package com.rawreader.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.rawreader.app.service.StationService;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.station.StationManager;
import com.rawreader.core.store.StationStore;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 客户端内建站页：快速建站 / 自定义目录建站，启动 / 停止站点并管理访问控制。 */
public class SitesActivity extends Activity {
    private AppRuntime rt;
    private Spinner spinner;
    private ArrayAdapter<String> adapter;
    private final List<StationStore.Station> items = new ArrayList<>();
    private EditText nameEt, dirEt, portEt, allowEt;
    private CheckBox keyCb;
    private TextView infoTv;
    private boolean loading = false;
    private String selectedId = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rt = AppRuntime.get(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("我的站点 · 客户端内建站");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF0F172A);
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setTextSize(12);
        tip.setTextColor(0xFF475569);
        tip.setPadding(0, dp(4), 0, dp(10));
        tip.setText("快速建站：用内置模板生成 main.html；自定义建站：选一个目录（根目录需有 main.html 作为主页）。"
                + "启动后同一端口同时监听 TCP 与 UDP，可在局域网或经 FRP 映射访问。");
        root.addView(tip);

        spinner = new Spinner(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new ArrayList<>());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                if (!loading) loadStation(position);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        root.addView(spinner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(label("站点名称"));
        nameEt = new EditText(this);
        nameEt.setSingleLine(true);
        root.addView(nameEt);

        root.addView(label("站点目录（根目录需要有 main.html）"));
        dirEt = new EditText(this);
        dirEt.setSingleLine(false);
        dirEt.setTextSize(12);
        root.addView(dirEt);

        root.addView(label("端口（TCP 与 UDP 使用同一端口号）"));
        portEt = new EditText(this);
        portEt.setSingleLine(true);
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        root.addView(portEt);

        keyCb = new CheckBox(this);
        keyCb.setText("需要私钥访问（双层签名信封认证，客户端须持有已登记私钥）");
        keyCb.setTextSize(13);
        root.addView(keyCb);

        root.addView(label("允许的客户端公钥（每行一个 RRPUB1…，仅“需要私钥访问”时生效）"));
        allowEt = new EditText(this);
        allowEt.setTextSize(11);
        allowEt.setTypeface(Typeface.MONOSPACE);
        allowEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        allowEt.setGravity(android.view.Gravity.TOP);
        allowEt.setMinLines(3);
        allowEt.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(90)));
        root.addView(allowEt);

        infoTv = new TextView(this);
        infoTv.setTextSize(12);
        infoTv.setTypeface(Typeface.MONOSPACE);
        infoTv.setTextColor(0xFF334155);
        infoTv.setPadding(dp(10), dp(10), dp(10), dp(10));
        infoTv.setBackgroundColor(0xFFF1F5F9);
        root.addView(infoTv);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(10), 0, 0);
        row1.addView(button("快速建站", 0, 1, v -> quickDialog()));
        row1.addView(button("自定义建站", 0, 1, v -> customDialog()));
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        row2.addView(button("启动", 0, 1, v -> startSelected()));
        row2.addView(button("停止", 0, 1, v -> stopSelected()));
        row2.addView(button("保存", 0, 1, v -> saveSelected()));
        root.addView(row2);

        LinearLayout row3 = new LinearLayout(this);
        row3.setOrientation(LinearLayout.HORIZONTAL);
        row3.setPadding(0, dp(6), 0, 0);
        row3.addView(button("复制地址", 0, 1, v -> copyAddress()));
        row3.addView(button("复制服务端公钥", 0, 1, v -> copyServerPub()));
        root.addView(row3);

        LinearLayout row4 = new LinearLayout(this);
        row4.setOrientation(LinearLayout.HORIZONTAL);
        row4.setPadding(0, dp(6), 0, 0);
        row4.addView(button("删除", 0, 1, v -> deleteSelected()));
        row4.addView(button("返回", 0, 1, v -> finish()));
        root.addView(row4);

        setContentView(sv);
        refresh(null);
    }

    private File siteRoot() {
        File ext = getExternalFilesDir(null);
        File base = ext != null ? ext : rt.dataDir;
        return new File(base, "sites");
    }

    private void refresh(String selectId) {
        items.clear();
        items.addAll(rt.stations.list());
        List<String> labels = new ArrayList<>();
        int idx = 0;
        for (int i = 0; i < items.size(); i++) {
            StationStore.Station s = items.get(i);
            boolean running = rt.running.containsKey(s.id);
            labels.add((running ? "● " : "○ ") + (s.name == null || s.name.isEmpty() ? "未命名站点" : s.name) + " : " + s.port);
            if (selectId != null && !selectId.isEmpty() && selectId.equals(s.id)) idx = i;
        }
        loading = true;
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        if (!items.isEmpty()) spinner.setSelection(idx);
        loading = false;
        loadStation(items.isEmpty() ? -1 : idx);
    }

    private void loadStation(int pos) {
        if (pos < 0 || pos >= items.size()) {
            selectedId = "";
            nameEt.setText("");
            dirEt.setText("");
            portEt.setText("9527");
            keyCb.setChecked(false);
            allowEt.setText("");
            infoTv.setText("还没有站点。点【快速建站】用内置模板生成一个，或点【自定义建站】选择已有目录（根目录需有 main.html）。");
            return;
        }
        StationStore.Station st = items.get(pos);
        selectedId = st.id;
        nameEt.setText(st.name == null ? "" : st.name);
        dirEt.setText(st.dir == null ? "" : st.dir);
        portEt.setText(String.valueOf(st.port));
        keyCb.setChecked("key".equals(st.access));
        allowEt.setText(st.allowClients == null ? "" : st.allowClients);

        StringBuilder sb = new StringBuilder();
        boolean running = rt.running.containsKey(st.id);
        sb.append("状态: ").append(running ? "运行中" : "未启动").append('\n');
        sb.append("目录: ").append(st.dir).append('\n');
        String url = stationUrl(st);
        sb.append("TCP 地址: ").append(url == null ? "（未获取到局域网 IPv4）" : url).append('\n');
        sb.append("UDP 地址: ").append(url == null ? "" : url.replace("rr://", "rr+udp://")).append('\n');
        sb.append("模式: ").append("key".equals(st.access) ? "需要私钥访问" : "开放访问（仍全程加密）").append('\n');
        try {
            if (st.serverKey != null && !st.serverKey.trim().isEmpty()) {
                sb.append("服务端公钥:\n").append(KeyBundle.decode(st.serverKey).encodePublic());
            } else {
                sb.append("服务端公钥: 启动或点击【复制服务端公钥】时自动生成");
            }
        } catch (RuntimeException e) {
            sb.append("服务端公钥: 解析失败");
        }
        infoTv.setText(sb.toString());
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

    // ---------------- 新建站点 ----------------

    private EditText dialogField(String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value == null ? "" : value);
        et.setSingleLine(true);
        return et;
    }

    private void quickDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);
        final EditText nameIn = dialogField("站点名称", "我的站点");
        final EditText portIn = dialogField("端口", "9527");
        portIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        final CheckBox keyIn = new CheckBox(this);
        keyIn.setText("需要私钥访问");
        box.addView(nameIn);
        box.addView(portIn);
        box.addView(keyIn);
        new AlertDialog.Builder(this)
                .setTitle("快速建站")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("创建", (d, w) -> {
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) name = "我的站点";
                    int port;
                    try {
                        port = Integer.parseInt(portIn.getText().toString().trim());
                        if (port < 1 || port > 65535) throw new NumberFormatException();
                    } catch (NumberFormatException e) {
                        toast("端口无效");
                        return;
                    }
                    try {
                        File dir = StationManager.newQuickSiteDir(siteRoot(), name);
                        StationManager.writeQuickTemplate(dir, name);
                        StationStore.Station st = new StationStore.Station();
                        st.name = name;
                        st.dir = dir.getAbsolutePath();
                        st.port = port;
                        st.access = keyIn.isChecked() ? "key" : "open";
                        rt.stations.upsert(st);
                        rt.stations.save();
                        refresh(st.id);
                        toast("已生成：\n" + dir.getAbsolutePath() + "\n点【启动】开服");
                    } catch (Exception e) {
                        toast("快速建站失败：" + e.getMessage());
                    }
                })
                .show();
    }

    private void customDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);
        TextView hint = new TextView(this);
        hint.setTextSize(12);
        hint.setTextColor(0xFF475569);
        hint.setText("填一个本应用能读取的目录绝对路径，根目录里需要有 main.html。\n建议放在应用专属目录下（例如下面预填的路径），避免 Android 分区存储限制。");
        box.addView(hint);

        final EditText dirIn = dialogField("站点目录绝对路径", new File(siteRoot(), "mysite").getAbsolutePath());
        dirIn.setSingleLine(false);
        final EditText nameIn = dialogField("站点名称", "我的站点");
        final EditText portIn = dialogField("端口", "9527");
        portIn.setInputType(InputType.TYPE_CLASS_NUMBER);
        final CheckBox keyIn = new CheckBox(this);
        keyIn.setText("需要私钥访问");
        box.addView(dirIn);
        box.addView(nameIn);
        box.addView(portIn);
        box.addView(keyIn);
        new AlertDialog.Builder(this)
                .setTitle("自定义建站")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("使用此目录", (d, w) -> {
                    String dirText = dirIn.getText().toString().trim();
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) name = new File(dirText).getName();
                    int port;
                    try {
                        port = Integer.parseInt(portIn.getText().toString().trim());
                        if (port < 1 || port > 65535) throw new NumberFormatException();
                    } catch (NumberFormatException e) {
                        toast("端口无效");
                        return;
                    }
                    File dir = new File(dirText);
                    try {
                        StationManager.validateCustomSite(dir);
                        StationStore.Station st = new StationStore.Station();
                        st.name = name;
                        st.dir = dir.getAbsolutePath();
                        st.port = port;
                        st.access = keyIn.isChecked() ? "key" : "open";
                        rt.stations.upsert(st);
                        rt.stations.save();
                        refresh(st.id);
                        toast("已保存站点，点【启动】开服");
                    } catch (Exception e) {
                        toast("建站失败：" + e.getMessage());
                    }
                })
                .show();
    }

    // ---------------- 启动 / 停止 / 保存 ----------------

    private void startSelected() {
        StationStore.Station st = selected();
        if (st == null) {
            toast("请先选择或新建一个站点");
            return;
        }
        if (rt.running.containsKey(st.id)) {
            toast("该站点已经在运行");
            return;
        }
        // 先把界面上的访问控制等修改写入
        if (!applyFieldsTo(st)) return;
        try {
            rt.stations.upsert(st);
            rt.stations.save();
        } catch (Exception e) {
            toast("保存站点配置失败：" + e.getMessage());
            return;
        }
        startStationAsync(st);
    }

    private void startStationAsync(final StationStore.Station st) {
        toast("正在启动站点…");
        new Thread(() -> {
            try {
                final ServerEngine engine = rt.startStation(st);
                runOnUiThread(() -> {
                    refresh(st.id);
                    startStationService(st);
                    String url = stationUrl(st);
                    toast("站点已启动：rr://127.0.0.1:" + engine.getPort() + "/");
                });
            } catch (final Exception e) {
                runOnUiThread(() -> new AlertDialog.Builder(SitesActivity.this)
                        .setTitle("启动失败")
                        .setMessage(e.getMessage() + (("key".equals(st.access)) ? "\n\n提示：需要私钥访问时，先在“允许的客户端公钥”里粘贴至少一个客户端公钥（RRPUB1…），再点【保存】。" : ""))
                        .setPositiveButton("好", null)
                        .show());
            }
        }, "rr-start-station").start();
    }

    private void startStationService(StationStore.Station st) {
        try {
            String url = stationUrl(st);
            Intent i = new Intent(this, StationService.class);
            i.setAction(StationService.ACTION_START);
            i.putExtra(StationService.EXTRA_TEXT, (st.name == null ? "站点" : st.name) + " · "
                    + (url == null ? "端口 " + st.port : url));
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {
        }
    }

    private void stopStationServiceIfIdle() {
        if (!rt.running.isEmpty()) return;
        try {
            Intent i = new Intent(this, StationService.class);
            i.setAction(StationService.ACTION_STOP);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
        } catch (Exception ignored) {
        }
    }

    private void stopSelected() {
        StationStore.Station st = selected();
        if (st == null) return;
        rt.stopStation(st.id);
        stopStationServiceIfIdle();
        refresh(st.id);
        toast("已停止");
    }

    private void saveSelected() {
        StationStore.Station st = selected();
        if (st == null) return;
        if (!applyFieldsTo(st)) return;
        boolean wasRunning = rt.running.containsKey(st.id);
        if (wasRunning) {
            rt.stopStation(st.id);
        }
        try {
            if (wasRunning) {
                applyFieldsTo(st);
            }
            rt.stations.upsert(st);
            rt.stations.save();
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
            return;
        }
        refresh(st.id);
        if (wasRunning) {
            startStationAsync(st);
        } else {
            toast("已保存");
        }
    }

    /** 把界面里的值写回 station；校验不通过返回 false 并提示。 */
    private boolean applyFieldsTo(StationStore.Station st) {
        int port;
        try {
            port = Integer.parseInt(portEt.getText().toString().trim());
            if (port < 1 || port > 65535) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            toast("端口无效");
            return false;
        }
        String allowText = allowEt.getText().toString().trim();
        boolean keyMode = keyCb.isChecked();
        try {
            Map<String, KeyBundle> check = StationManager.parseAllowedClients(allowText);
            if (keyMode && check.isEmpty()) {
                toast("需要私钥访问时至少要填一个客户端公钥");
                return false;
            }
        } catch (Exception e) {
            toast(e.getMessage());
            return false;
        }
        st.name = nameEt.getText().toString().trim();
        if (st.name.isEmpty()) st.name = new File(st.dir).getName();
        st.dir = dirEt.getText().toString().trim();
        st.port = port;
        st.access = keyMode ? "key" : "open";
        st.allowClients = allowText;
        return true;
    }

    private void copyAddress() {
        StationStore.Station st = selected();
        if (st == null) return;
        String url = stationUrl(st);
        if (url == null) {
            toast("未获取到局域网 IPv4 地址");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("rr-url", url));
        new AlertDialog.Builder(this)
                .setTitle("已复制访问地址")
                .setMessage("TCP: " + url + "\nUDP: " + url.replace("rr://", "rr+udp://") + "\n\n填到浏览器地址栏即可（UDP 请用 rr+udp:// 前缀）。")
                .setPositiveButton("好", null)
                .show();
    }

    private void copyServerPub() {
        final StationStore.Station st = selected();
        if (st == null) return;
        new Thread(() -> {
            try {
                final KeyBundle k = StationManager.ensureServerKeys(st);
                rt.stations.upsert(st);
                rt.stations.save();
                final String pub = k.encodePublic();
                runOnUiThread(() -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("RRPUB", pub));
                    loadStation(spinner.getSelectedItemPosition());
                    new AlertDialog.Builder(SitesActivity.this)
                            .setTitle("服务端公钥已复制")
                            .setMessage("填到客户端的【设置 → 站点凭据】里对应站点的“服务端公钥”：\n\n" + pub)
                            .setPositiveButton("好", null)
                            .show();
                });
            } catch (final Exception e) {
                runOnUiThread(() -> toast("生成/读取密钥失败：" + e.getMessage()));
            }
        }, "rr-server-key").start();
    }

    private void deleteSelected() {
        final StationStore.Station st = selected();
        if (st == null) return;
        new AlertDialog.Builder(this)
                .setTitle("删除站点")
                .setMessage("确定删除站点“" + st.name + "”的配置吗？（不会删除站点目录里的文件）")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    rt.stopStation(st.id);
                    rt.stations.remove(st.id);
                    try {
                        rt.stations.save();
                    } catch (Exception ignored) {
                    }
                    stopStationServiceIfIdle();
                    refresh(null);
                })
                .show();
    }

    private StationStore.Station selected() {
        int pos = spinner.getSelectedItemPosition();
        if (pos < 0 || pos >= items.size()) return null;
        return items.get(pos);
    }

    private TextView label(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(12);
        tv.setTextColor(0xFF475569);
        tv.setPadding(0, dp(10), 0, dp(3));
        return tv;
    }

    private Button button(String text, int width, int weight, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.weight = weight;
        b.setLayoutParams(lp);
        b.setOnClickListener(l);
        return b;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
