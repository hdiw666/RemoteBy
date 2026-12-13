package com.remoteby.app.ssh

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle

data class TerminalStyle(
    val fg: Color = Color.Unspecified,
    val bg: Color = Color.Unspecified,
    val bold: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false
)

data class TerminalCell(val char: Char, val style: TerminalStyle)

/**
 * 轻量终端模拟器：解析常见 ANSI/VT100 转义序列，维护字符网格并输出可组合的 AnnotatedString。
 *
 * 支持：
 * - SGR 颜色：基础 8/16 色、256 色、24 位真彩色（38;2 / 48;2）——p10k 依赖真彩色
 * - 反显（SGR 7/27）——p10k 的 powerline 箭头依赖反显实现背景色切换
 * - 粗体、下划线
 * - 光标定位、清屏、光标移动
 * - **增量 UTF-8 解码**：p10k 的 Nerd Font 图标是 3 字节 UTF-8（PUA 区），
 *   必须按完整码点解码，否则会显示成 3 个乱码字符。字节流可能跨多次 feed 分片，
 *   因此解码器是有状态的。
 */
class TerminalEmulator(private var cols: Int = 64, private var rows: Int = 32) {

    private var cells = emptyGrid()
    private var cursorX = 0
    private var cursorY = 0
    private var current = TerminalStyle()

    private val parser = StringBuilder()
    private var escapeState = 0 // 0=普通 1=见到ESC 2=CSI

    // UTF-8 增量解码状态
    private val utf8Buf = ByteArray(4)
    private var utf8Count = 0
    private var utf8Expected = 0

    fun feed(bytes: ByteArray) {
        for (b in bytes) feedByte(b.toInt() and 0xFF)
    }

    fun feed(text: String) = feed(text.toByteArray(Charsets.UTF_8))

    /** 逐字节处理：先做 UTF-8 组码，ASCII 字节仍走转义/控制字符解析。 */
    private fun feedByte(v: Int) {
        if (utf8Expected == 0) {
            when {
                v < 0x80 -> processAscii(v)
                v in 0xC2..0xDF -> { utf8Expected = 2; utf8Buf[0] = v.toByte(); utf8Count = 1 }
                v in 0xE0..0xEF -> { utf8Expected = 3; utf8Buf[0] = v.toByte(); utf8Count = 1 }
                v in 0xF0..0xF4 -> { utf8Expected = 4; utf8Buf[0] = v.toByte(); utf8Count = 1 }
                else -> processAscii(v) // 非法起始字节，按单字节容错处理
            }
        } else {
            if (v in 0x80..0xBF) {
                utf8Buf[utf8Count++] = v.toByte()
                if (utf8Count == utf8Expected) {
                    val decoded = String(utf8Buf, 0, utf8Count, Charsets.UTF_8)
                    utf8Expected = 0
                    utf8Count = 0
                    // 一个码点可能对应 1 个 Char（BMP，Nerd Font 图标在此）或代理对（emoji）
                    for (ch in decoded) putChar(ch)
                }
            } else {
                // 续字节缺失：丢弃已收集部分，重新处理当前字节
                utf8Expected = 0
                utf8Count = 0
                processAscii(v)
            }
        }
    }

    private fun processAscii(b: Int) {
        when (escapeState) {
            0 -> when (b) {
                27 -> { escapeState = 1; parser.clear() }
                13 -> cursorX = 0                                            // CR
                10 -> { cursorX = 0; cursorY = (cursorY + 1).coerceAtMost(rows - 1) } // LF（终端通用换行含回车）
                8 -> cursorX = (cursorX - 1).coerceAtLeast(0)                // BS
                9 -> cursorX = (((cursorX / 8) + 1) * 8).coerceAtMost(cols - 1)
                7 -> Unit                                                    // BEL 忽略
                else -> putChar(b.toChar())
            }

            1 -> {
                if (b == '['.code) {
                    escapeState = 2
                    parser.clear()
                } else {
                    escapeState = 0 // 忽略 ESC 后非 '[' 序列（如 OSC 标题栏）
                }
            }

            2 -> {
                if (b in 0x40..0x7E) {
                    handleCsi(b.toChar(), parser.toString())
                    escapeState = 0
                    parser.clear()
                } else {
                    parser.append(b.toChar())
                }
            }
        }
    }

    private fun putChar(ch: Char) {
        if (cursorX >= cols) {
            cursorX = 0
            cursorY++
        }
        if (cursorY >= rows) {
            scrollUp()
            cursorY = rows - 1
        }
        cells[cursorY][cursorX] = TerminalCell(ch, current)
        cursorX++
    }

    private fun scrollUp() {
        cells = cells.copyOfRange(1, rows) + Array(1) { Array(cols) { TerminalCell(' ', TerminalStyle()) } }
    }

