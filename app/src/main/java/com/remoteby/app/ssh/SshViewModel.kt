package com.remoteby.app.ssh

import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.TunnelConfig
import com.remoteby.app.util.L10n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream

class SshViewModel : ViewModel() {

    companion object {
        /** 兜底默认列数；实际列数由界面按屏幕宽度计算后经 connect 传入，保证 PTY/网格/字号一致。 */
        const val TERM_COLS = 40
        const val TERM_ROWS = 40
    }

    /** 终端网格随连接建立时按屏幕宽度重建；列数与 PTY、渲染字号严格一致，避免长行折行错位。 */
    private var emulator = TerminalEmulator(TERM_COLS, TERM_ROWS)
    /** 终端实际使用的列数，供渲染字号反推（与 emulator 网格同值）。 */
    private val _termCols = MutableStateFlow(TERM_COLS)
    val termCols = _termCols.asStateFlow()
    /** 当前行数，resize 时与列数一起更新。 */
    private var currentRows = TERM_ROWS
    /** 供界面判断行数设置是否已生效，避免重复 resize。 */
    val currentRowsValue: Int get() = currentRows
    /** 终端缓冲区被主线程(connect)与 shell 读取线程共同访问，需加锁保护 */
    private val emulatorLock = Any()
    private var manager: SshManager? = null
    private var sftp: SftpManager? = null

    private val _state = MutableStateFlow(SshState.IDLE)
    val state: StateFlow<SshState> = _state.asStateFlow()

    private val _message = MutableStateFlow("")
    val message: StateFlow<String> = _message.asStateFlow()

    private val _lines = MutableStateFlow<List<AnnotatedString>>(emptyList())
    val lines: StateFlow<List<AnnotatedString>> = _lines.asStateFlow()
    /** 每次终端输出递增，驱动界面滚到最新行。行数达到滚动缓冲上限后 lines.size 不再变化，
     *  仅靠 size 触发会导致新输出不自动滚动，故用独立版本号。 */
    private var _termVersion = MutableStateFlow(0)
    val termVersion: StateFlow<Int> = _termVersion.asStateFlow()

    private val _sftpEntries = MutableStateFlow<List<SftpEntry>>(emptyList())
    val sftpEntries: StateFlow<List<SftpEntry>> = _sftpEntries.asStateFlow()

