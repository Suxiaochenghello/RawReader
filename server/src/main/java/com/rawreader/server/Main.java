package com.rawreader.server;

import com.rawreader.core.crypto.HybridCrypto;
import com.rawreader.core.crypto.KeyBundle;
import com.rawreader.core.server.ServerEngine;
import com.rawreader.core.station.StationManager;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** 纯命令行建站 / 托管文件服务端（无 UI，最省内存）。 */
public final class Main {
    private static final String HELP =
            "RawReader 命令行服务端\n"
                    + "用法:\n"
                    + "  server --dir <站点目录> [选项]        自定义建站（目录根需有 main.html）\n"
                    + "  server --quick <站点名> [--sites <目录>] [选项]\n"
                    + "                                         用内置模板快速建站后启动\n"
                    + "  server --keygen <文件名>              生成密钥对：<文件名>(私钥) 与 <文件名>.pub(公钥)\n"
                    + "选项:\n"
                    + "  --port <端口>          默认 9527（TCP 与 UDP 使用同一端口号）\n"
                    + "  --bind <地址>          默认 0.0.0.0\n"
                    + "  --access open|key      默认 open；key 表示必须持有已登记私钥的客户端才能访问\n"
                    + "  --server-key <文件>    服务端私钥文件（默认读取/生成当前目录 server-key.txt）\n"
                    + "  --allow <公钥文件>     允许访问的客户端公钥（RRPUB1），可重复指定；key 模式必填\n"
                    + "  --sites <目录>         快速建站的站点根目录，默认 ./sites\n"
                    + "  --help                 显示本帮助\n";

