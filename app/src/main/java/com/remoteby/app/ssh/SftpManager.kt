package com.remoteby.app.ssh

import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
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
        val ch = session.openChannel("sftp") as ChannelSftp
        ch.connect(10_000)
        channel = ch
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
        val ch = channel ?: return
        val input: InputStream = ch.get(remotePath)
        input.use { it.copyTo(target) }
    }

    fun upload(source: InputStream, remotePath: String) {
        val ch = channel ?: return
        source.use { ch.put(it, remotePath) }
    }

    fun mkdir(path: String) {
        channel?.mkdir(path)
    }

    fun delete(path: String, isDirectory: Boolean) {
        val ch = channel ?: return
        if (isDirectory) ch.rmdir(path) else ch.rm(path)
    }

    fun rename(from: String, to: String) {
        channel?.rename(from, to)
    }

    fun disconnect() {
        try {
            channel?.disconnect()
        } catch (_: Exception) {
        }
        channel = null
    }
}
