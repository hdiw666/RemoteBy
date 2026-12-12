package com.remoteby.app.vnc

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.remoteby.app.util.AppLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * 附近 VNC 设备发现（移植自 AVNC 的 Discovery）。
 *
 * 通过 Android NSD/mDNS 发现网络上宣告 `_rfb._tcp` 服务的 VNC 服务器。
 * NsdManager 的 API 限制：同一 listener 不能并发请求、同一时刻只能 resolve 一个服务、
 * 且不会自动申请组播锁（部分机型会丢弃组播包）。因此所有回调都跑在单线程 executor 上，
 * 解析任务串行排队，并在发现期间持有 MulticastLock。
 */
object VncDiscovery {

    data class DiscoveredServer(
        val name: String,
        val host: String,
        val port: Int
    )

    private const val TAG = "VncDiscovery"
    private const val SERVICE_TYPE = "_rfb._tcp"

    private val _servers = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    val servers: StateFlow<List<DiscoveredServer>> = _servers.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val impl by lazy { Impl() }

    fun start(context: Context) = impl.start(context)
    fun stop() = impl.stop()

    @Suppress("DEPRECATION")
    private class Impl {
        private var wifiManager: WifiManager? = null
        private var multicastLock: WifiManager.MulticastLock? = null
        private var nsdManager: NsdManager? = null
        private val listener = DiscoveryListener()
        private val executor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "VncDiscovery").apply { isDaemon = true }
        }

        private var started = false
        private var startRequested = false
        private val pendingResolves = mutableMapOf<ResolveListener, NsdServiceInfo>()
        private val resolved = mutableSetOf<DiscoveredServer>()

        private fun execute(action: Runnable) {
            runCatching { executor.execute(action) }
                .onFailure { Log.e(TAG, "Cannot execute action", it) }
        }

        private fun post() {
            _servers.value = resolved.toList()
        }

        fun start(context: Context) = execute {
            if (startRequested || started) return@execute
            val app = context.applicationContext
            wifiManager = wifiManager ?: ContextCompat.getSystemService(app, WifiManager::class.java)
            nsdManager = nsdManager ?: ContextCompat.getSystemService(app, NsdManager::class.java)
            val nm = nsdManager
            if (nm == null) {
                Log.e(TAG, "NsdManager unavailable")
                return@execute
            }
            try {
                nm.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
                startRequested = true
                resolved.clear()
                post()
            } catch (e: Exception) {
                Log.e(TAG, "discoverServices failed", e)
                startRequested = false
            }
        }

        fun stop() = execute {
            if (started) {
                try { nsdManager?.stopServiceDiscovery(listener) } catch (_: Exception) {}
            } else {
                // 尚未真正 started（例如 start 请求中），也要复位状态避免 UI 卡在扫描中
                onStopped()
            }
        }

        fun onStarted() = execute {
            started = true
            startRequested = false
            _isRunning.value = true
            AppLogger.i("发现", "附近设备发现已启动")
            @Suppress("DEPRECATION")
            multicastLock = wifiManager?.createMulticastLock(TAG)?.also {
                runCatching { it.acquire() }
            }
        }

        fun onStopped() = execute {
            started = false
            startRequested = false
            _isRunning.value = false
            runCatching { multicastLock?.release() }
            multicastLock = null
        }

        fun onStartFailed() = execute { startRequested = false }

        fun onServiceFound(info: NsdServiceInfo) = execute {
            val l = ResolveListener()
            pendingResolves[l] = info
            if (pendingResolves.size == 1) kickResolve()
        }

        fun onServiceLost(info: NsdServiceInfo) = execute {
            resolved.removeAll { it.name == info.serviceName }
            post()
        }

        fun onResolved(info: NsdServiceInfo) = execute {
            val host = info.host?.hostAddress
            if (!host.isNullOrBlank()) {
                resolved.add(DiscoveredServer(info.serviceName, host, info.port))
                AppLogger.i("发现", "发现设备 ${info.serviceName} $host:${info.port}")
                post()
            }
        }

        fun onResolveFinished(l: ResolveListener) = execute {
            pendingResolves.remove(l)
            kickResolve()
        }

        private fun kickResolve() {
            val nm = nsdManager ?: return
            pendingResolves.keys.firstOrNull()?.let { l ->
                pendingResolves[l]?.let { nm.resolveService(it, l) }
            }
        }
    }

    private class DiscoveryListener : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String?) = impl.onStarted()
        override fun onDiscoveryStopped(serviceType: String?) = impl.onStopped()
        override fun onServiceFound(serviceInfo: NsdServiceInfo) = impl.onServiceFound(serviceInfo)
        override fun onServiceLost(serviceInfo: NsdServiceInfo) = impl.onServiceLost(serviceInfo)
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
            Log.e(TAG, "start discovery failed [E: $errorCode]")
            AppLogger.w("发现", "启动发现失败 errorCode=$errorCode")
            impl.onStartFailed()
        }
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {
            Log.w(TAG, "stop discovery failed [E: $errorCode]")
            impl.onStopped()
        }
    }

    private class ResolveListener : NsdManager.ResolveListener {
        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
            impl.onResolved(serviceInfo)
            impl.onResolveFinished(this)
        }
        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            Log.e(TAG, "resolve failed [E: $errorCode]")
            impl.onResolveFinished(this)
        }
    }
}
