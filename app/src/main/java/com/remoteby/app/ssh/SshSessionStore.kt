package com.remoteby.app.ssh

import androidx.compose.runtime.mutableStateListOf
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
        val vm: SshViewModel
    )

    val sessions = mutableStateListOf<Session>()
    var activeId: String? = null

    /** 新建会话（若该 profile 已有会话则直接切到它，避免重复连接）。 */
    fun open(profile: ConnectionProfile): Session {
        val existing = sessions.find { it.profile.id == profile.id }
        if (existing != null) {
            activeId = existing.id
            return existing
        }
        val session = Session(profile = profile, vm = SshViewModel())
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
