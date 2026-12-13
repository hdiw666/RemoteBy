/*
 * Copyright (C) 2009 Michael A. MacDonald
 * Copyright (C) 2010 antlersoft
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 2 of the License, or
 * (at your option) any later version.
 *
 * 移植说明：本文件从 android-vnc-viewer (antlersoft) 的 VncCanvas.java
 * 抽取 RFB 协议循环与全部解码器（Raw/CopyRect/RRE/CoRRE/Hextile/ZRLE/Zlib），
 * 去掉 Android View/Activity 耦合，改用纯 Java int[] 帧缓冲，通过 FrameSource
 * 把像素暴露给绘制线程（绘制线程自行 setPixels 到独占 Bitmap，杜绝跨线程共享
 * Bitmap 导致的 native 崩溃）。协议握手/认证复用同包的 RfbProto。
 */
package com.remoteby.app.vnc.rfb;

import android.graphics.Color;
import android.util.Log;
import com.remoteby.app.util.L10n;

import java.io.IOException;
import java.util.zip.Inflater;

/**
 * 开源 RFB 协议引擎。运行在调用方提供的后台线程中；每帧更新只递增 frameSeq
 * 并回调 {@link FrameCallback#onFrame()}，绘制线程通过 {@link FrameSource} 读取像素。
 */
public class OpenSourceVncEngine implements FrameSource {

    private static final String TAG = "VncEngine";

    public interface FrameCallback {
        /** 收到新的帧缓冲尺寸（首帧或 NewFBSize）。 */
        void onFrameSize(int width, int height);
        /** 一帧更新完成，绘制线程可据此触发重绘（像素通过 FrameSource 读取）。 */
        void onFrame();
        /** 状态变化：connecting / connected / disconnected / error。 */
        void onState(String state, String message);
    }

    private final String host;
    private final int port;
    private final String password;
    private final FrameCallback callback;

    private volatile boolean maintainConnection = true;
    private RfbProto rfb;

    // 颜色模型 / 解码参数
    private COLORMODEL pendingColorModel = COLORMODEL.C24bit;
    private int bytesPerPixel = 0;
    private int[] colorPalette = null;

    // 帧缓冲：只由 RFB 线程写入的 int[] ARGB 像素；绘制线程只读并自行 setPixels。
    // 关键：这里不再持有任何 Bitmap，从根本上杜绝跨线程共享 Bitmap 导致的 native 崩溃。
    private volatile int[] framePixels;
    // 帧序号：写完一帧递增，绘制线程据此判断是否需要重绘（volatile 保证可见性）
    private volatile int frameSeq = 0;
    // 图像质量档位：0=高清 1=均衡 2=流畅 3=省电
    private final int quality;
    private long lastPublishMs = 0;
    private long publishIntervalMs = 0;
    private volatile int fbWidth, fbHeight;

    // 解码临时缓冲
    private byte[] handleRawRectBuffer = new byte[128];
    private byte[] bg_buf = new byte[4];
    private byte[] rre_buf = new byte[128];
    private byte[] handleZlibRectBuffer = new byte[128];
    private byte[] zrleBuf;
    private int[] zrleTilePixels;
    private ZlibInStream zrleInStream;
    private byte[] zlibBuf;
    private Inflater zlibInflater;
    // Hextile 跨 tile 保留的前景色/背景色
    private int hextile_bg, hextile_fg;

    private int[] encodingsSaved = new int[20];
    private int nEncodingsSaved = 0;

    public OpenSourceVncEngine(String host, int port, String password, int quality, FrameCallback callback) {
        this.host = host;
        this.port = port;
        this.password = password == null ? "" : password;
        this.quality = Math.max(0, Math.min(3, quality));
        this.callback = callback;
        // 质量档位只影响本地显示色深与帧率节流，协议层统一保持 24bit 真彩，
        // 避免低色深 ZRLE 索引色解码路径差异导致显示异常。
        switch (this.quality) {
            case 1:  publishIntervalMs = 33; break;  // 均衡 30fps
            case 2:  publishIntervalMs = 50; break;  // 流畅 20fps
            case 3:  publishIntervalMs = 66; break;  // 省电 15fps
            default: publishIntervalMs = 0;  break;  // 高清 不限帧
        }
    }

    /** 请求停止连接循环（应在后台线程调用 join 等待退出）。 */
    public void close() {
        maintainConnection = false;
        RfbProto r = rfb;
        if (r != null) r.close();
    }

