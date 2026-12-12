/*
 * 精简版 FreeRDP Android JNI 封装。
 * 包名/类名/方法与 FreeRDP 2.x (libfreerdp-android.so) 的动态注册保持兼容，
 * 去掉了上游对 GlobalApp/SessionState/Bookmark 等业务类的依赖，
 * 改用一个静态 UITaskListener 回调，便于集成到任意 App。
 *
 * FreeRDP 许可：Apache-2.0。
 */
package com.freerdp.freerdpcore.services;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

public class LibFreeRDP {
    private static final String TAG = "LibFreeRDP";

    /** 会话事件回调（由 Kotlin 层注册） */
    public interface UITaskListener {
        void OnConnectionSuccess(long inst);
        void OnConnectionFailure(long inst);
        void OnPreConnect(long inst);
        void OnDisconnecting(long inst);
        void OnDisconnected(long inst);
        void OnSettingsChanged(long inst, int width, int height, int bpp);
        boolean OnAuthenticate(long inst, StringBuilder username, StringBuilder domain, StringBuilder password);
        boolean OnGatewayAuthenticate(long inst, StringBuilder username, StringBuilder domain, StringBuilder password);
        int OnVerifyCertificate(long inst, String commonName, String subject, String issuer, String fingerprint, boolean hostMismatch);
        int OnVerifyChangedCertificate(long inst, String commonName, String subject, String issuer, String fingerprint, String oldSubject, String oldIssuer, String oldFingerprint);
        void OnGraphicsUpdate(long inst, int x, int y, int width, int height);
        void OnGraphicsResize(long inst, int width, int height, int bpp);
        void OnRemoteClipboardChanged(long inst, String data);
    }

    private static UITaskListener uiListener;

    public static void setUITaskListener(UITaskListener l) { uiListener = l; }

    static {
        try {
            System.loadLibrary("freerdp-android");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "load freerdp-android failed", e);
            throw e;
        }
    }

    // ============ native 声明（签名必须与 so 动态注册一致）============
    private static native boolean freerdp_has_h264();
    private static native String freerdp_get_jni_version();
    private static native String freerdp_get_version();
    private static native String freerdp_get_build_date();
    private static native String freerdp_get_build_revision();
    private static native String freerdp_get_build_config();
    private static native long freerdp_new(Context context);
    private static native void freerdp_free(long inst);
    private static native boolean freerdp_parse_arguments(long inst, String[] args);
    private static native boolean freerdp_connect(long inst);
    private static native boolean freerdp_disconnect(long inst);
    private static native boolean freerdp_update_graphics(long inst, Bitmap bitmap, int x, int y, int width, int height);
    private static native boolean freerdp_send_cursor_event(long inst, int x, int y, int flags);
    private static native boolean freerdp_send_key_event(long inst, int keycode, boolean down);
    private static native boolean freerdp_send_unicodekey_event(long inst, int keycode, boolean down);
    private static native boolean freerdp_send_clipboard_data(long inst, String data);
    private static native String freerdp_get_last_error_string(long inst);

    // ============ public API ============
    public static long newInstance(Context ctx) { return freerdp_new(ctx); }
    public static void free(long inst) { freerdp_free(inst); }
    public static boolean connect(long inst) { return freerdp_connect(inst); }
    public static boolean disconnect(long inst) { return freerdp_disconnect(inst); }
    public static String getVersion() { return freerdp_get_version(); }
    public static String getLastErrorString(long inst) { return freerdp_get_last_error_string(inst); }

    public static boolean parseArguments(long inst, String[] args) {
        return freerdp_parse_arguments(inst, args);
    }

    public static boolean updateGraphics(long inst, Bitmap bitmap, int x, int y, int w, int h) {
        return freerdp_update_graphics(inst, bitmap, x, y, w, h);
    }

    public static boolean sendCursorEvent(long inst, int x, int y, int flags) {
        return freerdp_send_cursor_event(inst, x, y, flags);
    }

    public static boolean sendKeyEvent(long inst, int keycode, boolean down) {
        return freerdp_send_key_event(inst, keycode, down);
    }

    public static boolean sendUnicodeKeyEvent(long inst, int keycode, boolean down) {
        return freerdp_send_unicodekey_event(inst, keycode, down);
    }

    public static boolean sendClipboardData(long inst, String data) {
        return freerdp_send_clipboard_data(inst, data);
    }

    public static boolean hasH264Support() {
        try { return freerdp_has_h264(); } catch (Throwable t) { return false; }
    }

    // ============ native 回调入口（方法名/签名必须保持）============
    private static void OnConnectionSuccess(long inst) {
        if (uiListener != null) uiListener.OnConnectionSuccess(inst);
    }

    private static void OnConnectionFailure(long inst) {
        if (uiListener != null) uiListener.OnConnectionFailure(inst);
    }

    private static void OnPreConnect(long inst) {
        if (uiListener != null) uiListener.OnPreConnect(inst);
    }

    private static void OnDisconnecting(long inst) {
        if (uiListener != null) uiListener.OnDisconnecting(inst);
    }

    private static void OnDisconnected(long inst) {
        if (uiListener != null) uiListener.OnDisconnected(inst);
    }

    private static void OnSettingsChanged(long inst, int width, int height, int bpp) {
        if (uiListener != null) uiListener.OnSettingsChanged(inst, width, height, bpp);
    }

    private static boolean OnAuthenticate(long inst, StringBuilder username, StringBuilder domain, StringBuilder password) {
        if (uiListener != null) return uiListener.OnAuthenticate(inst, username, domain, password);
        return false;
    }

    private static boolean OnGatewayAuthenticate(long inst, StringBuilder username, StringBuilder domain, StringBuilder password) {
        if (uiListener != null) return uiListener.OnGatewayAuthenticate(inst, username, domain, password);
        return false;
    }

    private static int OnVerifyCertificate(long inst, String commonName, String subject, String issuer, String fingerprint, boolean hostMismatch) {
        if (uiListener != null) return uiListener.OnVerifyCertificate(inst, commonName, subject, issuer, fingerprint, hostMismatch);
        return 0;
    }

    private static int OnVerifyChangedCertificate(long inst, String commonName, String subject, String issuer, String fingerprint, String oldSubject, String oldIssuer, String oldFingerprint) {
        if (uiListener != null) return uiListener.OnVerifyChangedCertificate(inst, commonName, subject, issuer, fingerprint, oldSubject, oldIssuer, oldFingerprint);
        return 0;
    }

    private static void OnGraphicsUpdate(long inst, int x, int y, int width, int height) {
        if (uiListener != null) uiListener.OnGraphicsUpdate(inst, x, y, width, height);
    }

    private static void OnGraphicsResize(long inst, int width, int height, int bpp) {
        if (uiListener != null) uiListener.OnGraphicsResize(inst, width, height, bpp);
    }

    private static void OnRemoteClipboardChanged(long inst, String data) {
        if (uiListener != null) uiListener.OnRemoteClipboardChanged(inst, data);
    }
}
