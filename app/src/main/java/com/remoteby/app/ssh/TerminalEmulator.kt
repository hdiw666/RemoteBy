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
 * - **滚动缓冲区**：可见 rows 之外保留 [SCROLLBACK] 行历史。fastfetch / neofetch 一次输出
 *   常超过一屏（logo + 多行信息），没有缓冲区时顶部会被 scrollUp 永久丢弃，表现为「显示不全」。
 *   现在超出一屏的内容进入历史，界面用 LazyColumn 可上滚查看，并自动停在最新输出。
 * - **OSC/DCS 序列吞掉**：fastfetch 大量用 OSC 8 超链接、OSC 0/2 标题，若把负载当普通字符
 *   会显示成 `8;https://...` 乱码。现按 BEL / ST(ESC \) 正确吞掉整段。
 * - **增量 UTF-8 解码**：p10k / Nerd Font 图标是 3 字节 UTF-8（PUA 区），按完整码点解码，
 *   字节流可跨多次 feed 分片，解码器有状态。
 */
class TerminalEmulator(private var cols: Int = 64, private var rows: Int = 32) {

    companion object {
        const val SCROLLBACK = 500
        const val MIN_ROWS = 20
        const val MAX_ROWS = 200
    }

    /** 缓冲区总行数 = 可见行数 + 历史行。cursorY 为缓冲区绝对行号，可见窗口恒为最底部 rows 行。 */
    private val bufferRows: Int get() = rows + SCROLLBACK
    /** 可见窗口在缓冲区中的首行下标。 */
    private val viewTop: Int get() = SCROLLBACK

    private var cells = emptyGrid()
    private var cursorX = 0
    private var cursorY = 0
    private var current = TerminalStyle()

    private val parser = StringBuilder()
    private var escapeState = 0 // 0=普通 1=见到ESC 2=CSI 3=OSC/DCS 字符串 4=字符串内见到 ESC 等待 ST 5=字符集选择(ESC ( X)吞掉下一字节

    // UTF-8 增量解码状态
    private val utf8Buf = ByteArray(4)
    private var utf8Count = 0
    private var utf8Expected = 0

    init {
        cursorY = viewTop
    }

    fun feed(bytes: ByteArray) {
        for (b in bytes) feedByte(b.toInt() and 0xFF)
    }

    fun feed(text: String) = feed(text.toByteArray(Charsets.UTF_8))