    /** 是否处于正常协议阶段，用于判断是否可发送输入事件。 */
    public boolean isConnected() {
        RfbProto r = rfb;
        return r != null && r.inNormalProtocol && maintainConnection;
    }

    /**
     * 建立连接并进入消息循环。阻塞，须在后台线程调用。
     */
    public void run() throws Exception {
        maintainConnection = true;
        callback.onState("connecting", L10n.INSTANCE.pick("正在连接", "Connecting to") + " " + host + ":" + port);
        try {
            rfb = new RfbProto(host, port);
            // 1) 协议版本：必须先读服务端版本，再回写客户端版本（漏写会导致双方互相等待而卡在连接中）
            rfb.readVersionMsg();
            Log.i(TAG, "服务端 RFB 版本 " + rfb.serverMajor + "." + rfb.serverMinor);
            rfb.writeVersionMsg();
            Log.i(TAG, "客户端 RFB 版本 " + rfb.clientMajor + "." + rfb.clientMinor);
            // 2) 安全类型协商 + 认证
            int secType = rfb.negotiateSecurity(0 /* bitPref: 自动 */);
            int authType;
            if (secType == RfbProto.SecTypeUltra34) {
                // UltraVNC 用户名+密码认证
                rfb.prepareDH();
                authType = RfbProto.AuthUltra;
            } else {
                authType = secType;
            }
            switch (authType) {
                case RfbProto.SecTypeNone:
                    rfb.authenticateNone();
                    break;
                case RfbProto.SecTypeVncAuth:
                    rfb.authenticateVNC(password);
                    break;
                case RfbProto.AuthUltra:
                    rfb.authenticateDH("", password);
                    break;
                default:
                    throw new Exception(L10n.INSTANCE.pick("不支持的安全类型: ", "Unsupported security type: ") + secType);
            }
            // 3) ClientInit
            rfb.writeClientInit();
            // 4) ServerInit
            rfb.readServerInit();

            fbWidth = rfb.framebufferWidth;
            fbHeight = rfb.framebufferHeight;
            allocateFramebuffer(fbWidth, fbHeight);
            callback.onFrameSize(fbWidth, fbHeight);
            callback.onState("connected", L10n.INSTANCE.pick("已连接", "Connected") + " " + fbWidth + "x" + fbHeight);

            // 5) 设置像素格式（24bit 真彩）
            setPixelFormat();
            // 6) 协商编码 + 请求首次全量更新
            setEncodings();
            rfb.writeFramebufferUpdateRequest(0, 0, fbWidth, fbHeight, false);

            // 7) 主消息循环
            processNormalProtocol();
        } catch (Exception e) {
            Log.e(TAG, "VNC 连接异常", e);
            callback.onState("error", friendlyError(e));
            throw e;
        } finally {
            RfbProto r = rfb;
            if (r != null) r.close();
            rfb = null;
            callback.onState("disconnected", L10n.INSTANCE.pick("已断开", "Disconnected"));
        }
    }

    private String friendlyError(Exception e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        if (m.contains("refused")) return L10n.INSTANCE.pick("连接被拒绝，请确认 VNC 服务已启动", "Connection refused. Please check the VNC service is running");
        if (m.contains("timeout") || e instanceof java.net.SocketTimeoutException)
            return L10n.INSTANCE.pick("连接超时，请检查主机与端口", "Connection timed out. Please check the host and port");
        if (m.contains("UnknownHost") || e instanceof java.net.UnknownHostException)
            return L10n.INSTANCE.pick("无法解析主机地址", "Cannot resolve the host address");
        if (m.contains("auth") || m.contains("Auth") || m.contains("password"))
            return L10n.INSTANCE.pick("认证失败，请检查 VNC 密码", "Authentication failed. Please check the VNC password");
        return m;
    }

    private void allocateFramebuffer(int w, int h) {
        if (w <= 0 || h <= 0) throw new IllegalArgumentException(L10n.INSTANCE.pick("非法帧缓冲尺寸 ", "Invalid framebuffer size ") + w + "x" + h);
        // 限制超大帧缓冲，避免异常尺寸直接 OOM
        final long MAX_PIXELS = 12L * 1024 * 1024; // 约 4K
        if ((long) w * h > MAX_PIXELS) throw new IllegalArgumentException(L10n.INSTANCE.pick("帧缓冲尺寸过大: ", "Framebuffer too large: ") + w + "x" + h);
        fbWidth = w;
        fbHeight = h;
        framePixels = new int[w * h];
        java.util.Arrays.fill(framePixels, 0xFF000000);
        frameSeq++;
        lastPublishMs = 0;
    }

