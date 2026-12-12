package com.remoteby.app.ui.components

import android.content.Context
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

    @Suppress("DEPRECATION")
    fun requestFocusAndShowKeyboard() {
        val et = editText ?: return
        val imm = et.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        // 必须在 view 完成布局后请求焦点并弹键盘；SHOW_IMPLICIT 在用户手动收起过键盘后会被系统忽略，
        // 因此这里用 SHOW_FORCED 保证每次点击都能稳定唤起输入法。
        et.post {
            et.requestFocus()
            imm?.showSoftInput(et, InputMethodManager.SHOW_FORCED)
        }
    }

    /** 主动收起键盘并清空桥接输入框（离开终端页时调用）。 */
    fun hideKeyboard() {
        val et = editText ?: return
        val imm = et.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(et.windowToken, 0)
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
 * 关键设计（修复"输入一个字后就失效"）：
 * - 让 EditText **真实持有文本**，所有 commit/delete 事件都调用 super 走完输入法状态机，
 *   绝不在提交后清空——否则输入法认为光标处有文本、EditText 却始终为空，第二个字起就停止工作；
 * - 组合期间（setComposingText）只写入 EditText 显示候选，不上屏到终端；
 * - 选字上屏（commitText）把最终文本发给终端，并让 super 用其替换 composing 区；
 * - 不使用 TYPE_TEXT_FLAG_NO_SUGGESTIONS，否则大量国产输入法不显示中文候选栏。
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
        setTextColor(android.graphics.Color.TRANSPARENT)
        isCursorVisible = false
        // 注意：不加 TYPE_TEXT_FLAG_NO_SUGGESTIONS，保证中文输入法候选栏正常显示
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        setTextIsSelectable(false)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.imeOptions = outAttrs.imeOptions or EditorInfo.IME_FLAG_NO_FULLSCREEN
        // mutable=true：允许 super 的 commit/delete 真正修改底层 EditText，维持输入法状态一致
        return object : InputConnectionWrapper(base, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                // 先让文本真实进入 EditText（走完输入法状态机），再把这段"新上屏文本"转发给终端
                val result = super.commitText(text, newCursorPosition)
                if (!text.isNullOrEmpty()) onText?.invoke(text.toString())
                return result
            }

            override fun commitCompletion(completion: CompletionInfo?): Boolean {
                return super.commitCompletion(completion)
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                // 组合中：正常写入 EditText 供输入法显示候选，但不发往终端
                return super.setComposingText(text, newCursorPosition)
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val result = super.deleteSurroundingText(beforeLength, afterLength)
                if (beforeLength > 0) repeat(beforeLength) { onBackspace?.invoke() }
                return result
            }

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                val result = super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                if (beforeLength > 0) repeat(beforeLength) { onBackspace?.invoke() }
                return result
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            // 让 super 真实删除 EditText 里的字符，保持状态一致，再转发终端退格
                            super.sendKeyEvent(event)
                            onBackspace?.invoke()
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            // 回车只映射为终端回车，不写入隐藏输入框
                            onEnter?.invoke()
                            return true
                        }
                        KeyEvent.KEYCODE_TAB,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (onSpecialKey?.invoke(event.keyCode) == true) {
                                return true
                            }
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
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
