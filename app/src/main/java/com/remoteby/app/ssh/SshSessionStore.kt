package com.remoteby.app.ssh

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.remoteby.app.data.ConnectionProfile

/**
 * SSH 多会话标签容器。
 *
 * 一个标签 = 一个独立的 [SshViewModel]（独立的 shell、终端缓冲、SFTP、隧道）。
 * 用普通实例（非 viewModel() 委托），生命周期由本容器显式管理：
 * - 切换标签：不 disconnect，会话在后台保持连接；
 * - 关闭标签：disconnect 该会话并从列表移除；
 * - 离开页面：disconnect 全部。
 */
class SshSessionStore {
    data class Session(
        val id: String = java.util.UUID.randomUUID().toString(),
        val profile: ConnectionProfile,
        val vm: SshViewModel,
        /** 标签栏显示名；同一连接开多个标签时用序号区分。 */
        val displayName: String = profile.name
    )

    val sessions = mutableStateListOf<Session>()
    /** 必须是 Compose 状态：新建/关闭标签后依赖它触发重组，普通变量不会刷新 UI。 */
    var activeId by mutableStateOf<String?>(null)

    /** 首次进入时打开导航带入的连接（同 profile 已存在则复用）。 */
    fun open(profile: ConnectionProfile): Session {
        val existing = sessions.find { it.profile.id == profile.id }
        if (existing != null) {
            activeId = existing.id
            return existing
        }
        return openNew(profile)
    }

    /** 用户点 + 新建标签：始终创建独立会话，不做去重（同一连接可开多个终端）。 */
    fun openNew(profile: ConnectionProfile): Session {
        val sameCount = sessions.count { it.profile.id == profile.id }
        val label = if (sameCount == 0) profile.name else "${profile.name} ${sameCount + 1}"
        val session = Session(profile = profile, vm = SshViewModel(), displayName = label)
        sessions.add(session)
        activeId = session.id
        return session
    }

    fun close(id: String) {
        val idx = sessions.indexOfFirst { it.id == id }
        if (idx < 0) return
        val removed = sessions.removeAt(idx)
        removed.vm.disconnect()
        if (activeId == id) {
            activeId = sessions.getOrNull((idx - 1).coerceAtLeast(0))?.id
                ?: sessions.lastOrNull()?.id
        }
    }

    fun closeAll() {
        sessions.forEach { it.vm.disconnect() }
        sessions.clear()
        activeId = null
    }

    fun get(id: String?): Session? = sessions.find { it.id == id }
}