    /**
     * 标记一帧完成：只递增帧序号并回调，不再触碰任何 Bitmap。
     * 绘制线程在 VncSurfaceView 中自行从 getFramePixels() 读取并 setPixels 到独占 Bitmap。
     */
    private void publishFrame() { publishFrame(false); }

    private void publishFrame(boolean force) {
        if (framePixels == null) return;
        long now = System.currentTimeMillis();
        if (!force && publishIntervalMs > 0 && (now - lastPublishMs) < publishIntervalMs) return;
        lastPublishMs = now;
        frameSeq++;
        try {
            callback.onFrame();
        } catch (Throwable t) {
            Log.e(TAG, "onFrame callback error", t);
        }
    }

    // ============ FrameSource 实现：供绘制线程读取 ============

    @Override public int[] getFramePixels() { return framePixels; }
    @Override public int getFrameSeq() { return frameSeq; }
    @Override public int getFrameWidth() { return fbWidth; }
    @Override public int getFrameHeight() { return fbHeight; }

    private void setPixelFormat() throws IOException {
        pendingColorModel.setPixelFormat(rfb);
        bytesPerPixel = pendingColorModel.bpp();
        colorPalette = pendingColorModel.palette();
    }

    private void setEncodings() throws IOException {
        if (rfb == null || !rfb.inNormalProtocol) return;
        int[] enc = new int[16];
        int n = 0;
        // 优先 ZRLE，随后 Hextile / RRE / CopyRect / Raw；伪编码 LastRect + NewFBSize
        enc[n++] = RfbProto.EncodingZRLE;
        enc[n++] = RfbProto.EncodingHextile;
        enc[n++] = RfbProto.EncodingCoRRE;
        enc[n++] = RfbProto.EncodingRRE;
        enc[n++] = RfbProto.EncodingCopyRect;
        enc[n++] = RfbProto.EncodingRaw;
        enc[n++] = RfbProto.EncodingLastRect;
        enc[n++] = RfbProto.EncodingNewFBSize;
        rfb.writeSetEncodings(enc, n);
    }

    private void processNormalProtocol() throws Exception {
        while (maintainConnection) {
            int msgType = rfb.readServerMessageType();
            switch (msgType) {
                case RfbProto.FramebufferUpdate:
                    rfb.readFramebufferUpdate();
                    for (int i = 0; i < rfb.updateNRects; i++) {
                        if (!maintainConnection) break;
                        rfb.readFramebufferUpdateRectHdr();
                        int rx = rfb.updateRectX, ry = rfb.updateRectY;
                        int rw = rfb.updateRectW, rh = rfb.updateRectH;

                        if (rfb.updateRectEncoding == RfbProto.EncodingLastRect) break;

                        if (rfb.updateRectEncoding == RfbProto.EncodingNewFBSize) {
                            handleNewFramebufferSize(rw, rh);
                            break;
                        }
                        if (rfb.updateRectEncoding == RfbProto.EncodingXCursor
                                || rfb.updateRectEncoding == RfbProto.EncodingRichCursor
                                || rfb.updateRectEncoding == RfbProto.EncodingPointerPos) {
                            continue; // 忽略光标/指针伪编码
                        }

                        try {
                            switch (rfb.updateRectEncoding) {
                                case RfbProto.EncodingRaw:
                                    handleRawRect(rx, ry, rw, rh, true);
                                    break;
                                case RfbProto.EncodingCopyRect:
                                    handleCopyRect(rx, ry, rw, rh);
                                    break;
                                case RfbProto.EncodingRRE:
                                    handleRRERect(rx, ry, rw, rh);
                                    break;
                                case RfbProto.EncodingCoRRE:
                                    handleCoRRERect(rx, ry, rw, rh);
                                    break;
                                case RfbProto.EncodingHextile:
                                    handleHextileRect(rx, ry, rw, rh);
                                    break;
                                case RfbProto.EncodingZRLE:
                                    handleZRLERect(rx, ry, rw, rh);
                                    break;
                                case RfbProto.EncodingZlib:
                                    handleZlibRect(rx, ry, rw, rh);
                                    break;
                                default:
                                    Log.w(TAG, "未知编码 " + rfb.updateRectEncoding);
                            }
                        } catch (Exception e) {
                            Log.e(TAG, "解码矩形失败 encoding=" + rfb.updateRectEncoding, e);
                            // 单个矩形解码失败不应终止整个会话
                        }
                    }
                    // 一帧的所有矩形解码完成后统一发布一次（避免每矩形 copy 造成 OOM）
                    publishFrame();
                    // 请求下一次增量更新
                    rfb.writeFramebufferUpdateRequest(0, 0, fbWidth, fbHeight, true);
                    break;

                case RfbProto.SetColourMapEntries:
                    // 24bit 真彩模式下服务端不应发色表项；忽略以免中断
                    Log.w(TAG, "忽略 SetColourMapEntries");
                    break;
                case RfbProto.Bell:
                    break;
                case RfbProto.ServerCutText:
                    rfb.readServerCutText();
                    break;
                case RfbProto.TextChat:
                    rfb.readTextChatMsg();
                    break;
                default:
                    throw new Exception(L10n.INSTANCE.pick("未知 RFB 消息类型 ", "Unknown RFB message type ") + msgType);
            }
        }
    }

