package com.rawreader.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.rawreader.core.client.RrpUrl;
import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.store.CredentialStore;

import java.util.ArrayList;
import java.util.List;

/** 设置页：站点访问凭据字典（站点 → 客户端私钥 + 服务端公钥）。 */
public class SettingsActivity extends Activity {
    private AppRuntime rt;
    private Spinner spinner;
    private ArrayAdapter<String> adapter;
    private final List<CredentialStore.Credential> items = new ArrayList<>();
    private EditText nameEt, urlEt, clientKeyEt, serverPubEt, clientPubEt;
    private TextView hintTv;
    private String currentId = "";
    private boolean loading = false;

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

        root.addView(title("站点访问凭据字典"));
        hintTv = new TextView(this);
        hintTv.setTextSize(12);
        hintTv.setTextColor(0xFF475569);
        hintTv.setPadding(0, dp(4), 0, dp(10));
        hintTv.setText("每条记录 = 站点地址 → 客户端私钥（RRKEY1…）+ 服务端公钥（RRPUB1…）。\n"
                + "把“你的客户端公钥”填到服务端的允许列表；服务端公钥在【站点 → 复制服务端公钥】获取。\n"
                + "地址按主机:端口匹配，rr:// 与 rr+udp:// 均可。");
        root.addView(hintTv);

