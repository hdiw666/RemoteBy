package com.remoteby.app.ui.components

import com.remoteby.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.remoteby.app.util.AppLogger

/** 会话内日志浮层：只显示指定功能标签的最近日志。 */
@Composable
fun SessionLogOverlay(
    enabled: Boolean,
    tagPrefix: String,
    modifier: Modifier = Modifier
) {
    if (!enabled) return
    val logs by AppLogger.logs.collectAsStateWithLifecycle()
    val lines = remember(logs, tagPrefix) {
        logs.filter { it.contains("[$tagPrefix") }.takeLast(7)
    }
    if (lines.isEmpty()) return

    Box(
        modifier = modifier
            .fillMaxWidth(0.86f)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f), RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Column {
            Text(
                stringResource(R.string.log_overlay_title, tagPrefix),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            lines.forEach { line ->
                Text(
                    line,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
