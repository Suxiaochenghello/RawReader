package com.rawreader.core.transport;

/** 每个连接一个处理线程，按帧顺序处理请求。 */
public interface ConnectionHandler {
    void handle(Connection conn) throws Exception;
}
