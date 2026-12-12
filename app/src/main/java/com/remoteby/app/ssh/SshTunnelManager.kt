package com.remoteby.app.ssh

import android.util.Log
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.remoteby.app.data.TunnelConfig
import com.remoteby.app.data.TunnelType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * SSH 隧道管理器：基于已建立的 JSch [Session] 提供三种端口转发。
 * - LOCAL   : setPortForwardingL — 手机本地端口经服务器访问目标
 * - REMOTE  : setPortForwardingR — 服务器端口反向访问手机侧目标
 * - DYNAMIC : 本地 SOCKS5 代理（自建 ServerSocket + direct-tcpip channel）
 *
 * 每个隧道的启停/状态通过 [tunnels] 暴露给 UI。
 */
class SshTunnelManager(private val session: Session) {

    data class TunnelStatus(
        val config: TunnelConfig,
        val active: Boolean,
        val boundPort: Int = 0,   // listenPort 填 0 时由系统分配的实际端口
        val error: String? = null
    )

    private val _tunnels = MutableStateFlow<List<TunnelStatus>>(emptyList())
    val tunnels: StateFlow<List<TunnelStatus>> = _tunnels.asStateFlow()

    /** 动态 SOCKS 代理实例，按 tunnel id 索引 */
    private val socksServers = ConcurrentHashMap<String, Socks5Proxy>()

    /** 批量应用配置（连接成功后调用），已有的先按配置重建 */
    fun apply(configs: List<TunnelConfig>) {
        // 关闭不在新配置里的旧隧道
        val ids = configs.map { it.id }.toSet()
        socksServers.keys.toList().forEach { id -> if (id !in ids) stopDynamic(id) }
        val statuses = configs.map { cfg ->
            if (!cfg.enabled) TunnelStatus(cfg, false)
            else start(cfg)
        }
        _tunnels.value = statuses
    }

    /** 新增或更新一条隧道并立即生效 */
    fun add(config: TunnelConfig): TunnelStatus {
        val status = if (!config.enabled) TunnelStatus(config, false) else start(config)
        _tunnels.value = _tunnels.value.filterNot { it.config.id == config.id } + status
        return status
    }

    /** 移除一条隧道并清理监听 */
    fun remove(id: String) {
        stopDynamic(id)
        _tunnels.value = _tunnels.value.filterNot { it.config.id == id }
    }

    /** 启用/停用一条隧道 */
    fun setEnabled(id: String, enabled: Boolean) {
        val current = _tunnels.value.find { it.config.id == id } ?: return
        val cfg = current.config.copy(enabled = enabled)
        if (!enabled) {
            stopDynamic(id)
            _tunnels.value = _tunnels.value.map {
                if (it.config.id == id) TunnelStatus(cfg, false) else it
            }
        } else {
            add(cfg)
        }
    }

    private fun start(cfg: TunnelConfig): TunnelStatus = try {
        when (cfg.type) {
            TunnelType.LOCAL -> {
                val bound = session.setPortForwardingL("127.0.0.1", cfg.listenPort, cfg.targetHost, cfg.targetPort)
                TunnelStatus(cfg, true, bound)
            }
            TunnelType.REMOTE -> {
                session.setPortForwardingR("127.0.0.1", cfg.listenPort, cfg.targetHost, cfg.targetPort)
                TunnelStatus(cfg, true, cfg.listenPort)
            }
            TunnelType.DYNAMIC -> {
                val proxy = Socks5Proxy(session, cfg.listenPort)
                proxy.start()
                socksServers[cfg.id] = proxy
                TunnelStatus(cfg, true, proxy.boundPort)
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "启动隧道失败 ${cfg.type} ${cfg.listenPort}", e)
        TunnelStatus(cfg, false, error = e.message ?: e.javaClass.simpleName)
    }

    private fun stopDynamic(id: String) {
        socksServers.remove(id)?.stop()
    }

    /** 断开时清理全部（LOCAL/REMOTE 随 session 断开自动释放，这里主要停 SOCKS 监听） */
    fun close() {
        socksServers.values.toList().forEach { it.stop() }
        socksServers.clear()
        _tunnels.value = emptyList()
    }

    /**
     * 轻量 SOCKS5 代理：只实现无认证的 CONNECT 方法。
     * 收到 CONNECT 后通过 JSch 的 direct-tcpip channel 连到目标，双向转发字节。
     */
    private class Socks5Proxy(private val session: Session, private val listenPort: Int) {
        @Volatile var boundPort: Int = 0
            private set
        private val running = AtomicBoolean(false)
        private var server: ServerSocket? = null
        private val clients = ConcurrentHashMap<Socket, Unit>()

        fun start() {
            server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress("127.0.0.1", listenPort))
            }
            boundPort = server!!.localPort
            running.set(true)
            Thread(::acceptLoop, "SSH-SOCKS5-Accept").apply { isDaemon = true; start() }
        }

