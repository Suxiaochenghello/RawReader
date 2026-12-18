package com.rawreader.desktop;

import java.awt.AWTEvent;
import java.awt.EventQueue;
import java.awt.event.InvocationEvent;

/**
 * 兜底事件队列：丢弃 Windows 输入法适配层（sun.awt.windows.WInputMethod$*）派发的 InvocationEvent。
 * 这类事件在 JDK-8305479 中会等待一个可能永远不被置位的 native 事件，导致 EDT 永久卡死。
 * 主流程已通过 ImeFreeFrame / ImeFreeDialog 断掉 AWT 输入法上下文，这里只是第二道保险。
 */
final class SafeEventQueue extends EventQueue {
    @Override
    protected void dispatchEvent(AWTEvent event) {
        if (event instanceof InvocationEvent && event.getID() == InvocationEvent.INVOCATION_DEFAULT) {
            try {
                if (event.paramString().contains("sun.awt.windows.WInputMethod$")) {
                    return;
                }
            } catch (RuntimeException ignored) {
            }
        }
        super.dispatchEvent(event);
    }
}
