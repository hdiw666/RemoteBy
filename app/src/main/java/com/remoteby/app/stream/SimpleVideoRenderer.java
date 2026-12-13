package com.remoteby.app.stream;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.view.Surface;

import com.limelight.LimeLog;
import com.limelight.nvstream.av.video.VideoDecoderRenderer;
import com.limelight.nvstream.jni.MoonBridge;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 精简版 Moonlight 视频渲染器。
 *
 * 原生层通过 VideoDecoderRenderer 回调把 Annex B 格式的 H264/HEVC NALU 送进来，
 * 我们直接交给 MediaCodec 硬解并渲染到 Surface。相比官方完整实现，去掉了
 * jcodec 的 SPS patch、性能叠加层、codec 恢复等高级特性，保留核心解码链路。
 */
public class SimpleVideoRenderer extends VideoDecoderRenderer {

    private static final String TAG = "RB-Video";

    /** Compose 层提供当前渲染 Surface。 */
    public interface SurfaceProvider {
        Surface getSurface();
    }

    private final SurfaceProvider surfaceProvider;

    private MediaCodec codec;
    private int videoFormat;
    private int width;
    private int height;
    private int refreshRate;
    private String mimeType;

    private final AtomicBoolean stopping = new AtomicBoolean(true);
    private Thread outputThread;

    /** 画面缩放模式：fit / fill / stretch / original（fit/fill 通过 MediaCodec 缩放模式实现） */
    private volatile String scaleMode = "fit";

    public SimpleVideoRenderer(SurfaceProvider surfaceProvider) {
        this.surfaceProvider = surfaceProvider;
    }

    public void setScaleMode(String mode) {
        if (mode != null) this.scaleMode = mode;
    }

    /** 按当前模式设置解码器视频缩放方式；在 configure 之后调用。 */
    private void applyVideoScalingMode() {
        try {
            int m = "fill".equals(scaleMode)
                    ? MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                    : MediaCodec.VIDEO_SCALING_MODE_SCALE_TO_FIT;
            codec.setVideoScalingMode(m);
        } catch (Throwable t) {
            LimeLog.warning(TAG + " setVideoScalingMode failed: " + t);
        }
    }