    private void handleNewFramebufferSize(int w, int h) throws IOException {
        fbWidth = w;
        fbHeight = h;
        rfb.setFramebufferSize(w, h);
        allocateFramebuffer(w, h);
        callback.onFrameSize(w, h);
        rfb.writeFramebufferUpdateRequest(0, 0, fbWidth, fbHeight, false);
    }

    // ============ 输入事件（转发到开源协议层）============

    public synchronized void sendPointer(int x, int y, int modifiers, int pointerMask) {
        RfbProto r = rfb;
        if (r == null || !r.inNormalProtocol) return;
        try {
            r.writePointerEvent(x, y, modifiers, pointerMask);
        } catch (IOException e) {
            Log.w(TAG, "sendPointer", e);
        }
    }

    public synchronized void sendKey(int keysym, boolean down) {
        RfbProto r = rfb;
        if (r == null || !r.inNormalProtocol) return;
        try {
            r.writeKeyEvent(keysym, 0, down);
        } catch (IOException e) {
            Log.w(TAG, "sendKey", e);
        }
    }

    // ============ 帧缓冲绘制原语（替代原库 BitmapData 的 Canvas 操作）============

    private int offset(int x, int y) {
        return y * fbWidth + x;
    }

    private boolean validDraw(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && x + w <= fbWidth && y + h <= fbHeight
                && framePixels != null && w > 0 && h > 0;
    }

    /** 用纯色填充矩形（替代 Paint + Canvas.drawRect）。 */
    private void drawRect(int x, int y, int w, int h, int color) {
        if (!validDraw(x, y, w, h)) return;
        for (int dy = y; dy < y + h; dy++) {
            int off = offset(x, dy);
            java.util.Arrays.fill(framePixels, off, off + w, color);
        }
    }

    /** CopyRect：先按行拷入临时数组，避免同一缓冲区自读自写。 */
    private void copyRect(int srcX, int srcY, int w, int h, int dstX, int dstY) {
        if (!validDraw(dstX, dstY, w, h)) return;
        if (!validDraw(srcX, srcY, w, h)) return;
        for (int row = 0; row < h; row++) {
            int[] tmp = new int[w];
            System.arraycopy(framePixels, offset(srcX, srcY + row), tmp, 0, w);
            System.arraycopy(tmp, 0, framePixels, offset(dstX, dstY + row), w);
        }
    }

    // ============ 解码器（移植自 android-vnc-viewer VncCanvas）============