    private val _currentPath = MutableStateFlow("~")
    val currentPath: StateFlow<String> = _currentPath.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** SSH 诊断日志（环形缓冲，最多 80 条），由高级设置开关控制是否记录 */
    private val _debugLog = MutableStateFlow<List<String>>(emptyList())
    val debugLog: StateFlow<List<String>> = _debugLog.asStateFlow()
    var debugLogEnabled = false
    fun appendLog(msg: String) {
        if (!debugLogEnabled) return
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date())
        _debugLog.value = (_debugLog.value + "$ts $msg").takeLast(80)
    }
    fun clearLog() { _debugLog.value = emptyList() }

    private val _tunnels = MutableStateFlow<List<SshTunnelManager.TunnelStatus>>(emptyList())
    val tunnels: StateFlow<List<SshTunnelManager.TunnelStatus>> = _tunnels.asStateFlow()

    /** 隧道配置变更后的持久化回调（由界面层注入，保存到 ConnectionProfile） */
    var onTunnelsChanged: ((List<TunnelConfig>) -> Unit)? = null
    private var tunnelConfigs: List<TunnelConfig> = emptyList()

    /** 在锁内写入终端缓冲区并发布快照，避免两条线程同时 feed 造成状态错乱。 */
    private fun feedAndPublish(bytes: ByteArray) {
        synchronized(emulatorLock) {
            emulator.feed(bytes)
            _lines.value = emulator.getLines()
            _termVersion.value++
        }
    }

    /**
     * @param cols PTY 列数；与 [emulator] 网格、渲染字号三者使用同一值，是保证比例不折叠的关键。
     */
    fun connect(
        profile: ConnectionProfile,
        cols: Int = TERM_COLS,
        rows: Int = TERM_ROWS,
        timeoutSec: Int = 15,
        keepAliveSec: Int = 30
    ) {
        disconnect()
        synchronized(emulatorLock) {
            _termCols.value = cols
            currentRows = rows
            emulator = TerminalEmulator(cols, rows)
        }
        feedAndPublish("Connecting to ${profile.username}@${profile.host}:${profile.port} ...\r\n".toByteArray(Charsets.UTF_8))

        tunnelConfigs = profile.tunnels
        appendLog("VM.connect: 创建新 SshManager")
        val m = SshManager(profile)
        m.onLog = { msg -> appendLog(msg) }
        manager = m
        viewModelScope.launch { m.state.collect { _state.value = it } }
        viewModelScope.launch { m.message.collect { _message.value = it } }

        m.onConnected = { _ ->
            // 连接建立后应用隧道配置（当前已在 IO 线程）
            val tm = m.tunnelManager
            if (tm != null) {
                tm.apply(tunnelConfigs)
                _tunnels.value = tm.tunnels.value
                viewModelScope.launch { tm.tunnels.collect { _tunnels.value = it } }
            }
        }

        m.onShellData = { bytes -> feedAndPublish(bytes) }
        // 关键修复：JSch 的 connect() 是阻塞网络 I/O，必须放在 IO 线程，
        // 否则运行在 Dispatchers.Main 会抛 NetworkOnMainThreadException 导致连接失败。
        viewModelScope.launch(Dispatchers.IO) {
            m.connect(cols, rows, timeoutSec, keepAliveSec)
        }
    }

    /**
     * 用户实时调节终端字号比例：按新列数重建本地网格（保留内容）并通知远端 PTY 改变窗口大小，
     * 两者同步更新后字号按新列数反推，画面立即匹配，无需断开重连。
     */
    fun resizeTerminal(cols: Int, rows: Int = currentRows) {
        // 列数范围必须与 terminalColumnsFor() 及 TerminalTab 的字号反推保持一致（12..240）。
        // 旧值 20..160 会导致切宽度占比时网格列数与渲染字号假定的列数不符 → 折行错乱/重叠。
        val safeCols = cols.coerceIn(12, 240)
        val safeRows = rows.coerceIn(TerminalEmulator.MIN_ROWS, TerminalEmulator.MAX_ROWS)
        if (safeCols == _termCols.value && safeRows == currentRows) return
        synchronized(emulatorLock) {
            emulator.resize(safeCols, safeRows)
            _termCols.value = safeCols
            currentRows = safeRows
            _lines.value = emulator.getLines()
        }
        appendLog("VM.resizeTerminal: cols=$safeCols rows=$safeRows")
        manager?.resize(safeCols, safeRows)
    }

    // Termux 风格粘滞修饰键：点击后置位，配合下一次手机键盘输入生效
    private var _ctrlActive = MutableStateFlow(false)
    val ctrlActive: StateFlow<Boolean> = _ctrlActive.asStateFlow()
    private var _altActive = MutableStateFlow(false)
    val altActive: StateFlow<Boolean> = _altActive.asStateFlow()

    fun toggleCtrl() {
        _altActive.value = false
        _ctrlActive.value = !_ctrlActive.value
    }

    fun toggleAlt() {
        _ctrlActive.value = false
        _altActive.value = !_altActive.value
    }

    /** 手机软键盘输入：若粘滞修饰键激活，把字符转成对应的控制序列后自动复位。 */
    fun inputWithModifiers(text: String): String {
        if (text.isEmpty()) return text
        val ch = text.last()
        val result = when {
            _ctrlActive.value -> {
                // Ctrl+字母 -> 控制字符；Ctrl+[ -> Esc 等
                when {
                    ch in 'a'..'z' -> (ch.code - 'a'.code + 1).toChar().toString()
                    ch in 'A'..'Z' -> (ch.code - 'A'.code + 1).toChar().toString()
                    ch == '[' -> "\u001b"
                    else -> text
                }
            }
            _altActive.value -> "\u001b$ch" // Alt 前缀 ESC
            else -> text
        }
        if (_ctrlActive.value || _altActive.value) clearModifiers()
        return result
    }

    fun clearModifiers() {
        _ctrlActive.value = false
        _altActive.value = false
    }

    fun sendCommand(command: String) {
        if (command.isEmpty()) return
        manager?.sendInput(command + "\r")
    }

    /** 虚拟键盘逐字符直发（不加回车），用于“输入即发送” */
    fun sendText(text: String) {
        if (text.isEmpty()) return
        appendLog("VM.sendText: manager=${manager != null}")
        if (manager == null) { appendLog("VM.sendText: !! manager 为 null，丢弃"); return }
        manager?.sendInput(text)
    }

    fun sendKey(sequence: String) {
        appendLog("VM.sendKey: manager=${manager != null}")
        if (manager == null) { appendLog("VM.sendKey: !! manager 为 null，丢弃"); return }
        manager?.sendInput(sequence)
        if (_ctrlActive.value || _altActive.value) clearModifiers()
    }

    fun refreshSftp(path: String = _currentPath.value) {
        val session = manager?.getSession()
        if (session == null) {
            _error.value = L10n.pick("请先建立 SSH 连接", "Please establish an SSH connection first")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            _error.value = null
            try {
                val mgr = sftp ?: SftpManager(session).also { it.connect(); sftp = it }
                val actualPath = mgr.expandHome(path)
                val entries = mgr.list(actualPath)
                _sftpEntries.value = entries
                _currentPath.value = actualPath
            } catch (e: Exception) {
                _error.value = L10n.pick("读取目录失败", "Failed to read directory") + ": ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    // ============ SSH 隧道 ============

    /** 新增一条隧道并持久化 */
    fun addTunnel(config: TunnelConfig) {
        tunnelConfigs = tunnelConfigs.filterNot { it.id == config.id } + config
        onTunnelsChanged?.invoke(tunnelConfigs)
        viewModelScope.launch(Dispatchers.IO) {
            val status = manager?.tunnelManager?.add(config)
            if (status != null) _tunnels.value = manager?.tunnelManager?.tunnels?.value ?: emptyList()
        }
    }

    /** 删除一条隧道并持久化 */
    fun removeTunnel(id: String) {
        tunnelConfigs = tunnelConfigs.filterNot { it.id == id }
        onTunnelsChanged?.invoke(tunnelConfigs)
        manager?.tunnelManager?.remove(id)
        _tunnels.value = manager?.tunnelManager?.tunnels?.value ?: emptyList()
    }

    /** 启用/停用一条隧道并持久化 */
    fun setTunnelEnabled(id: String, enabled: Boolean) {
        tunnelConfigs = tunnelConfigs.map { if (it.id == id) it.copy(enabled = enabled) else it }
        onTunnelsChanged?.invoke(tunnelConfigs)
        viewModelScope.launch(Dispatchers.IO) {
            manager?.tunnelManager?.setEnabled(id, enabled)
            _tunnels.value = manager?.tunnelManager?.tunnels?.value ?: emptyList()
        }
    }

    fun navigateUp() {
        val path = _currentPath.value
        if (path == "/" || path == "~") return
        val parent = path.substringBeforeLast('/').ifEmpty { "/" }
        refreshSftp(parent)
    }

    fun download(entry: SftpEntry, target: OutputStream) {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                sftp?.download(entry.path, target)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { _error.value = L10n.pick("下载失败", "Download failed") + ": ${e.message}" }
            } finally {
                try { target.close() } catch (_: Exception) {}
                _busy.value = false
            }
        }
    }

    fun upload(source: InputStream, remoteName: String) {
        val base = _currentPath.value
        val remote = if (base.endsWith("/")) base + remoteName else "$base/$remoteName"
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = true
            try {
                sftp?.upload(source, remote)
                refreshSftp(base)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { _error.value = L10n.pick("上传失败", "Upload failed") + ": ${e.message}" }
            } finally {
                try { source.close() } catch (_: Exception) {}
                _busy.value = false
            }
        }
    }

    fun delete(entry: SftpEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                sftp?.delete(entry.path, entry.isDirectory)
                refreshSftp(_currentPath.value)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { _error.value = L10n.pick("删除失败", "Delete failed") + ": ${e.message}" }
            }
        }
    }

    fun mkdir(name: String) {
        val base = _currentPath.value
        val path = if (base.endsWith("/")) base + name else "$base/$name"
        viewModelScope.launch(Dispatchers.IO) {
            try {
                sftp?.mkdir(path)
                refreshSftp(base)
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { _error.value = L10n.pick("创建目录失败", "Failed to create directory") + ": ${e.message}" }
            }
        }
    }

    fun disconnect() {
        sftp?.disconnect()
        sftp = null
        manager?.disconnect()
        manager = null
        _sftpEntries.value = emptyList()
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}
