package com.rawreader.core.transport;

import com.rawreader.core.protocol.Frame;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class TcpConnection implements Connection {
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Object sendLock = new Object();
    private volatile boolean open = true;

    public TcpConnection(Socket socket) throws IOException {
        this.socket = socket;
        socket.setTcpNoDelay(true);
        this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 64 * 1024));
        this.out = new BufferedOutputStream(socket.getOutputStream(), 64 * 1024);
    }

    public static TcpConnection connect(String host, int port, int timeoutMs) throws IOException {
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), timeoutMs);
        return new TcpConnection(s);
    }

    @Override
    public void send(Frame f) throws IOException {
        synchronized (sendLock) {
            Frame.Codec.write(out, f);
        }
    }

    @Override
    public Frame read() throws IOException {
        return Frame.Codec.read(in);
    }

    @Override
    public void close() {
        open = false;
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    public boolean isOpen() {
        return open && !socket.isClosed();
    }
}