    private void handleRawRect(int x, int y, int w, int h, boolean paint) throws IOException {
        if (!validDraw(x, y, w, h)) {
            // 仍需把数据读完，保持流同步
            int l = w * bytesPerPixel;
            byte[] skip = new byte[l];
            for (int dy = y; dy < y + h; dy++) rfb.readFully(skip, 0, l);
            return;
        }
        if (bytesPerPixel == 1) {
            if (w > handleRawRectBuffer.length) handleRawRectBuffer = new byte[w];
            for (int dy = y; dy < y + h; dy++) {
                rfb.readFully(handleRawRectBuffer, 0, w);
                int off = offset(x, dy);
                for (int i = 0; i < w; i++) {
                    framePixels[off + i] = colorPalette[0xFF & handleRawRectBuffer[i]];
                }
            }
        } else {
            final int l = w * 4;
            if (l > handleRawRectBuffer.length) handleRawRectBuffer = new byte[l];
            for (int dy = y; dy < y + h; dy++) {
                rfb.readFully(handleRawRectBuffer, 0, l);
                int off = offset(x, dy);
                for (int i = 0; i < w; i++) {
                    final int idx = i * 4;
                    framePixels[off + i] =
                            (handleRawRectBuffer[idx + 2] & 0xff) << 16
                            | (handleRawRectBuffer[idx + 1] & 0xff) << 8
                            | (handleRawRectBuffer[idx] & 0xff);
                }
            }
        }
    }

    private void handleCopyRect(int x, int y, int w, int h) throws IOException {
        rfb.readCopyRect();
        int srcX = rfb.copyRectSrcX;
        int srcY = rfb.copyRectSrcY;
        copyRect(srcX, srcY, w, h, x, y);
    }

    private void handleRRERect(int x, int y, int w, int h) throws IOException {
        boolean valid = validDraw(x, y, w, h);
        int nSubrects = rfb.is.readInt();
        rfb.readFully(bg_buf, 0, bytesPerPixel);
        int pixel;
        if (bytesPerPixel == 1) pixel = colorPalette[0xFF & bg_buf[0]];
        else pixel = Color.rgb(bg_buf[2] & 0xFF, bg_buf[1] & 0xFF, bg_buf[0] & 0xFF);
        if (valid) drawRect(x, y, w, h, pixel);

        int len = nSubrects * (bytesPerPixel + 8);
        if (len < 0 || len > 64 * 1024 * 1024) throw new IOException(L10n.INSTANCE.pick("RRE 子矩形数异常: ", "Invalid RRE subrect count: ") + nSubrects);
        if (len > rre_buf.length) rre_buf = new byte[len];
        rfb.readFully(rre_buf, 0, len);
        if (!valid) return;

        int i = 0;
        for (int j = 0; j < nSubrects; j++) {
            if (bytesPerPixel == 1) pixel = colorPalette[0xFF & rre_buf[i++]];
            else { pixel = Color.rgb(rre_buf[i + 2] & 0xFF, rre_buf[i + 1] & 0xFF, rre_buf[i] & 0xFF); i += 4; }
            int sx = x + ((rre_buf[i] & 0xff) << 8) + (rre_buf[i+1] & 0xff); i += 2;
            int sy = y + ((rre_buf[i] & 0xff) << 8) + (rre_buf[i+1] & 0xff); i += 2;
            int sw = ((rre_buf[i] & 0xff) << 8) + (rre_buf[i+1] & 0xff); i += 2;
            int sh = ((rre_buf[i] & 0xff) << 8) + (rre_buf[i+1] & 0xff); i += 2;
            drawRect(sx, sy, sw, sh, pixel);
        }
    }

    private void handleCoRRERect(int x, int y, int w, int h) throws IOException {
        boolean valid = validDraw(x, y, w, h);
        int nSubrects = rfb.is.readInt();
        rfb.readFully(bg_buf, 0, bytesPerPixel);
        int pixel;
        if (bytesPerPixel == 1) pixel = colorPalette[0xFF & bg_buf[0]];
        else pixel = Color.rgb(bg_buf[2] & 0xFF, bg_buf[1] & 0xFF, bg_buf[0] & 0xFF);
        if (valid) drawRect(x, y, w, h, pixel);

        int len = nSubrects * (bytesPerPixel + 8);
        if (len < 0 || len > 64 * 1024 * 1024) throw new IOException(L10n.INSTANCE.pick("CoRRE 子矩形数异常: ", "Invalid CoRRE subrect count: ") + nSubrects);
        if (len > rre_buf.length) rre_buf = new byte[len];
        rfb.readFully(rre_buf, 0, len);
        if (!valid) return;

        int i = 0;
        for (int j = 0; j < nSubrects; j++) {
            if (bytesPerPixel == 1) pixel = colorPalette[0xFF & rre_buf[i++]];
            else { pixel = Color.rgb(rre_buf[i + 2] & 0xFF, rre_buf[i + 1] & 0xFF, rre_buf[i] & 0xFF); i += 4; }
            int sx = x + (rre_buf[i++] & 0xFF);
            int sy = y + (rre_buf[i++] & 0xFF);
            int sw = rre_buf[i++] & 0xFF;
            int sh = rre_buf[i++] & 0xFF;
            drawRect(sx, sy, sw, sh, pixel);
        }
    }

