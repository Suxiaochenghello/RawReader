package com.rawreader.desktop.ui;

import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Frame;
import java.awt.Window;
import java.io.File;

/**
 * 统一的提示 / 确认 / 输入 / 文件选择对话框。
 * <p>
 * 全部挂载在 {@link ImeFreeDialog} 上：宿主窗口的 getInputContext() 恒为 null，
 * AWT 不会创建 Windows 输入法适配器（WInputMethod），从而规避 JDK-8305479
 * （InvokeInputMethodFunction 丢信号导致 EDT 永久卡死、窗口既拖不动也关不掉）。
 * 不使用 JOptionPane.showXxxDialog / JFileChooser.showXxxDialog，因为它们会各自 new 普通 JDialog。
 */
public final class Dialogs {
    public static final int YES = JOptionPane.YES_OPTION;
    public static final int NO = JOptionPane.NO_OPTION;
    public static final int CLOSED = JOptionPane.CLOSED_OPTION;

    private Dialogs() {
    }

    private static ImeFreeDialog newDialog(Component parent, String title) {
        Window w = null;
        if (parent != null) {
            w = (parent instanceof Window) ? (Window) parent : SwingUtilities.getWindowAncestor(parent);
        }
        if (w instanceof Frame) return new ImeFreeDialog((Frame) w, title, true);
        if (w instanceof Dialog) return new ImeFreeDialog((Dialog) w, title, true);
        return new ImeFreeDialog((Frame) null, title, true);
    }

    private static Object showPane(Component parent, String title, JOptionPane pane, boolean waitForInput) {
        ImeFreeDialog dialog = newDialog(parent, title);
        dialog.setContentPane(pane);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        pane.addPropertyChangeListener(ev -> {
            if ("value".equals(ev.getPropertyName())) {
                Object v = pane.getValue();
                if (v != null && !JOptionPane.UNINITIALIZED_VALUE.equals(v)) {
                    dialog.dispose();
                }
            }
        });
        dialog.pack();
        dialog.setResizable(false);
        dialog.setLocationRelativeTo(parent);
        pane.selectInitialValue();
        dialog.setVisible(true);
        if (waitForInput) {
            Object in = pane.getInputValue();
            return JOptionPane.UNINITIALIZED_VALUE.equals(in) ? null : in;
        }
        Object v = pane.getValue();
        return v instanceof Integer ? v : JOptionPane.CLOSED_OPTION;
    }

    public static void info(Component parent, String message) {
        info(parent, "提示", message);
    }

    public static void info(Component parent, String title, String message) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.INFORMATION_MESSAGE, JOptionPane.DEFAULT_OPTION);
        showPane(parent, title, pane, false);
    }

    public static void error(Component parent, String title, String message) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.ERROR_MESSAGE, JOptionPane.DEFAULT_OPTION);
        showPane(parent, title, pane, false);
    }

    /** 是 / 否 确认，返回 {@link #YES}、{@link #NO} 或 {@link #CLOSED}（直接关窗）。 */
    public static int confirmYesNo(Component parent, String title, String message) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.QUESTION_MESSAGE, JOptionPane.YES_NO_OPTION);
        Object v = showPane(parent, title, pane, false);
        return v instanceof Integer ? (Integer) v : JOptionPane.CLOSED_OPTION;
    }

    /** 单行文本输入；取消或直接关窗返回 null。 */
    public static String input(Component parent, String title, String message, String initial) {
        JOptionPane pane = new JOptionPane(message, JOptionPane.QUESTION_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
        pane.setWantsInput(true);
        pane.setInitialSelectionValue(initial);
        Object v = showPane(parent, title, pane, true);
        return v == null ? null : String.valueOf(v);
    }

    /** 选择一个目录；取消返回 null。 */
    public static File chooseDirectory(Component parent, String title, File initial) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle(title);
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (initial != null && initial.isDirectory()) fc.setCurrentDirectory(initial);
        return chooseFile(parent, title, fc);
    }

    /** 选择要打开的文件；取消返回 null。 */
    public static File chooseOpenFile(Component parent, String title) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle(title);
        return chooseFile(parent, title, fc);
    }

    /** 选择保存位置；取消返回 null。 */
    public static File chooseSaveFile(Component parent, String title, File initial) {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle(title);
        if (initial != null) {
            if (initial.getParentFile() != null && initial.getParentFile().isDirectory()) {
                fc.setCurrentDirectory(initial.getParentFile());
            }
            fc.setSelectedFile(initial);
        }
        return chooseFile(parent, title, fc);
    }

    /** 把 JFileChooser 作为内容塞进 ImeFreeDialog（不让它自建 JDialog）。 */
    private static File chooseFile(Component parent, String title, JFileChooser fc) {
        ImeFreeDialog dialog = newDialog(parent, title);
        final File[] result = {null};
        fc.addActionListener(ev -> {
            if (JFileChooser.APPROVE_SELECTION.equals(ev.getActionCommand())) {
                result[0] = fc.getSelectedFile();
            }
            dialog.dispose();
        });
        dialog.setContentPane(fc);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return result[0];
    }
}