    private fun handleCsi(final: Char, params: String) {
        val nums = if (params.isEmpty()) emptyList()
                   else params.split(';').map { it.toIntOrNull() ?: 0 }
        when (final) {
            'm' -> applySgr(nums)
            'H', 'f' -> {
                cursorY = ((nums.getOrNull(0)?.takeIf { it > 0 } ?: 1) - 1).coerceIn(0, rows - 1)
                cursorX = ((nums.getOrNull(1)?.takeIf { it > 0 } ?: 1) - 1).coerceIn(0, cols - 1)
            }

            'J' -> when (nums.getOrNull(0) ?: 0) {
                0 -> {
                    for (x in cursorX until cols) cells[cursorY][x] = TerminalCell(' ', current)
                    for (y in cursorY + 1 until rows) for (x in 0 until cols) cells[y][x] = TerminalCell(' ', current)
                }

                1 -> {
                    for (y in 0 until cursorY) for (x in 0 until cols) cells[y][x] = TerminalCell(' ', current)
                    for (x in 0..cursorX.coerceAtMost(cols - 1)) cells[cursorY][x] = TerminalCell(' ', current)
                }

                2 -> clear()
            }

            'K' -> for (x in cursorX until cols) cells[cursorY][x] = TerminalCell(' ', current)
            'A' -> cursorY = (cursorY - (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtLeast(0)
            'B' -> cursorY = (cursorY + (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtMost(rows - 1)
            'C' -> cursorX = (cursorX + (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtMost(cols - 1)
            'D' -> cursorX = (cursorX - (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtLeast(0)
        }
    }

    private fun applySgr(nums: List<Int>) {
        if (nums.isEmpty() || nums == listOf(0)) {
            current = TerminalStyle()
            return
        }
        var i = 0
        while (i < nums.size) {
            when (val n = nums[i]) {
                0 -> current = TerminalStyle()
                1 -> current = current.copy(bold = true)
                3 -> Unit // 斜体：SpanStyle 未单独区分，忽略
                4 -> current = current.copy(underline = true)
                7 -> current = current.copy(inverse = true)
                21, 22 -> current = current.copy(bold = false)
                24 -> current = current.copy(underline = false)
                27 -> current = current.copy(inverse = false)
                39 -> current = current.copy(fg = Color.Unspecified)
                49 -> current = current.copy(bg = Color.Unspecified)
                in 30..37 -> current = current.copy(fg = basicColor(n - 30, false))
                in 90..97 -> current = current.copy(fg = basicColor(n - 90, true))
                in 40..47 -> current = current.copy(bg = basicColor(n - 40, false))
                in 100..107 -> current = current.copy(bg = basicColor(n - 100, true))
                38 -> i = handleExtendedColor(nums, i, isForeground = true)
                48 -> i = handleExtendedColor(nums, i, isForeground = false)
            }
            i++
        }
    }

    /** 处理 38/48 扩展颜色：支持 5;n（256 色）与 2;r;g;b（真彩色），返回最后消费的下标。 */
    private fun handleExtendedColor(nums: List<Int>, i: Int, isForeground: Boolean): Int {
        when (nums.getOrNull(i + 1)) {
            5 -> {
                val idx = nums.getOrNull(i + 2) ?: return i
                val c = xtermColor(idx)
                current = if (isForeground) current.copy(fg = c) else current.copy(bg = c)
                return i + 2
            }
            2 -> {
                val r = nums.getOrNull(i + 2) ?: return i
                val g = nums.getOrNull(i + 3) ?: return i
                val b = nums.getOrNull(i + 4) ?: return i
                val c = Color(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
                current = if (isForeground) current.copy(fg = c) else current.copy(bg = c)
                return i + 4
            }
        }
        return i
    }

    private fun basicColor(index: Int, bright: Boolean): Color {
        val normal = intArrayOf(
            0xFF000000.toInt(), 0xFFCD3131.toInt(), 0xFF0DBC79.toInt(), 0xFFE5E510.toInt(),
            0xFF2472C8.toInt(), 0xFFBC3FBC.toInt(), 0xFF11A8CD.toInt(), 0xFFE5E5E5.toInt()
        )
        val brightColors = intArrayOf(
            0xFF666666.toInt(), 0xFFF14C4C.toInt(), 0xFF23D18B.toInt(), 0xFFF5F543.toInt(),
            0xFF3B8EEA.toInt(), 0xFFD670D6.toInt(), 0xFF29B8DB.toInt(), 0xFFFFFFFF.toInt()
        )
        return Color((if (bright) brightColors else normal)[index % 8])
    }

    private fun xtermColor(n: Int): Color {
        if (n < 16) return basicColor(n % 8, n >= 8)
        if (n in 16..231) {
            val v = n - 16
            val r = v / 36
            val g = (v % 36) / 6
            val b = v % 6
            return Color(r * 51, g * 51, b * 51)
        }
        val gray = ((n - 232) * 10 + 8).coerceIn(0, 255)
        return Color(gray, gray, gray)
    }

    fun clear() {
        cells = emptyGrid()
        cursorX = 0
        cursorY = 0
        utf8Expected = 0
        utf8Count = 0
    }

    /**
     * 运行时改变终端网格尺寸（用户调节字号比例时调用），尽量保留已有内容：
     * 逐行按新列数截断/补空格，行数变化则扩容或裁剪。光标夹到新边界内。
     */
    fun resize(newCols: Int, newRows: Int) {
        if (newCols == cols && newRows == rows) return
        val old = cells
        cols = newCols
        rows = newRows
        cells = Array(rows) { y ->
            Array(cols) { x ->
                if (y < old.size && x < old[y].size) old[y][x]
                else TerminalCell(' ', TerminalStyle())
            }
        }
        cursorX = cursorX.coerceIn(0, cols - 1)
        cursorY = cursorY.coerceIn(0, rows - 1)
    }

    private fun emptyGrid(): Array<Array<TerminalCell>> =
        Array(rows) { Array(cols) { TerminalCell(' ', TerminalStyle()) } }

    /** 渲染为每行一个 AnnotatedString，带颜色/背景/粗体/下划线样式，并处理反显。 */
    fun getLines(): List<AnnotatedString> = cells.map { row ->
        buildAnnotatedString {
            row.forEach { cell ->
                val s = cell.style
                val fg = if (s.inverse) s.bg else s.fg
                val bg = if (s.inverse) s.fg else s.bg
                withStyle(
                    SpanStyle(
                        color = fg,
                        background = bg,
                        fontWeight = if (s.bold) FontWeight.Bold else FontWeight.Normal,
                        textDecoration = if (s.underline) TextDecoration.Underline else null
                    )
                ) {
                    append(cell.char)
                }
            }
        }
    }
}