        private fun acceptLoop() {
            while (running.get()) {
                try {
                    val socket = server?.accept() ?: break
                    clients[socket] = Unit
                    Thread({ handleClient(socket) }, "SSH-SOCKS5-Conn").apply { isDaemon = true; start() }
                } catch (_: IOException) {
                    break
                } catch (_: Exception) {
                }
            }
        }

        private fun handleClient(socket: Socket) {
            try {
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                // 1) 握手：VER(5) NMETHODS METHODS... -> 选 0x00 无认证
                val greeting = ByteArray(262)
                val n = input.read(greeting)
                if (n < 2 || greeting[0].toInt() != 5) return
                output.write(byteArrayOf(0x05, 0x00))
                output.flush()

                // 2) CONNECT 请求：VER CMD RSV ATYP DST.ADDR DST.PORT
                val header = ByteArray(4)
                readFully(input, header) ?: return
                val ver = header[0].toInt() and 0xff
                val cmd = header[1].toInt() and 0xff
                if (ver != 5 || cmd != 1) { // 仅支持 CONNECT
                    output.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                    output.flush(); return
                }
                val (host, port) = when (header[3].toInt() and 0xff) {
                    0x01 -> { // IPv4
                        val ip = ByteArray(4); readFully(input, ip) ?: return
                        val p = ByteArray(2); readFully(input, p) ?: return
                        ipv4ToString(ip) to portOf(p)
                    }
                    0x03 -> { // 域名
                        val lenB = ByteArray(1); readFully(input, lenB) ?: return
                        val len = lenB[0].toInt() and 0xff
                        val hostB = ByteArray(len); readFully(input, hostB) ?: return
                        val p = ByteArray(2); readFully(input, p) ?: return
                        String(hostB, Charsets.UTF_8) to portOf(p)
                    }
                    0x04 -> { // IPv6
                        val ip = ByteArray(16); readFully(input, ip) ?: return
                        val p = ByteArray(2); readFully(input, p) ?: return
                        ipv6ToString(ip) to portOf(p)
                    }
                    else -> return
                }

                // 3) 通过 SSH 建立 direct-tcpip 通道
                val channel = session.openChannel("direct-tcpip") as ChannelDirectTCPIP
                channel.setHost(host)
                channel.setPort(port)
                channel.setOrgIPAddress(socket.inetAddress?.hostAddress ?: "127.0.0.1")
                channel.setOrgPort(socket.port)
                channel.connect(15_000)

                // 4) 回复连接成功（绑定地址 0.0.0.0:0）
                output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                output.flush()

                // 5) 双向转发
                pump(channel.inputStream, output)
                pump(input, channel.outputStream)
                channel.disconnect()
            } catch (e: Exception) {
                Log.d(TAG, "SOCKS5 连接结束: ${e.message}")
            } finally {
                try { socket.close() } catch (_: Exception) {}
                clients.remove(socket)
            }
        }

        /** 双向转发需用两个线程，这里各自 pump 到对端；两端任一关闭即退出 */
        private fun pump(src: InputStream, dst: OutputStream) {
            Thread({
                val buf = ByteArray(8192)
                try {
                    while (running.get()) {
                        val n = src.read(buf)
                        if (n < 0) break
                        if (n > 0) { dst.write(buf, 0, n); dst.flush() }
                    }
                } catch (_: Exception) {
                }
            }, "SSH-SOCKS5-Pump").apply { isDaemon = true; start() }
        }

        fun stop() {
            running.set(false)
            try { server?.close() } catch (_: Exception) {}
            clients.keys.toList().forEach { try { it.close() } catch (_: Exception) {} }
            clients.clear()
        }
    }

    companion object {
        private const val TAG = "SshTunnelManager"

        private fun readFully(input: InputStream, buf: ByteArray): ByteArray? {
            var off = 0
            while (off < buf.size) {
                val n = input.read(buf, off, buf.size - off)
                if (n < 0) return null
                off += n
            }
            return buf
        }

        private fun portOf(b: ByteArray): Int =
            ((b[0].toInt() and 0xff) shl 8) or (b[1].toInt() and 0xff)

        private fun ipv4ToString(ip: ByteArray) =
            ip.joinToString(".") { (it.toInt() and 0xff).toString() }

        private fun ipv6ToString(ip: ByteArray): String {
            val sb = StringBuilder()
            for (i in ip.indices step 2) {
                if (i > 0) sb.append(':')
                sb.append(String.format("%02x%02x", ip[i].toInt() and 0xff, ip[i + 1].toInt() and 0xff))
            }
            return sb.toString()
        }
    }
}
