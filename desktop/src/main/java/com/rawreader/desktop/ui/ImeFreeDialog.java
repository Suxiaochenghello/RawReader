package com.rawreader.desktop.ui;

import javax.swing.JDialog;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.im.InputContext;

/**
 * 桌面端所有对话框的基类：与 {@link ImeFreeFrame} 同理，getInputContext() 恒返回 null，
 * 避免触发 JDK-8305479 中 WInputMethod 初始化丢信号导致的 EDT 永久卡死。
 */
public class ImeFreeDialog extends JDialog {
    public ImeFreeDialog(Frame owner, String title, boolean modal) {
        super(owner, title, modal);
    }

    public ImeFreeDialog(Dialog owner, String title, boolean modal) {
        super(owner, title, modal);
    }

    @Override
    public InputContext getInputContext() {
        return null;
    }
}