    public static void main(String[] args) {
        try {
            run(args);
        } catch (Exception e) {
            System.err.println("错误: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void run(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        List<String> allowFiles = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ("--help".equals(a) || "-h".equals(a)) {
                System.out.println(HELP);
                return;
            }
            if (!a.startsWith("--")) throw new IllegalArgumentException("无法识别的参数: " + a);
            if (i + 1 >= args.length) throw new IllegalArgumentException("参数缺少取值: " + a);
            String v = args[++i];
            if ("--allow".equals(a)) allowFiles.add(v);
            else opt.put(a, v);
        }

        // 密钥对生成
        if (opt.containsKey("--keygen")) {
            String base = opt.get("--keygen");
            KeyBundle k = HybridCrypto.generateKeyBundle();
            File privFile = new File(base);
            File pubFile = new File(base + ".pub");
            writeFile(privFile, k.encodePrivate() + "\n");
            writeFile(pubFile, k.encodePublic() + "\n");
            System.out.println("已生成密钥对:");
            System.out.println("  私钥文件: " + privFile.getAbsolutePath());
            System.out.println("  公钥文件: " + pubFile.getAbsolutePath());
            System.out.println("  公钥文本(填到对方设置页): " + k.encodePublic());
            return;
        }

        // 站点目录
        File siteDir;
        String title = "";
        if (opt.containsKey("--quick")) {
            title = opt.get("--quick").trim();
            File sitesRoot = new File(opt.getOrDefault("--sites", "sites"));
            siteDir = new File(sitesRoot, StationManager.safeName(title.isEmpty() ? "site" : title));
            if (!new File(siteDir, "main.html").isFile()) {
                StationManager.writeQuickTemplate(siteDir, title.isEmpty() ? "我的站点" : title);
                System.out.println("已用内置模板生成站点: " + siteDir.getAbsolutePath());
            }
        } else if (opt.containsKey("--dir")) {
            siteDir = new File(opt.get("--dir"));
            StationManager.validateCustomSite(siteDir);
        } else {
            System.out.println(HELP);
            throw new IllegalArgumentException("缺少 --dir 或 --quick");
        }

        int port = Integer.parseInt(opt.getOrDefault("--port", String.valueOf(ServerEngine.DEFAULT_PORT)));
        if (port < 1 || port > 65535) throw new IllegalArgumentException("端口超出范围");
        String bind = opt.getOrDefault("--bind", "0.0.0.0");
        String access = opt.getOrDefault("--access", ServerEngine.ACCESS_OPEN);
        if (!ServerEngine.ACCESS_OPEN.equals(access) && !ServerEngine.ACCESS_KEY.equals(access)) {
            throw new IllegalArgumentException("--access 只能是 open 或 key");
        }

        // 服务端密钥
        KeyBundle serverKeys;
        File keyFile;
        if (opt.containsKey("--server-key")) {
            keyFile = new File(opt.get("--server-key"));
            serverKeys = KeyBundle.decode(readFile(keyFile));
        } else {
            keyFile = new File("server-key.txt");
            if (keyFile.isFile()) {
                serverKeys = KeyBundle.decode(readFile(keyFile));
            } else {
                serverKeys = HybridCrypto.generateKeyBundle();
                writeFile(keyFile, serverKeys.encodePrivate() + "\n");
                writeFile(new File("server-key.txt.pub"), serverKeys.encodePublic() + "\n");
                System.out.println("已自动生成服务端密钥: " + keyFile.getAbsolutePath());
            }
        }
        if (!serverKeys.hasPrivate()) throw new IllegalArgumentException("服务端密钥必须是私钥文本(RRKEY1)");
        File pubOut = new File(keyFile.getPath() + ".pub");
        writeFile(pubOut, serverKeys.encodePublic() + "\n");

        // 允许的客户端公钥
        Map<String, KeyBundle> allowed = new HashMap<>();
        for (String af : allowFiles) {
            File f = new File(af);
            if (!f.isFile()) throw new IllegalArgumentException("公钥文件不存在: " + af);
            for (String line : readFile(f).split("\\r?\\n")) {
                String s = line.trim();
                if (s.isEmpty() || s.startsWith("#")) continue;
                KeyBundle k = KeyBundle.decode(s);
                if (k.hasPrivate()) throw new IllegalArgumentException("--allow 只能填写客户端公钥(RRPUB1)，不能填私钥: " + af);
                allowed.put(k.keyId(), k.publicOnly());
            }
        }
        if (ServerEngine.ACCESS_KEY.equals(access) && allowed.isEmpty()) {
            throw new IllegalArgumentException("key 访问模式需要 --allow <客户端公钥文件>；"
                    + "客户端私钥请在客户端的站点凭据设置里生成，再把公钥给我");
        }

        ServerEngine.Options o = new ServerEngine.Options();
        o.siteDir = siteDir;
        o.port = port;
        o.bindHost = bind;
        o.access = access;
        o.serverKeys = serverKeys;
        o.allowedClients = allowed;
        o.udp = true;
        ServerEngine engine = new ServerEngine(o);
        engine.start();
        final ServerEngine running = engine;
        Runtime.getRuntime().addShutdownHook(new Thread(running::close));

        int bound = engine.getPort();
        System.out.println();
        System.out.println("RawReader 服务端已启动");
        System.out.println("  站点目录: " + siteDir.getAbsolutePath());
        System.out.println("  访问模式: " + (ServerEngine.ACCESS_KEY.equals(access) ? "需要私钥（双层签名信封认证）" : "开放（仍全程加密传输）"));
        System.out.println("  监听端口: " + bound + " (TCP + UDP)");
        System.out.println("  本机访问: rr://127.0.0.1:" + bound + "/");
        for (String ip : localIpv4()) {
            System.out.println("  局域网访问: rr://" + ip + ":" + bound + "/");
        }
        System.out.println("  服务端公钥(填到客户端站点凭据里):");
        System.out.println("    " + serverKeys.encodePublic());
        System.out.println("  服务端公钥文件: " + pubOut.getAbsolutePath());
        if (ServerEngine.ACCESS_KEY.equals(access)) {
            System.out.println("  已允许的客户端公钥: " + allowed.size() + " 个");
        }
        System.out.println();
        System.out.println("FRP 映射: 在 FRP 里把本地 " + bound + "/tcp 和 " + bound + "/udp 映射到同一个远程端口，");
        System.out.println("客户端地址写 rr://<FRP 域名或 IP>:<远程端口>/ 即可（地址栏可手动改成 rr+udp:// 走 UDP）。");
        System.out.println("按 Ctrl+C 停止服务。");
        new CountDownLatch(1).await();
    }

    private static String readFile(File f) throws Exception {
        if (!f.isFile()) throw new IllegalArgumentException("文件不存在: " + f.getAbsolutePath());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void writeFile(File f, String s) throws Exception {
        File parent = f.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        Files.write(f.toPath(), s.getBytes(StandardCharsets.UTF_8));
    }

    private static List<String> localIpv4() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (!ip.startsWith("169.254.")) out.add(ip);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
