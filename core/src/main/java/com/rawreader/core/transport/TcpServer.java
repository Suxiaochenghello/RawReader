package com.rawreader.core.transport;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public final class TcpServer implements Closeable {
    private final int port;
    private final String bindHost;
    private final ConnectionHandler handler;
    private ServerSocket serverSocket;
    private volatile boolean running;
    private Thread acceptThread;

    public TcpServer(String bindHost, int port, ConnectionHandler handler) {
        this.bindHost = bindHost;
        this.port = port;
        this.handler = handler;
    }

    public void start() throws IOException {
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(bindHost, port));
        running = true;
        acceptThread = new Thread(this::acceptLoop, "rrp-tcp-accept-" + port);
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                Thread t = new Thread(() -> {
                    TcpConnection c = null;
                    try {
                        c = new TcpConnection(s);
                        handler.handle(c);
                    } catch (Exception ignored) {
                    } finally {
                        if (c != null) c.close();
                        try {
                            s.close();
                        } catch (IOException ignored) {
                        }
                    }
                }, "rrp-tcp-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) {
                    try {
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
            }
        }
    }

    public int getPort() {
        return serverSocket != null ? serverSocket.getLocalPort() : port;
    }

    @Override
    public void close() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {
        }
    }
}