    private void handleHextileRect(int x, int y, int w, int h) throws IOException {
        hextile_bg = Color.BLACK;
        hextile_fg = Color.BLACK;
        for (int ty = y; ty < y + h; ty += 16) {
            int th = Math.min(y + h - ty, 16);
            for (int tx = x; tx < x + w; tx += 16) {
                int tw = Math.min(x + w - tx, 16);
                handleHextileSubrect(tx, ty, tw, th);
            }
        }
    }

    private void handleHextileSubrect(int tx, int ty, int tw, int th) throws IOException {
        int subencoding = rfb.is.readUnsignedByte();
        if ((subencoding & RfbProto.HextileRaw) != 0) {
            handleRawRect(tx, ty, tw, th, false);
            return;
        }
        boolean valid = validDraw(tx, ty, tw, th);
        if (bytesPerPixel > bg_buf.length) throw new RuntimeException("impossible colordepth");
        if ((subencoding & RfbProto.HextileBackgroundSpecified) != 0) {
            rfb.readFully(bg_buf, 0, bytesPerPixel);
            if (bytesPerPixel == 1) hextile_bg = colorPalette[0xFF & bg_buf[0]];
            else hextile_bg = Color.rgb(bg_buf[2] & 0xFF, bg_buf[1] & 0xFF, bg_buf[0] & 0xFF);
        }
        if (valid) drawRect(tx, ty, tw, th, hextile_bg);

        if ((subencoding & RfbProto.HextileForegroundSpecified) != 0) {
            rfb.readFully(bg_buf, 0, bytesPerPixel);
            if (bytesPerPixel == 1) hextile_fg = colorPalette[0xFF & bg_buf[0]];
            else hextile_fg = Color.rgb(bg_buf[2] & 0xFF, bg_buf[1] & 0xFF, bg_buf[0] & 0xFF);
        }
        if ((subencoding & RfbProto.HextileAnySubrects) == 0) return;

        int nSubrects = rfb.is.readUnsignedByte();
        int bufsize = nSubrects * 2;
        if ((subencoding & RfbProto.HextileSubrectsColoured) != 0) bufsize += nSubrects * bytesPerPixel;
        if (bufsize < 0 || bufsize > 64 * 1024 * 1024) throw new IOException(L10n.INSTANCE.pick("Hextile 子矩形数异常", "Invalid Hextile subrect count"));
        if (rre_buf.length < bufsize) rre_buf = new byte[bufsize];
        rfb.readFully(rre_buf, 0, bufsize);

        int b1, b2, sx, sy, sw, sh;
        int i = 0;
        if ((subencoding & RfbProto.HextileSubrectsColoured) == 0) {
            for (int j = 0; j < nSubrects; j++) {
                b1 = rre_buf[i++] & 0xFF; b2 = rre_buf[i++] & 0xFF;
                sx = tx + (b1 >> 4); sy = ty + (b1 & 0xf);
                sw = (b2 >> 4) + 1; sh = (b2 & 0xf) + 1;
                if (valid) drawRect(sx, sy, sw, sh, hextile_fg);
            }
        } else if (bytesPerPixel == 1) {
            for (int j = 0; j < nSubrects; j++) {
                hextile_fg = colorPalette[0xFF & rre_buf[i++]];
                b1 = rre_buf[i++] & 0xFF; b2 = rre_buf[i++] & 0xFF;
                sx = tx + (b1 >> 4); sy = ty + (b1 & 0xf);
                sw = (b2 >> 4) + 1; sh = (b2 & 0xf) + 1;
                if (valid) drawRect(sx, sy, sw, sh, hextile_fg);
            }
        } else {
            for (int j = 0; j < nSubrects; j++) {
                hextile_fg = Color.rgb(rre_buf[i + 2] & 0xFF, rre_buf[i + 1] & 0xFF, rre_buf[i] & 0xFF);
                i += 4;
                b1 = rre_buf[i++] & 0xFF; b2 = rre_buf[i++] & 0xFF;
                sx = tx + (b1 >> 4); sy = ty + (b1 & 0xf);
                sw = (b2 >> 4) + 1; sh = (b2 & 0xf) + 1;
                if (valid) drawRect(sx, sy, sw, sh, hextile_fg);
            }
        }
    }

