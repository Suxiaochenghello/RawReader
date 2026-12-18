package com.rawreader.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.rawreader.core.client.RrpClient;
import com.rawreader.core.client.RrpUrl;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 文件传输页：通过 RRP 会话下载 / 上传文件（分块 + SHA-256 校验）。 */
public class TransferActivity extends Activity {
    private static final int REQ_UPLOAD = 42;
    private AppRuntime rt;
    private EditText urlEt, pathEt;
    private TextView logTv;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rt = AppRuntime.get(this);
        String initialUrl = getIntent() == null ? null : getIntent().getStringExtra("url");

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14);
        root.setPadding(pad, pad, pad, pad);
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText("文件传输");
        title.setTextSize(18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(0xFF0F172A);
        root.addView(title);

        TextView tip = new TextView(this);
        tip.setTextSize(12);
        tip.setTextColor(0xFF475569);
        tip.setPadding(0, dp(4), 0, dp(10));
        tip.setText("走当前站点凭据对应的 RRP 会话（AES-256-GCM 加密）。上传的文件保存在站点目录 uploads/ 下，可通过 /uploads/文件名 访问。下载文件保存到应用专属下载目录。");
        root.addView(tip);

        root.addView(label("站点地址（rr://主机:端口/ 或 rr+udp://…）"));
        urlEt = new EditText(this);
        urlEt.setSingleLine(true);
        urlEt.setTextSize(13);
        urlEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (initialUrl != null && !initialUrl.isEmpty()) {
            try {
                RrpUrl u = RrpUrl.parse(initialUrl);
                urlEt.setText(("udp".equals(u.scheme) ? "rr+udp://" : "rr://") + u.host + ":" + u.port + "/");
            } catch (Exception ignored) {
                urlEt.setText(initialUrl);
            }
        }
        root.addView(urlEt);

        root.addView(label("远程路径（相对站点根目录）"));
        pathEt = new EditText(this);
        pathEt.setSingleLine(true);
        pathEt.setTextSize(13);
        pathEt.setText("/main.html");
        root.addView(pathEt);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(10), 0, 0);
        row.addView(button("下载到下载目录", v -> doDownload()));
        row.addView(button("上传文件", v -> doPickUpload()));
        row.addView(button("返回", v -> finish()));
        root.addView(row);

        root.addView(label("日志"));
        logTv = new TextView(this);
        logTv.setTextSize(12);
        logTv.setTypeface(Typeface.MONOSPACE);
        logTv.setTextColor(0xFF334155);
        logTv.setTextIsSelectable(true);
        logTv.setPadding(dp(10), dp(10), dp(10), dp(10));
        logTv.setBackgroundColor(0xFFF1F5F9);
        logTv.setText("就绪。\n");
        root.addView(logTv);

        setContentView(sv);
    }

    private void log(String s) {
        runOnUiThread(() -> {
            logTv.append(s + "\n");
        });
    }

    private RrpUrl currentSite() throws Exception {
        String s = urlEt.getText().toString().trim();
        if (s.isEmpty()) throw new IllegalStateException("请填写站点地址");
        return RrpUrl.parse(s);
    }

    private void doDownload() {
        final String path = normalizedPath();
        final RrpUrl u;
        try {
            u = currentSite();
        } catch (Exception e) {
            toast("站点地址无效：" + e.getMessage());
            return;
        }
        final File dir = new File(getExternalFilesDir(null), "downloads");
        if (!dir.exists()) dir.mkdirs();
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (name.isEmpty()) name = "index.html";
        final File dest = new File(dir, name);
        log("开始下载 " + path + " → " + dest.getAbsolutePath());
        new Thread(() -> {
            try {
                RrpClient c = rt.clientFor(u.scheme, u.host, u.port);
                c.download(path, dest, (done, total) -> {
                    if (total > 0 && done == total) log("下载完成：" + dest.getAbsolutePath() + " (" + dest.length() + " 字节)");
                });
                toast("下载完成：" + dest.getAbsolutePath());
            } catch (Exception e) {
                log("下载失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
                toast("下载失败");
            }
        }, "rr-download").start();
    }

    private void doPickUpload() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_UPLOAD);
        } catch (Exception e) {
            toast("无法打开文件选择器：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_UPLOAD || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        String displayName = "upload.bin";
        try (Cursor cur = getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && cur.getString(idx) != null) displayName = cur.getString(idx);
            }
        } catch (Exception ignored) {
        }
        final String finalName = displayName;
        final File tmp = new File(getCacheDir(), "rrp-upload.tmp");
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(tmp)) {
            if (in == null) throw new IllegalStateException("无法读取所选文件");
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            toast("读取所选文件失败：" + e.getMessage());
            return;
        }

        final EditText remoteEt = new EditText(this);
        remoteEt.setSingleLine(true);
        remoteEt.setText("uploads/" + displayName);
        remoteEt.setSelection(remoteEt.getText().length());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);
        TextView t = new TextView(this);
        t.setTextSize(12);
        t.setText("本地文件：" + displayName + "（" + tmp.length() + " 字节）\n上传到站点内的相对路径：");
        box.addView(t);
        box.addView(remoteEt);
        new AlertDialog.Builder(this)
                .setTitle("上传文件")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("上传", (d, w) -> {
                    final String remotePath = remoteEt.getText().toString().trim();
                    if (remotePath.isEmpty()) return;
                    final RrpUrl u;
                    try {
                        u = currentSite();
                    } catch (Exception e) {
                        toast("站点地址无效：" + e.getMessage());
                        return;
                    }
                    log("开始上传 " + finalName + " → " + remotePath);
                    new Thread(() -> {
                        try {
                            RrpClient c = rt.clientFor(u.scheme, u.host, u.port);
                            c.upload(tmp, remotePath, null);
                            log("上传完成：" + remotePath + "（访问路径 /" + remotePath.replaceFirst("^/+", "") + "）");
                            toast("上传完成");
                        } catch (Exception e) {
                            log("上传失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
                            toast("上传失败");
                        } finally {
                            //noinspection ResultOfMethodCallIgnored
                            tmp.delete();
                        }
                    }, "rr-upload").start();
                })
                .show();
    }

    private String normalizedPath() {
        String p = pathEt.getText().toString().trim();
        if (p.isEmpty()) p = "/";
        if (!p.startsWith("/")) p = "/" + p;
        return p;
    }

    private TextView label(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(12);
        tv.setTextColor(0xFF475569);
        tv.setPadding(0, dp(10), 0, dp(3));
        return tv;
    }

    private Button button(String text, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setPadding(0, 0, 0, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.weight = 1;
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
