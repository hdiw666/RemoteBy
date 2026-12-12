package com.remoteby.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.remoteby.app.util.AppLogger
import java.io.InputStream
import java.io.OutputStream

data class SftpEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long
)

/** SFTP 文件操作封装。所有方法均为同步调用，应在 IO 线程执行。 */
class SftpManager(private val session: Session) {

    private var channel: ChannelSftp? = null

    fun connect() {
        try {
            val ch = session.openChannel("sftp") as ChannelSftp
            ch.connect(10_000)
            channel = ch
            AppLogger.i("SFTP", "SFTP 通道已连接")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "SFTP 连接失败", e)
        }
    }

    /** SFTP 会话的真实起始目录（JSch 不展开 "~"，须用 pwd() 获取）。 */
    fun home(): String = try {
        channel?.pwd()?.takeIf { it.isNotBlank() } ?: "/"
    } catch (_: Exception) {
        "/"
    }

    /** 将用户路径中的前导 ~ 展开为真实 home 目录。 */
    fun expandHome(path: String): String {
        if (path != "~" && !path.startsWith("~/")) return path
        val h = home().trimEnd('/')
        return when (path) {
            "~" -> h.ifEmpty { "/" }
            else -> h + path.removePrefix("~")
        }
    }

    fun list(path: String): List<SftpEntry> {
        val ch = channel ?: return emptyList()
        val result = mutableListOf<SftpEntry>()
        val vector = ch.ls(path) as? java.util.Vector<*> ?: return emptyList()
        for (item in vector) {
            val ls = item as? ChannelSftp.LsEntry ?: continue
            if (ls.filename == "." || ls.filename == "..") continue
            val attrs = ls.attrs
            val full = if (path.endsWith("/")) path + ls.filename else "$path/${ls.filename}"
            result += SftpEntry(
                name = ls.filename,
                path = full,
                isDirectory = attrs.isDir,
                size = attrs.size,
                modified = attrs.getMTime().toLong() * 1000L
            )
        }
        return result.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }

    fun download(remotePath: String, target: OutputStream) {
        val ch = channel ?: run { AppLogger.w("SFTP", "下载失败：通道未连接 $remotePath"); return }
        try {
            val input: InputStream = ch.get(remotePath)
            var bytes = 0L
            input.use { bytes = it.copyTo(target) }
            AppLogger.i("SFTP", "下载完成 $remotePath ($bytes 字节)")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "下载失败 $remotePath", e)
        }
    }

    fun upload(source: InputStream, remotePath: String) {
        val ch = channel ?: run { AppLogger.w("SFTP", "上传失败：通道未连接 $remotePath"); return }
        try {
            source.use { ch.put(it, remotePath) }
            AppLogger.i("SFTP", "上传完成 $remotePath")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "上传失败 $remotePath", e)
        }
    }

    fun mkdir(path: String) {
        try {
            channel?.mkdir(path)
            AppLogger.i("SFTP", "创建目录 $path")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "创建目录失败 $path", e)
        }
    }

    fun delete(path: String, isDirectory: Boolean) {
        val ch = channel ?: run { AppLogger.w("SFTP", "删除失败：通道未连接 $path"); return }
        try {
            if (isDirectory) ch.rmdir(path) else ch.rm(path)
            AppLogger.i("SFTP", "删除${if (isDirectory) "目录" else "文件"} $path")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "删除失败 $path", e)
        }
    }

    fun rename(from: String, to: String) {
        try {
            channel?.rename(from, to)
            AppLogger.i("SFTP", "重命名 $from -> $to")
        } catch (e: Exception) {
            AppLogger.e("SFTP", "重命名失败 $from -> $to", e)
        }
    }

    fun disconnect() {
        try {
            channel?.disconnect()
        } catch (_: Exception) {
        }
        channel = null
    }
}