    private void handleZlibRect(int x, int y, int w, int h) throws Exception {
        boolean valid = validDraw(x, y, w, h);
        int nBytes = rfb.is.readInt();
        if (nBytes < 0 || nBytes > 64 * 1024 * 1024) throw new IOException(L10n.INSTANCE.pick("Zlib 数据大小异常: ", "Invalid Zlib data size: ") + nBytes);
        if (zlibBuf == null || zlibBuf.length < nBytes) zlibBuf = new byte[nBytes * 2 + 1];
        rfb.readFully(zlibBuf, 0, nBytes);
        if (zlibInflater == null) zlibInflater = new Inflater();
        zlibInflater.setInput(zlibBuf, 0, nBytes);

        if (bytesPerPixel == 1) {
            if (w > handleZlibRectBuffer.length) handleZlibRectBuffer = new byte[w];
            for (int dy = y; dy < y + h; dy++) {
                zlibInflater.inflate(handleZlibRectBuffer, 0, w);
                if (!valid) continue;
                int off = offset(x, dy);
                for (int i = 0; i < w; i++) framePixels[off + i] = colorPalette[0xFF & handleZlibRectBuffer[i]];
            }
        } else {
            final int l = w * 4;
            if (l > handleZlibRectBuffer.length) handleZlibRectBuffer = new byte[l];
            for (int dy = y; dy < y + h; dy++) {
                zlibInflater.inflate(handleZlibRectBuffer, 0, l);
                if (!valid) continue;
                int off = offset(x, dy);
                for (int i = 0; i < w; i++) {
                    final int idx = i * 4;
                    framePixels[off + i] =
                            (handleZlibRectBuffer[idx + 2] & 0xFF) << 16
                            | (handleZlibRectBuffer[idx + 1] & 0xFF) << 8
                            | (handleZlibRectBuffer[idx] & 0xFF);
                }
            }
        }
    }

    private int[] handleZRLERectPalette = new int[128];

    private void handleZRLERect(int x, int y, int w, int h) throws Exception {
        if (zrleInStream == null) zrleInStream = new ZlibInStream();
        int nBytes = rfb.is.readInt();
        if (nBytes < 0 || nBytes > 64 * 1024 * 1024) throw new Exception("ZRLE decoder: illegal compressed data size");
        if (zrleBuf == null || zrleBuf.length < nBytes) zrleBuf = new byte[nBytes + 4096];
        rfb.readFully(zrleBuf, 0, nBytes);
        zrleInStream.setUnderlying(new MemInStream(zrleBuf, 0, nBytes), nBytes);

        boolean valid = validDraw(x, y, w, h);
        for (int ty = y; ty < y + h; ty += 64) {
            int th = Math.min(y + h - ty, 64);
            for (int tx = x; tx < x + w; tx += 64) {
                int tw = Math.min(x + w - tx, 64);
                int mode = zrleInStream.readU8();
                boolean rle = (mode & 128) != 0;
                int palSize = mode & 127;
                readZrlePalette(handleZRLERectPalette, palSize);

                if (palSize == 1) {
                    int pix = handleZRLERectPalette[0];
                    int c = (bytesPerPixel == 1) ? colorPalette[0xFF & pix] : (0xFF000000 | pix);
                    if (valid) drawRect(tx, ty, tw, th, c);
                    continue;
                }
                if (!rle) {
                    if (palSize == 0) readZrleRawPixels(tw, th);
                    else readZrlePackedPixels(tw, th, handleZRLERectPalette, palSize);
                } else {
                    if (palSize == 0) readZrlePlainRLEPixels(tw, th);
                    else readZrlePackedRLEPixels(tw, th, handleZRLERectPalette);
                }
                if (valid) handleUpdatedZrleTile(tx, ty, tw, th);
            }
        }
        zrleInStream.reset();
    }

    private int readPixel(InStream is) throws Exception {
        if (bytesPerPixel == 1) return is.readU8();
        int p1 = is.readU8(), p2 = is.readU8(), p3 = is.readU8();
        return (p3 & 0xFF) << 16 | (p2 & 0xFF) << 8 | (p1 & 0xFF);
    }

