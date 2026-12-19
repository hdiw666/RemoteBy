package com.remoteby.app.mcp

import android.content.Context
import com.remoteby.app.data.ConnectionProfile
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * MCP 服务的全局运行时（进程单例）。持有会话池、HTTP 服务与运行状态，
 * 供前台服务和设置页共享。
 */
object McpRuntime {

    const val DEFAULT_PORT = 8080
    const val SERVER_VERSION = "1.5.5fix1"
    /** 单条命令默认超时与服务 keepalive，来自 AppSettings 由外部注入。 */
    @Volatile var commandTimeoutSec: Int = 30
    @Volatile var keepAliveSec: Int = 30

    private var appContext: Context? = null
    private var repository: ConnectionRepository? = null
    private val pool = McpSessionPool()
    private var server: McpHttpServer? = null

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _port = MutableStateFlow(DEFAULT_PORT)
    val port: StateFlow<Int> = _port.asStateFlow()

    private val _token = MutableStateFlow("")
    val token: StateFlow<String> = _token.asStateFlow()

    /** 请求计数（用于设置页显示活动情况）。 */
    private val _requestCount = MutableStateFlow(0)
    val requestCount: StateFlow<Int> = _requestCount.asStateFlow()

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
            repository = ConnectionRepository(appContext!!)
        }
    }

    fun sessionInfos() = pool.list()

    /** 读取已保存的 SSH 配置快照（同步读取，仅在工具调用线程使用）。 */
    private fun profilesProvider(): () -> List<ConnectionProfile> = {
        val repo = repository
        if (repo == null) emptyList()
        else runBlocking { repo.connections.first() }
    }

    fun start(port: Int, token: String) {
        initRequiresContext()
        stop()
        _port.value = port
        _token.value = token
        val tools = McpTools(pool, profilesProvider(), commandTimeoutSec, keepAliveSec)
        val srv = McpHttpServer(
            port = port,
            token = token,
            tools = tools,
            serverVersion = SERVER_VERSION,
            onRequest = { _requestCount.value++ }
        )
        server = srv
        srv.start()
        _running.value = srv.isRunning()
        AppLogger.i("MCP", "start: port=$port running=${srv.isRunning()}")
    }

    fun stop() {
        server?.stop()
        server = null
        pool.disconnectAll()
        _running.value = false
    }

    fun disconnectAllSessions() = pool.disconnectAll()

    private fun initRequiresContext() {
        if (appContext == null) {
            AppLogger.w("MCP", "McpRuntime 未初始化 context，使用默认配置")
        }
    }
}
