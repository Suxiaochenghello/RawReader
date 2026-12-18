package com.rawreader.core.transport;

import com.rawreader.core.protocol.Frame;

import java.io.Closeable;
import java.io.IOException;

/** 帧连接抽象：TCP 与 UDP 可靠层都实现它。 */
public interface Connection extends Closeable {
    void send(Frame f) throws IOException;

    /** 阻塞读取下一帧，对端关闭或本端关闭返回 null。 */
    Frame read() throws IOException;

    @Override
    void close();
}