    private byte[] readPixelsBuffer = new byte[128];

    private void readPixels(InStream is, int[] dst, int count) throws Exception {
        if (bytesPerPixel == 1) {
            if (count > readPixelsBuffer.length) readPixelsBuffer = new byte[count];
            is.readBytes(readPixelsBuffer, 0, count);
            for (int i = 0; i < count; i++) dst[i] = readPixelsBuffer[i] & 0xFF;
        } else {
            final int l = count * 3;
            if (l > readPixelsBuffer.length) readPixelsBuffer = new byte[l];
            is.readBytes(readPixelsBuffer, 0, l);
            for (int i = 0; i < count; i++) {
                final int idx = i * 3;
                dst[i] = ((readPixelsBuffer[idx + 2] & 0xFF) << 16
                        | (readPixelsBuffer[idx + 1] & 0xFF) << 8
                        | (readPixelsBuffer[idx] & 0xFF));
            }
        }
    }

    private void readZrlePalette(int[] palette, int palSize) throws Exception {
        readPixels(zrleInStream, palette, palSize);
    }

    private void readZrleRawPixels(int tw, int th) throws Exception {
        int len = tw * th;
        if (zrleTilePixels == null || len > zrleTilePixels.length) zrleTilePixels = new int[len];
        readPixels(zrleInStream, zrleTilePixels, len);
    }

    private void readZrlePackedPixels(int tw, int th, int[] palette, int palSize) throws Exception {
        int bppp = ((palSize > 16) ? 8 : ((palSize > 4) ? 4 : ((palSize > 2) ? 2 : 1)));
        int ptr = 0;
        int len = tw * th;
        if (zrleTilePixels == null || len > zrleTilePixels.length) zrleTilePixels = new int[len];
        for (int i = 0; i < th; i++) {
            int eol = ptr + tw;
            int b = 0, nbits = 0;
            while (ptr < eol) {
                if (nbits == 0) { b = zrleInStream.readU8(); nbits = 8; }
                nbits -= bppp;
                int index = (b >> nbits) & ((1 << bppp) - 1) & 127;
                if (bytesPerPixel == 1) zrleTilePixels[ptr++] = colorPalette[0xFF & palette[index]];
                else zrleTilePixels[ptr++] = palette[index];
            }
        }
    }

    private void readZrlePlainRLEPixels(int tw, int th) throws Exception {
        int ptr = 0;
        int end = ptr + tw * th;
        if (zrleTilePixels == null || end > zrleTilePixels.length) zrleTilePixels = new int[end];
        while (ptr < end) {
            int pix = readPixel(zrleInStream);
            int len = 1, b;
            do { b = zrleInStream.readU8(); len += b; } while (b == 255);
            if (len > end - ptr) throw new Exception("ZRLE decoder: assertion failed");
            if (bytesPerPixel == 1) { while (len-- > 0) zrleTilePixels[ptr++] = colorPalette[0xFF & pix]; }
            else { while (len-- > 0) zrleTilePixels[ptr++] = pix; }
        }
    }

    private void readZrlePackedRLEPixels(int tw, int th, int[] palette) throws Exception {
        int ptr = 0;
        int end = ptr + tw * th;
        if (zrleTilePixels == null || end > zrleTilePixels.length) zrleTilePixels = new int[end];
        while (ptr < end) {
            int index = zrleInStream.readU8();
            int len = 1;
            if ((index & 128) != 0) {
                int b;
                do { b = zrleInStream.readU8(); len += b; } while (b == 255);
                if (len > end - ptr) throw new Exception("ZRLE decoder: assertion failed");
            }
            index &= 127;
            int pix = palette[index];
            if (bytesPerPixel == 1) { while (len-- > 0) zrleTilePixels[ptr++] = colorPalette[0xFF & pix]; }
            else { while (len-- > 0) zrleTilePixels[ptr++] = pix; }
        }
    }

    private void handleUpdatedZrleTile(int x, int y, int w, int h) {
        if (!validDraw(x, y, w, h)) return;
        int offsetSrc = 0;
        for (int j = 0; j < h; j++) {
            System.arraycopy(zrleTilePixels, offsetSrc, framePixels, offset(x, y + j), w);
            offsetSrc += w;
        }
    }
}