    /** 逐字节处理：先做 UTF-8 组码，ASCII 字节走转义/控制字符解析。 */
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
                13 -> cursorX = 0                                              // CR
                // LF（终端换行含回车）：到缓冲区底部时必须上滚一行，否则光标卡死在最后一行，
                // 后续所有输出覆盖同一行——这正是 fastfetch/多行命令「显示不全/错乱」的根因。
                10 -> {
                    cursorX = 0
                    if (cursorY >= bufferRows - 1) {
                        scrollUp()
                        cursorY = bufferRows - 1
                    } else {
                        cursorY++
                    }
                }
                8 -> cursorX = (cursorX - 1).coerceAtLeast(0)                  // BS
                9 -> cursorX = (((cursorX / 8) + 1) * 8).coerceAtMost(cols - 1) // TAB
                7 -> Unit                                                      // BEL 忽略
                else -> putChar(b.toChar())
            }

            1 -> when (b) {
                '['.code -> { escapeState = 2; parser.clear() }               // CSI
                ']'.code, 'P'.code, 'X'.code, '^'.code, '_'.code -> {
                    // OSC / DCS / SOS / PM / APC：整段吞掉，直到 BEL 或 ST(ESC \)
                    escapeState = 3; parser.clear()
                }
                // 字符集选择 ESC ( X / ESC ) X / ESC * X / ESC + X：吞掉紧跟的 1 个字节，
                // 否则该字节（如 ESC(B 的 'B'）会被当普通字符显示成乱码。
                '('.code, ')'.code, '*'.code, '+'.code, '-'.code, '.'.code, '/'.code -> {
                    escapeState = 5
                }
                else -> escapeState = 0 // 其它 ESC 序列（如 ESC c/7/8）忽略其参数字节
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

            3 -> { // 字符串序列负载：全部丢弃，仅识别 BEL 与 ESC
                if (b == 7) escapeState = 0            // BEL 终止
                else if (b == 27) escapeState = 4      // 可能是 ST 的 ESC \
                // 其余字符一律不显示
            }

            4 -> { // 字符串序列内见到 ESC
                if (b == '\\'.code) escapeState = 0     // ST (ESC \) 终止
                else escapeState = 3                    // 非 ST，继续按字符串丢弃
            }

            5 -> escapeState = 0 // 字符集选择的第 2 字节，直接丢弃
        }
    }

    private fun putChar(ch: Char) {
        if (cursorX >= cols) {
            cursorX = 0
            cursorY++
        }
        if (cursorY >= bufferRows) {
            scrollUp()
            cursorY = bufferRows - 1
        }
        cells[cursorY][cursorX] = TerminalCell(ch, current)
        cursorX++
    }

    /** 整体上移一行：丢弃最早一行的历史，底部补空行。 */
    private fun scrollUp() {
        cells = cells.copyOfRange(1, bufferRows) + Array(1) { blankRow() }
    }

    private fun handleCsi(final: Char, params: String) {
        val nums = if (params.isEmpty()) emptyList()
                   else params.split(';').map { it.toIntOrNull() ?: 0 }
        when (final) {
            'm' -> applySgr(nums)
            'H', 'f' -> {
                // 光标定位的行列相对「可见窗口」顶部（1-based），映射到缓冲区绝对行号。
                cursorY = (viewTop + (nums.getOrNull(0)?.takeIf { it > 0 } ?: 1) - 1)
                    .coerceIn(viewTop, bufferRows - 1)
                cursorX = ((nums.getOrNull(1)?.takeIf { it > 0 } ?: 1) - 1).coerceIn(0, cols - 1)
            }

            'J' -> when (nums.getOrNull(0) ?: 0) {
                0 -> { // 从光标到可见窗口末尾
                    for (x in cursorX until cols) cells[cursorY][x] = TerminalCell(' ', current)
                    for (y in cursorY + 1 until bufferRows) for (x in 0 until cols) cells[y][x] = TerminalCell(' ', current)
                }

                1 -> { // 从可见窗口顶部到光标
                    for (y in viewTop until cursorY) for (x in 0 until cols) cells[y][x] = TerminalCell(' ', current)
                    for (x in 0..cursorX.coerceAtMost(cols - 1)) cells[cursorY][x] = TerminalCell(' ', current)
                }

                2 -> clear()
            }

            'K' -> for (x in cursorX until cols) cells[cursorY][x] = TerminalCell(' ', current)
            'A' -> cursorY = (cursorY - (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtLeast(viewTop)
            'B' -> cursorY = (cursorY + (nums.getOrNull(0)?.coerceAtLeast(1) ?: 1)).coerceAtMost(bufferRows - 1)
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
        cursorY = viewTop
        utf8Expected = 0
        utf8Count = 0
    }

    /**
     * 运行时改变终端网格尺寸（用户调节字号比例 / 画面宽度占比 / 显示行数时调用）。
     *
     * 采用真正的 reflow（换行重排）：把旧缓冲区的内容按新列数重新流式填充，
     * 而不是简单截断/补空格。这样切窄时历史长行会折到下一行而非丢失，切宽时相邻行会合并，
     * 与 xterm/kitty 等终端 resize 行为一致，避免「切宽度占比后内容错乱/丢失」。
     * 每个字符连同其样式一起搬运，保留颜色/粗体/反显等属性。
     *
     * 光标按其在内容流中的线性位置映射到新网格，夹到可见窗口内。
     */
    fun resize(newCols: Int, newRows: Int) {
        val safeRows = newRows.coerceIn(MIN_ROWS, MAX_ROWS)
        if (newCols == cols && safeRows == rows) return
        val old = cells

        // 只取从首个非空行起的旧内容，减少无关空行参与 reflow。
        var first = 0
        while (first < old.size && old[first].all { it.char == ' ' }) first++
        // 收集非空内容行（每行去掉尾部空格），保留每格样式。
        val contentRows = old.copyOfRange(first, old.size).map { row ->
            var last = row.lastIndex
            while (last >= 0 && row[last].char == ' ') last--
            if (last < 0) emptyList() else row.take(last + 1)
        }

        cols = newCols
        rows = safeRows
        // 按新列数流式重排：每个旧行是独立逻辑行，占满新列后换行；行尾补空格对齐。
        val reflowed = ArrayList<Array<TerminalCell>>(bufferRows)
        var cur = Array(cols) { TerminalCell(' ', TerminalStyle()) }
        var cx = 0
        fun flushRow() {
            reflowed.add(cur)
            cur = Array(cols) { TerminalCell(' ', TerminalStyle()) }
            cx = 0
        }
        for (row in contentRows) {
            if (row.isEmpty()) { flushRow(); continue }
            for (cell in row) {
                if (cx >= cols) flushRow()
                cur[cx] = cell
                cx++
            }
            flushRow() // 每个逻辑行结束后另起一行（保留命令行/输出的独立行结构）
        }
        if (cx > 0) flushRow()

        // 对齐到缓冲区尾部：丢弃最早的历史，只保留最近 bufferRows 行。
        val keep = minOf(reflowed.size, bufferRows)
        cells = Array(bufferRows) { r ->
            if (r < bufferRows - keep) Array(cols) { TerminalCell(' ', TerminalStyle()) }
            else reflowed[reflowed.size - keep + (r - (bufferRows - keep))]
        }
        // 光标定位到重排后最后一行的行尾（用户正在输入的行保持在底部可见区）。
        // 最后一行是循环末尾 flushRow 产生的空行，其上一行才是真实内容末行。
        val lastRowIdx = (bufferRows - 1).coerceAtLeast(viewTop)
        cursorY = lastRowIdx
        // 末行内容宽度
        val lastRow = cells[lastRowIdx]
        var lw = 0
        while (lw < lastRow.size && lastRow[lw].char != ' ') lw++
        cursorX = lw.coerceIn(0, cols - 1)
    }

    private fun blankRow(): Array<TerminalCell> = Array(cols) { TerminalCell(' ', TerminalStyle()) }

    private fun emptyGrid(): Array<Array<TerminalCell>> = Array(bufferRows) { blankRow() }

    /**
     * 渲染为每行一个 AnnotatedString，带颜色/背景/粗体/下划线样式，并处理反显。
     * 去掉顶部连续空行（避免一开始显示几百行空白），但至少保留一屏 rows 行；
     * 底部始终保留到缓冲区末尾，保证最新输出可见。
     */
    fun getLines(): List<AnnotatedString> {
        var first = 0
        while (first < cells.size && cells[first].all { it.char == ' ' }) first++
        // 至少保留一屏内容，避免空终端时行数过少导致界面跳动
        first = first.coerceAtMost((cells.size - rows).coerceAtLeast(0))
        return cells.copyOfRange(first, cells.size).map { row ->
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
}
