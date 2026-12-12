package com.remoteby.app.vnc.rfb;

/**
 * 帧数据来源。
 *
 * 引擎只负责写入 {@link #getFramePixels()} 返回的 int[] ARGB 像素缓冲，
 * 绘制线程读取该缓冲并自行 setPixels 到「独占」的 Bitmap。
 * 这样 Bitmap 永远只被绘制线程一个线程访问，彻底消除
 * 「引擎 setPixels 与绘制线程 drawBitmap 并发访问同一 Bitmap」导致的
 * native 层 SIGSEGV（Java catch 不到、进程直接崩溃）。
 */
public interface FrameSource {
    /** 当前帧缓冲（ARGB int[]），可能为 null；仅读，不要长期持有。 */
    int[] getFramePixels();
    /** 单调递增的帧序号，绘制线程据此判断是否有新帧。 */
    int getFrameSeq();
    int getFrameWidth();
    int getFrameHeight();
}
