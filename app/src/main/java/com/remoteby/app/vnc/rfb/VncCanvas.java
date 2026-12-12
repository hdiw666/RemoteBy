/*
 * 兼容常量类：android-vnc-viewer 的 RfbProto.writeModifierKeyEvents 引用了
 * 原 VncCanvas 中的修饰键掩码。移植时去掉了 UI 层的 VncCanvas，这里保留
 * 同名常量仅为让协议层通过编译（值等同于 Android KeyEvent.META_*）。
 *
 * 来源：android-vnc-viewer (GPLv2), VncCanvas.java
 */
package com.remoteby.app.vnc.rfb;

final class VncCanvas {
    private VncCanvas() {}

    static final int CTRL_MASK = android.view.KeyEvent.META_SYM_ON;
    static final int SHIFT_MASK = android.view.KeyEvent.META_SHIFT_ON;
    static final int META_MASK = 0;
    static final int ALT_MASK = android.view.KeyEvent.META_ALT_ON;
}
