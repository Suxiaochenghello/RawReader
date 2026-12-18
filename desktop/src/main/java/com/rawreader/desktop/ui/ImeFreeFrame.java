package com.rawreader.desktop.ui;

import javax.swing.JFrame;
import java.awt.im.InputContext;

/**
 * 桌面端主窗口基类：把 AWT 输入法上下文直接断掉。
 * <p>
 * 背景：Windows 上 JDK 的输入法适配层（sun.awt.windows.WInputMethod）在创建/调用时走
 * AwtToolkit::InvokeInputMethodFunction，该函数等待一个自动重置事件，存在丢信号竞态
 * （JDK-8305479，8u361/11/17/19/20/21 均受影响，至今未修）。一旦丢信号，EDT 会永久停在
 * WInputMethod.createNativeContext，窗口随即“未响应”——拖不动、点 X 关不掉。
 * <p>
 * 只要任意组件在派发焦点/键盘事件时拿到非空的 InputContext，就会懒加载 WInputMethod。
 * 这里让顶层窗口的 getInputContext() 恒返回 null，子组件沿父链回溯到这里后直接跳过输入法派发，
 * WInputMethod 永远不会被创建。文本输入本身不受影响（地址栏内容为 ASCII，中文可粘贴）。
 */
public class ImeFreeFrame extends JFrame {
    public ImeFreeFrame(String title) {
        super(title);
    }

    @Override
    public InputContext getInputContext() {
        return null;
    }
}
