package com.remoteby.app.ui.components

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.CompletionInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 输入法桥接控制器：用于在用户点击终端/画面时，主动把焦点交给隐藏输入框并弹出系统键盘。
 */
class ImeBridgeController internal constructor() {
    internal var editText: ImeEditText? = null

    fun requestFocusAndShowKeyboard() {
        val et = editText ?: return
        et.requestFocus()
        val imm = et.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT)
    }
}

@Composable
fun rememberImeBridgeController(): ImeBridgeController = remember { ImeBridgeController() }

/**
 * 原生的透明 EditText，通过自定义 InputConnection 精确拦截输入法事件。
 *
 * 相比 Compose 的 BasicTextField，原生 EditText 对国产输入法（九宫格、搜狗、百度等）
 * 的组合输入、候选栏定位、上屏回调兼容性好得多——这正是"打不出字没反应"的根因所在。
 *
 * - 中文拼音组合期间（setComposingText）：只让输入法正常显示候选，不上屏到终端；
 * - 选字上屏（commitText）：把最终文本发给终端，并清空输入框，避免拼音字母误发；
 * - 退格（deleteSurroundingText / KEYCODE_DEL）：映射为终端退格；
 * - 回车（KEYCODE_ENTER / 动作键）：映射为终端回车；
 * - 方向键/Tab：交给上层处理（用于历史命令等）。
 */
class ImeEditText(context: Context) : EditText(context) {
    var onText: ((String) -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
    var onEnter: (() -> Unit)? = null
    var onSpecialKey: ((Int) -> Boolean)? = null

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        background = null
        setTextColor(Color.TRANSPARENT)
        isCursorVisible = false
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        setTextIsSelectable(false)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN
        return object : InputConnectionWrapper(base, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) onText?.invoke(text.toString())
                clearQuietly()
                return true
            }

            override fun commitCompletion(completion: CompletionInfo?): Boolean {
                clearQuietly()
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                // 组合中：让输入法正常显示候选（写入输入框），但不发往终端。
                return super.setComposingText(text, newCursorPosition)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) repeat(beforeLength) { onBackspace?.invoke() }
                clearQuietly()
                return true
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                if (beforeLength > 0) repeat(beforeLength) { onBackspace?.invoke() }
                clearQuietly()
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            onBackspace?.invoke(); clearQuietly(); return true
                        }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            onEnter?.invoke(); clearQuietly(); return true
                        }
                        KeyEvent.KEYCODE_TAB,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (onSpecialKey?.invoke(event.keyCode) == true) {
                                clearQuietly(); return true
                            }
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }

    private fun clearQuietly() {
        val e: Editable? = text
        if (e != null && e.isNotEmpty()) e.clear()
    }
}

/**
 * Compose 中嵌入的输入法桥接输入框。视觉上完全隐藏（1dp、透明），但作为原生 EditText
 * 能可靠接收系统输入法事件。回调通过 update 每次重组刷新，避免捕获过期状态。
 */
@Composable
fun ImeBridge(
    controller: ImeBridgeController,
    onText: (String) -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onSpecialKey: ((Int) -> Boolean)? = null,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            ImeEditText(ctx).apply {
                controller.editText = this
            }
        },
        update = { et ->
            et.onText = onText
            et.onBackspace = onBackspace
            et.onEnter = onEnter
            et.onSpecialKey = onSpecialKey
        },
        modifier = modifier.size(1.dp)
    )
}
