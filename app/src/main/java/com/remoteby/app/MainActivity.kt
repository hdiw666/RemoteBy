package com.remoteby.app

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.data.AppSettings
import com.remoteby.app.data.ConnectionRepository
import com.remoteby.app.ui.navigation.AppNavHost
import com.remoteby.app.ui.theme.RemoteByTheme
import com.remoteby.app.util.AppLogger
import com.remoteby.app.util.LocaleManager

class MainActivity : ComponentActivity() {

    private val repository by lazy { ConnectionRepository(applicationContext) }

    /** 在 attachBaseContext 阶段应用应用内语言，使 stringResource 取到正确语言。 */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLogger.init(applicationContext)
        AppLogger.i("MainActivity", "onCreate")
        setContent {
            val settings by repository.settings.collectAsStateWithLifecycle(
                initialValue = AppSettings()
            )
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