    @Override
    public int setup(int format, int width, int height, int redrawRate) {
        this.videoFormat = format;
        this.width = width;
        this.height = height;
        this.refreshRate = redrawRate > 0 ? redrawRate : 60;

        if ((format & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
            mimeType = "video/avc";
        } else if ((format & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
            mimeType = "video/hevc";
        } else if ((format & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
            mimeType = "video/av01";
        } else {
            mimeType = "video/avc";
        }

        LimeLog.info(TAG + " setup format=" + format + " " + width + "x" + height +
                " fps=" + refreshRate + " mime=" + mimeType);

        try {
            codec = MediaCodec.createDecoderByType(mimeType);
            // 解码器在 start() 中按 Surface 就绪情况配置；此处仅记录格式
            return MoonBridge.DR_OK;
        } catch (Throwable t) {
            LimeLog.severe(TAG + " setup failed: " + t);
            codec = null;
            return -1;
        }
    }

    @Override
    public void start() {
        if (codec == null) return;
        stopping.set(false);
        try {
            Surface surface = surfaceProvider.getSurface();
            if (surface == null || !surface.isValid()) {
                LimeLog.warning(TAG + " surface not ready at start()");
            }
            // configure 时若 surface 尚未就绪，延迟到首帧再配置
            if (surface != null && surface.isValid()) {
                MediaFormat mf = MediaFormat.createVideoFormat(mimeType, width, height);
                mf.setInteger(MediaFormat.KEY_FRAME_RATE, refreshRate);
                codec.configure(mf, surface, null, 0);
                codec.start();
                applyVideoScalingMode();
                startOutputThread();
            }
        } catch (Throwable t) {
            LimeLog.severe(TAG + " start failed: " + t);
        }
    }

    private void ensureConfigured() {
        if (codec == null || configured) return;
        Surface surface = surfaceProvider.getSurface();
        if (surface == null || !surface.isValid()) return;
        try {
            MediaFormat mf = MediaFormat.createVideoFormat(mimeType, width, height);
            mf.setInteger(MediaFormat.KEY_FRAME_RATE, refreshRate);
            codec.configure(mf, surface, null, 0);
            codec.start();
            applyVideoScalingMode();
            configured = true;
            startOutputThread();
            LimeLog.info(TAG + " decoder configured on first frame");
        } catch (Throwable t) {
            LimeLog.severe(TAG + " configure failed: " + t);
        }
    }

    private volatile boolean configured = false;

    private void startOutputThread() {
        if (outputThread != null) return;
        outputThread = new Thread(() -> {
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!stopping.get() && codec != null) {
                try {
                    int outIndex = codec.dequeueOutputBuffer(info, 100_000); // 100ms
                    if (outIndex >= 0) {
                        // 直接渲染到 Surface，zero-copy
                        codec.releaseOutputBuffer(outIndex, true);
                    } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        LimeLog.info(TAG + " output format: " + codec.getOutputFormat());
                    }
                } catch (Throwable t) {
                    if (!stopping.get()) {
                        LimeLog.warning(TAG + " output loop: " + t);
                    }
                    break;
                }
            }
        }, "RB-Video-Output");
        outputThread.setDaemon(true);
        outputThread.start();
    }

    @Override
    public int submitDecodeUnit(byte[] data, int length, int decodeUnitType,
                                int frameNumber, int frameType, char hostLatency,
                                long receiveTimeUs, long enqueueTimeUs) {
        if (stopping.get() || codec == null) return MoonBridge.DR_OK;
        ensureConfigured();
        if (!configured) return MoonBridge.DR_NEED_IDR;

        // CSD（SPS/PPS/VPS）和帧数据都是完整 Annex B NALU，直接喂给解码器。
        // 按 AOSP 建议，CSD 需在 IDR 帧数据之前提交，这里来自 native 的顺序已保证。
        long deadline = System.nanoTime() + 500_000_000L; // 500ms 超时
        while (!stopping.get() && System.nanoTime() < deadline) {
            int inIndex;
            try {
                inIndex = codec.dequeueInputBuffer(100_000);
            } catch (Throwable t) {
                return MoonBridge.DR_OK;
            }
            if (inIndex >= 0) {
                try {
                    ByteBuffer buf = codec.getInputBuffer(inIndex);
                    if (buf == null) continue;
                    buf.clear();
                    buf.put(data, 0, length);
                    codec.queueInputBuffer(inIndex, 0, length, receiveTimeUs, 0);
                } catch (Throwable t) {
                    LimeLog.warning(TAG + " queue input: " + t);
                }
                return MoonBridge.DR_OK;
            } else if (inIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                continue;
            }
        }
        return MoonBridge.DR_OK;
    }

    @Override
    public void stop() {
        stopping.set(true);
    }

    @Override
    public void cleanup() {
        stopping.set(true);
        if (outputThread != null) {
            try { outputThread.join(500); } catch (InterruptedException ignored) {}
            outputThread = null;
        }
        if (codec != null) {
            try {
                codec.stop();
                codec.release();
            } catch (Throwable ignored) {}
            codec = null;
        }
        configured = false;
    }

    @Override
    public int getCapabilities() {
        // 由 Java 层用独立线程直接提交，声明 DIRECT_SUBMIT 让 native 不额外开线程
        return MoonBridge.CAPABILITY_DIRECT_SUBMIT;
    }

    @Override
    public void setHdrMode(boolean enabled, byte[] hdrMetadata) {
        // 精简版不支持 HDR10，保持 SDR
        LimeLog.info(TAG + " HDR mode requested=" + enabled + " (ignored in lite renderer)");
    }
}
