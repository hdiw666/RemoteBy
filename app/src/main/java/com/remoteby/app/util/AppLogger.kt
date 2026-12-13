package com.remoteby.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 全局日志系统：所有功能统一埋点，内存环形缓冲 + 落盘文件，支持查看与导出。
 *
 * - 内存：最近 [MAX_MEMORY] 条，供 UI 实时显示；
 * - 文件：应用私有目录 files/logs/remoteby-yyyyMMdd.log，追加写入，最多保留 3 天；
 * - 写入在单后台线程串行执行，不阻塞主线程（指针滑动等高频路径也可安全记录）。
 */
object AppLogger {
    private const val MAX_MEMORY = 1200
    private const val TAG = "AppLogger"

    private var appCtx: Context? = null
    private val memory = ArrayDeque<String>()
    private val lock = Any()
    private val writer = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AppLogger-Writer").apply { isDaemon = true }
    }
    @Volatile private var currentFile: File? = null
    @Volatile private var currentDay = ""

    // 发布节流：UI 只需看到“接近实时”的日志，无需每写一条就复制整个环形缓冲并触发重组。
    // 写入线程串行调用，节流窗口内多次写入只在窗口边界发布一次快照，显著降低高频输入时的开销。
    @Volatile private var lastPublishMs = 0L
    private const val PUBLISH_INTERVAL_MS = 100L

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val tsFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.getDefault())
    private val dayFormat = SimpleDateFormat("yyyyMMdd", Locale.getDefault())

    /** 在 Application/Activity 早期调用一次 */
    fun init(ctx: Context) {
        if (appCtx != null) return
        appCtx = ctx.applicationContext
        refreshFile()
        i(TAG, "==== 会话启动 ==== version=1.5.1 ====")
        pruneOldLogs()
    }

    private fun refreshFile() {
        val ctx = appCtx ?: return
        // dayFormat 同样非线程安全，纳入锁内格式化。
        val day = synchronized(lock) { dayFormat.format(Date()) }
        if (day == currentDay && currentFile != null) return
        currentDay = day
        val dir = File(ctx.filesDir, "logs").apply { mkdirs() }
        currentFile = File(dir, "remoteby-$day.log")
    }

    private fun pruneOldLogs() {
        val ctx = appCtx ?: return
        val dir = File(ctx.filesDir, "logs")
        val cutoff = System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("remoteby-") && f.lastModified() < cutoff) {
                runCatching { f.delete() }
            }
        }
    }

    fun v(tag: String, msg: String) = raw("V", tag, msg)
    fun d(tag: String, msg: String) = raw("D", tag, msg)
    fun i(tag: String, msg: String) = raw("I", tag, msg)
    fun w(tag: String, msg: String) = raw("W", tag, msg)
    fun e(tag: String, msg: String, th: Throwable? = null) {
        raw("E", tag, msg + (th?.let { " | ${it.javaClass.simpleName}: ${it.message}" } ?: ""))
    }

    private fun raw(level: String, tag: String, msg: String) {
        // SimpleDateFormat 非线程安全，必须在锁内格式化（GL/SSH/网络等线程都会调用）。
        val line = synchronized(lock) {
            val formatted = "[${tsFormat.format(Date())}] [$level] [$tag] $msg"
            memory.addLast(formatted)
            while (memory.size > MAX_MEMORY) memory.removeFirst()
            formatted
        }
        // 节流发布快照：避免高频路径每条日志都 toList() 复制 + 触发 UI 重组。
        val now = System.currentTimeMillis()
        if (now - lastPublishMs >= PUBLISH_INTERVAL_MS) {
            lastPublishMs = now
            _logs.value = synchronized(lock) { memory.toList() }
        }
        refreshFile()
        val target = currentFile
        if (target != null && appCtx != null) {
            writer.execute {
                runCatching { target.appendText(line + "\n") }
            }
        }
    }

    /** 供 UI 显示的内存文本 */
    fun getMemoryText(): String = synchronized(lock) { memory.joinToString("\n") }

    /** 导出：所有日志在 raw() 时已实时落盘，这里等待写线程排空后直接分享文件 */
    fun exportUri(ctx: Context): Uri? {
        // 等待写线程把已提交的写入全部完成，保证导出内容最新
        runCatching { writer.submit {}.get() }
        val f = currentFile ?: return null
        if (!f.exists()) return null
        return runCatching {
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
        }.getOrNull()
    }

    /** 构造系统分享 Intent */
    fun buildShareIntent(ctx: Context): Intent? {
        val uri = exportUri(ctx) ?: return null
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, L10n.pick("RemoteBy 日志 ${currentDay}", "RemoteBy log ${currentDay}"))
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** 清空日志（内存 + 当前文件） */
    fun clear() {
        synchronized(lock) {
            memory.clear()
            _logs.value = emptyList()
        }
        val f = currentFile
        writer.execute { runCatching { f?.writeText("") } }
        i(TAG, "日志已清空")
    }

    /** 日志文件大小（字节） */
    fun fileSize(): Long = currentFile?.length() ?: 0L
}
