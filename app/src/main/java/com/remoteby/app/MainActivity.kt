package com.remoteby.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.input.PhysicalInputManager
import com.remoteby.app.mcp.McpForegroundService
import com.remoteby.app.mcp.McpRuntime
import com.remoteby.app.ui.navigation.AppNavHost
import com.remoteby.app.ui.theme.RemoteByTheme
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.LocaleManager

class MainActivity : ComponentActivity() {

    private val repository by lazy { ConnectionRepository(applicationContext) }

    /** Android 13+ 通知权限：MCP 前台服务需要常驻通知。 */
    private val requestNotifPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* 权限结果不影响服务启动，仅决定通知是否可见 */ }

    /** 在 attachBaseContext 阶段应用应用内语言，使 stringResource 取到正确语言。 */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.wrap(newBase))
    }

    /**
     * 实体键盘/手柄按键拦截。PhysicalInputManager 只在串流注册 sink 且开关打开时才消费，
     * 其余情况返回 false，完全不影响系统导航与输入法。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (PhysicalInputManager.onKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** 手柄摇杆/扳机是 MotionEvent，需单独拦截（ACTION_MOVE + SOURCE_JOYSTICK）。 */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (PhysicalInputManager.onGenericMotionEvent(event)) return true
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        AppLogger.i("MainActivity", "onCreate")
        McpRuntime.init(applicationContext)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            val settings by repository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings()
            )
            // 把实体输入开关同步给路由层；仅串流页注册 sink 后才会真正转发
            LaunchedEffect(settings.physicalKeyboard, settings.physicalGamepad) {
                PhysicalInputManager.keyboardEnabled = settings.physicalKeyboard
                PhysicalInputManager.gamepadEnabled = settings.physicalGamepad
            }
            // SSH MCP 服务：按持久化开关/端口/令牌同步前台服务；配置变更自动重启以生效
            LaunchedEffect(settings.mcpEnabled, settings.mcpPort, settings.mcpToken) {
                McpRuntime.commandTimeoutSec = settings.sshTimeoutSec
                McpRuntime.keepAliveSec = settings.sshKeepAliveSec
                if (settings.mcpEnabled && settings.mcpToken.isNotBlank()) {
                    McpForegroundService.start(
                        this@MainActivity, settings.mcpPort, settings.mcpToken
                    )
                } else if (!settings.mcpEnabled) {
                    McpForegroundService.stop(this@MainActivity)
                }
            }
            val darkTheme = settings.darkMode ?: isSystemInDarkTheme()
            RemoteByTheme(
                darkTheme = darkTheme,
                dynamicColor = settings.dynamicColor,
                manualTheme = settings.manualTheme,
                themeStyle = settings.themeStyle
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    AppNavHost(repository = repository)
                }
            }
        }
    }
}