        spinner = new Spinner(this);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, new ArrayList<>());
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position, long id) {
                if (!loading) loadItem(position);
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });
        root.addView(spinner, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(label("名称（备注）"));
        nameEt = edit(false);
        root.addView(nameEt);

        root.addView(label("站点地址（rr://主机:端口/）"));
        urlEt = edit(false);
        urlEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(urlEt);

        root.addView(label("客户端私钥（RRKEY1:…，需要私钥访问时填写；开放站点留空）"));
        clientKeyEt = edit(true);
        root.addView(clientKeyEt);

        root.addView(label("服务端公钥（RRPUB1:…，可选但建议填）"));
        serverPubEt = edit(true);
        root.addView(serverPubEt);

        root.addView(label("你的客户端公钥（生成后显示，复制给服务端允许列表）"));
        clientPubEt = edit(true);
        clientPubEt.setFocusable(false);
        root.addView(clientPubEt);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, dp(10), 0, 0);
        row1.addView(button("新建", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> newItem()));
        row1.addView(button("生成密钥对", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> generateKeys()));
        row1.addView(button("复制公钥", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> copyClientPub()));
        root.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, dp(6), 0, 0);
        row2.addView(button("保存", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> saveCurrent()));
        row2.addView(button("删除", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> deleteCurrent()));
        row2.addView(button("返回", ViewGroup.LayoutParams.WRAP_CONTENT, 1, v -> finish()));
        root.addView(row2);

        setContentView(sv);
        refresh(null);
    }

    private void refresh(String selectId) {
        items.clear();
        items.addAll(rt.credentials.list());
        List<String> labels = new ArrayList<>();
        int idx = 0;
        for (int i = 0; i < items.size(); i++) {
            CredentialStore.Credential c = items.get(i);
            labels.add((c.name == null || c.name.isEmpty() ? "未命名" : c.name) + (c.url == null || c.url.isEmpty() ? "" : " · " + c.url));
            if (selectId != null && !selectId.isEmpty() && selectId.equals(c.id)) idx = i;
        }
        loading = true;
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        if (!items.isEmpty()) spinner.setSelection(idx);
        loading = false;
        loadItem(items.isEmpty() ? -1 : idx);
    }

    private void loadItem(int pos) {
        if (pos < 0 || pos >= items.size()) {
            currentId = "";
            nameEt.setText("");
            urlEt.setText("");
            clientKeyEt.setText("");
            serverPubEt.setText("");
            clientPubEt.setText("");
            return;
        }
        CredentialStore.Credential c = items.get(pos);
        currentId = c.id;
        nameEt.setText(c.name == null ? "" : c.name);
        urlEt.setText(c.url == null ? "" : c.url);
        clientKeyEt.setText(c.clientKey == null ? "" : c.clientKey);
        serverPubEt.setText(c.serverPub == null ? "" : c.serverPub);
        clientPubEt.setText(publicFromPrivate(c.clientKey));
    }

    private void newItem() {
        currentId = "";
        nameEt.setText("");
        urlEt.setText("");
        clientKeyEt.setText("");
        serverPubEt.setText("");
        clientPubEt.setText("");
        toast("已清空输入，填写后点【保存】");
    }

    private void generateKeys() {
        new Thread(() -> {
            KeyBundle k = HybridCrypto.generateKeyBundle();
            String priv = k.encodePrivate();
            String pub = k.encodePublic();
            runOnUiThread(() -> {
                clientKeyEt.setText(priv);
                clientPubEt.setText(pub);
                if (nameEt.getText().toString().trim().isEmpty()) nameEt.setText("我的客户端密钥");
                toast("已生成客户端密钥对，记得点【保存】");
            });
        }, "rr-keygen").start();
    }

    private void copyClientPub() {
        String pub = clientPubEt.getText().toString().trim();
        if (pub.isEmpty()) {
            toast("还没有客户端公钥，先生成密钥对");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("RRPUB", pub));
        new AlertDialog.Builder(this)
                .setTitle("已复制客户端公钥")
                .setMessage("把它填到服务端的“允许的客户端公钥”列表里（每行一个）：\n\n" + pub)
                .setPositiveButton("好", null)
                .show();
    }

    private void saveCurrent() {
        String url = urlEt.getText().toString().trim();
        if (url.isEmpty()) {
            toast("请填写站点地址");
            return;
        }
        try {
            RrpUrl.parse(url);
        } catch (Exception e) {
            toast("地址格式不正确：" + e.getMessage());
            return;
        }
        String ck = clientKeyEt.getText().toString().trim();
        KeyBundle ckDecoded = null;
        if (!ck.isEmpty()) {
            try {
                ckDecoded = KeyBundle.decode(ck);
                if (!ckDecoded.hasPrivate()) {
                    toast("客户端私钥必须是 RRKEY1 开头的私钥文本");
                    return;
                }
            } catch (RuntimeException e) {
                toast("客户端私钥格式错误");
                return;
            }
        }
        String sp = serverPubEt.getText().toString().trim();
        if (!sp.isEmpty()) {
            try {
                KeyBundle.decode(sp);
            } catch (RuntimeException e) {
                toast("服务端公钥格式错误");
                return;
            }
        }
        CredentialStore.Credential c = new CredentialStore.Credential();
        c.id = currentId == null ? "" : currentId;
        String name = nameEt.getText().toString().trim();
        c.name = name.isEmpty() ? url : name;
        c.url = url;
        c.clientKey = ck;
        c.serverPub = sp;
        rt.credentials.upsert(c);
        try {
            rt.credentials.save();
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
            return;
        }
        rt.dropClients();
        refresh(c.id);
        clientPubEt.setText(ckDecoded == null ? "" : ckDecoded.encodePublic());
        toast("已保存，重新加载页面后生效");
    }

    private void deleteCurrent() {
        if (currentId == null || currentId.isEmpty()) {
            toast("请先选择一条记录");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除凭据")
                .setMessage("确定删除这条站点凭据吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    rt.credentials.remove(currentId);
                    try {
                        rt.credentials.save();
                    } catch (Exception ignored) {
                    }
                    rt.dropClients();
                    refresh(null);
                })
                .show();
    }

    private static String publicFromPrivate(String keyText) {
        try {
            if (keyText == null || !KeyBundle.isKeyText(keyText)) return "";
            KeyBundle k = KeyBundle.decode(keyText);
            return k.hasPrivate() ? k.encodePublic() : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    private TextView title(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(18);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFF0F172A);
        return tv;
    }

    private TextView label(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(12);
        tv.setTextColor(0xFF475569);
        tv.setPadding(0, dp(10), 0, dp(3));
        return tv;
    }

    private EditText edit(boolean multiline) {
        EditText et = new EditText(this);
        et.setTextSize(multiline ? 11 : 13);
        if (multiline) {
            et.setTypeface(Typeface.MONOSPACE);
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            et.setGravity(android.view.Gravity.TOP);
            et.setMinLines(4);
            et.setMaxLines(8);
            et.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(110)));
        } else {
            et.setSingleLine(true);
        }
        return et;
    }

    private Button button(String text, int width, float weight, android.view.View.OnClickListener l) {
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
