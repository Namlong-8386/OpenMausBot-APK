package com.openmausbot.android.terminal

import kotlin.math.max
import kotlin.math.min

data class TerminalStyle(
    val fgArgb: Long = DEFAULT_FG,
    val bgArgb: Long = DEFAULT_BG,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val inverse: Boolean = false
) {
    fun effectiveFg(): Long = if (inverse) bgArgb else fgArgb
    fun effectiveBg(): Long = if (inverse) fgArgb else bgArgb

    companion object {
        const val DEFAULT_FG: Long = 0xFFE6EDF3L
        const val DEFAULT_BG: Long = 0xFF0D1117L
        val DEFAULT = TerminalStyle()
    }
}

data class StyledSpan(
    val text: String,
    val style: TerminalStyle
)

data class StyledLine(
    val spans: List<StyledSpan>
) {
    fun plainText(): String = buildString {
        for (span in spans) append(span.text)
    }

    companion object {
        val EMPTY = StyledLine(emptyList())
    }
}

data class TerminalSnapshot(
    val lines: List<StyledLine>,
    val cursorRow: Int,
    val cursorCol: Int,
    val rows: Int,
    val cols: Int,
    val title: String?,
    val revision: Long
) {
    companion object {
        fun empty(rows: Int = 28, cols: Int = 80) = TerminalSnapshot(
            lines = emptyList(),
            cursorRow = 0,
            cursorCol = 0,
            rows = rows,
            cols = cols,
            title = null,
            revision = 0L
        )
    }
}

/**
 * Pure-Kotlin VT100 / ANSI / xterm-256color terminal emulator with scrollback,
 * SGR colors (16-color, 256-color, 24-bit TrueColor), cursor addressing,
 * OSC title parsing, and alternate screen buffer (?1049h / ?1049l).
 */
class AnsiTerminalEmulator(
    initialRows: Int = 28,
    initialCols: Int = 80,
    private val maxScrollback: Int = 2000
) {
    private class Cell(
        var ch: Char = ' ',
        var style: TerminalStyle = TerminalStyle.DEFAULT
    )

    private enum class State {
        NORMAL,
        ESC,
        CSI,
        OSC,
        OSC_ESC,
        CHARSET
    }

    private val lock = Any()
    private var rows: Int = max(4, initialRows)
    private var cols: Int = max(16, initialCols)

    private var screen: Array<Array<Cell>> = newGrid(rows, cols)
    private val scrollback = ArrayDeque<StyledLine>(256)

    // Alternate screen buffer for vim / nano / htop / less
    private var usingAltScreen = false
    private var savedMainScreen: Array<Array<Cell>>? = null
    private var savedMainRow = 0
    private var savedMainCol = 0

    private var cursorRow = 0
    private var cursorCol = 0
    private var savedCursorRow = 0
    private var savedCursorCol = 0
    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var wrapPending = false

    private var currentStyle = TerminalStyle.DEFAULT
    private var state = State.NORMAL
    private val csiBuf = StringBuilder(32)
    private val oscBuf = StringBuilder(64)
    private var windowTitle: String? = null
    private var revision = 0L

    fun feed(chunk: String) {
        if (chunk.isEmpty()) return
        synchronized(lock) {
            for (ch in chunk) {
                processChar(ch)
            }
            revision++
        }
    }

    fun resize(newRows: Int, newCols: Int) {
        val targetRows = max(4, newRows)
        val targetCols = max(16, newCols)
        synchronized(lock) {
            if (targetRows == rows && targetCols == cols) return
            val next = newGrid(targetRows, targetCols)
            val copyRows = min(rows, targetRows)
            val copyCols = min(cols, targetCols)
            for (r in 0 until copyRows) {
                for (c in 0 until copyCols) {
                    next[r][c] = Cell(screen[r][c].ch, screen[r][c].style)
                }
            }
            screen = next
            rows = targetRows
            cols = targetCols
            cursorRow = cursorRow.coerceIn(0, rows - 1)
            cursorCol = cursorCol.coerceIn(0, cols - 1)
            scrollTop = 0
            scrollBottom = rows - 1
            wrapPending = false
            revision++
        }
    }

    fun clear() {
        synchronized(lock) {
            scrollback.clear()
            clearGrid(screen)
            cursorRow = 0
            cursorCol = 0
            wrapPending = false
            revision++
        }
    }

    fun snapshot(): TerminalSnapshot = synchronized(lock) {
        val out = ArrayList<StyledLine>(scrollback.size + rows)
        if (!usingAltScreen) {
            out.addAll(scrollback)
        }
        // Trim trailing empty rows below the cursor so scrollback stays compact
        var lastNonEmptyRow = cursorRow
        for (r in rows - 1 downTo cursorRow) {
            if (screen[r].any { it.ch != ' ' || it.style.bgArgb != TerminalStyle.DEFAULT_BG }) {
                lastNonEmptyRow = r
                break
            }
        }
        for (r in 0..lastNonEmptyRow) {
            out.add(rowToStyledLine(screen[r]))
        }
        val visibleCursorRow = if (usingAltScreen) cursorRow else scrollback.size + cursorRow
        TerminalSnapshot(
            lines = out,
            cursorRow = visibleCursorRow,
            cursorCol = cursorCol,
            rows = rows,
            cols = cols,
            title = windowTitle,
            revision = revision
        )
    }

    private fun processChar(ch: Char) {
        when (state) {
            State.NORMAL -> processNormal(ch)
            State.ESC -> processEsc(ch)
            State.CSI -> processCsi(ch)
            State.OSC -> processOsc(ch)
            State.OSC_ESC -> {
                if (ch == '\\') {
                    finishOsc()
                }
                state = State.NORMAL
            }
            State.CHARSET -> {
                // Skip charset designator byte (e.g. ESC ( B)
                state = State.NORMAL
            }
        }
    }

    private fun processNormal(ch: Char) {
        when (ch) {
            '\u001B' -> state = State.ESC
            '\r' -> {
                cursorCol = 0
                wrapPending = false
            }
            '\n', '\u000B', '\u000C' -> {
                lineFeed()
            }
            '\b' -> {
                if (cursorCol > 0) cursorCol--
                wrapPending = false
            }
            '\t' -> {
                wrapPending = false
                val nextTab = ((cursorCol / 8) + 1) * 8
                cursorCol = min(cols - 1, nextTab)
            }
            '\u0007', '\u0000' -> {
                // Ignore BEL / NUL
            }
            else -> {
                if (ch.code < 0x20) return
                putChar(ch)
            }
        }
    }

    private fun processEsc(ch: Char) {
        when (ch) {
            '[' -> {
                csiBuf.setLength(0)
                state = State.CSI
            }
            ']' -> {
                oscBuf.setLength(0)
                state = State.OSC
            }
            '(', ')', '*', '+' -> {
                state = State.CHARSET
            }
            '7' -> {
                savedCursorRow = cursorRow
                savedCursorCol = cursorCol
                state = State.NORMAL
            }
            '8' -> {
                cursorRow = savedCursorRow.coerceIn(0, rows - 1)
                cursorCol = savedCursorCol.coerceIn(0, cols - 1)
                wrapPending = false
                state = State.NORMAL
            }
            'M' -> {
                // Reverse index
                if (cursorRow == scrollTop) {
                    scrollDown(scrollTop, scrollBottom, 1)
                } else if (cursorRow > 0) {
                    cursorRow--
                }
                wrapPending = false
                state = State.NORMAL
            }
            'D' -> {
                lineFeed()
                state = State.NORMAL
            }
            'E' -> {
                cursorCol = 0
                lineFeed()
                state = State.NORMAL
            }
            'c' -> {
                // Full terminal reset (RIS)
                clearGrid(screen)
                currentStyle = TerminalStyle.DEFAULT
                cursorRow = 0
                cursorCol = 0
                scrollTop = 0
                scrollBottom = rows - 1
                wrapPending = false
                state = State.NORMAL
            }
            else -> state = State.NORMAL
        }
    }

    private fun processCsi(ch: Char) {
        if (ch.code in 0x40..0x7E) {
            executeCsi(csiBuf.toString(), ch)
            state = State.NORMAL
        } else if (csiBuf.length < 64) {
            csiBuf.append(ch)
        }
    }

    private fun processOsc(ch: Char) {
        when (ch) {
            '\u0007' -> {
                finishOsc()
                state = State.NORMAL
            }
            '\u001B' -> state = State.OSC_ESC
            else -> if (oscBuf.length < 256) oscBuf.append(ch)
        }
    }

    private fun finishOsc() {
        val raw = oscBuf.toString()
        val sep = raw.indexOf(';')
        if (sep > 0) {
            val code = raw.substring(0, sep)
            if (code == "0" || code == "2") {
                windowTitle = raw.substring(sep + 1).trim().ifEmpty { null }
            }
        }
    }

    private fun executeCsi(rawParams: String, cmd: Char) {
        val isPrivate = rawParams.startsWith("?")
        val cleanParams = if (isPrivate) rawParams.substring(1) else rawParams
        val params = if (cleanParams.isEmpty()) {
            emptyList()
        } else {
            cleanParams.split(';').map { it.toIntOrNull() ?: 0 }
        }
        fun p(index: Int, default: Int): Int {
            val v = params.getOrNull(index) ?: 0
            return if (v == 0) default else v
        }

        if (isPrivate) {
            if (cmd == 'h' || cmd == 'l') {
                val enable = (cmd == 'h')
                for (mode in params) {
                    if (mode == 1049 || mode == 1047 || mode == 47) {
                        if (enable) enterAltScreen() else leaveAltScreen()
                    }
                }
            }
            return
        }

        when (cmd) {
            'm' -> applySgr(params)
            'A' -> {
                cursorRow = max(0, cursorRow - p(0, 1))
                wrapPending = false
            }
            'B' -> {
                cursorRow = min(rows - 1, cursorRow + p(0, 1))
                wrapPending = false
            }
            'C' -> {
                cursorCol = min(cols - 1, cursorCol + p(0, 1))
                wrapPending = false
            }
            'D' -> {
                cursorCol = max(0, cursorCol - p(0, 1))
                wrapPending = false
            }
            'E' -> {
                cursorRow = min(rows - 1, cursorRow + p(0, 1))
                cursorCol = 0
                wrapPending = false
            }
            'F' -> {
                cursorRow = max(0, cursorRow - p(0, 1))
                cursorCol = 0
                wrapPending = false
            }
            'G' -> {
                cursorCol = (p(0, 1) - 1).coerceIn(0, cols - 1)
                wrapPending = false
            }
            'H', 'f' -> {
                cursorRow = (p(0, 1) - 1).coerceIn(0, rows - 1)
                cursorCol = (p(1, 1) - 1).coerceIn(0, cols - 1)
                wrapPending = false
            }
            'd' -> {
                cursorRow = (p(0, 1) - 1).coerceIn(0, rows - 1)
                wrapPending = false
            }
            'J' -> eraseDisplay(params.getOrNull(0) ?: 0)
            'K' -> eraseLine(params.getOrNull(0) ?: 0)
            'L' -> scrollDown(cursorRow, scrollBottom, p(0, 1))
            'M' -> scrollUp(cursorRow, scrollBottom, p(0, 1), pushToScrollback = false)
            'P' -> deleteChars(p(0, 1))
            '@' -> insertChars(p(0, 1))
            'X' -> eraseChars(p(0, 1))
            'S' -> scrollUp(scrollTop, scrollBottom, p(0, 1), pushToScrollback = false)
            'T' -> scrollDown(scrollTop, scrollBottom, p(0, 1))
            'r' -> {
                val top = (p(0, 1) - 1).coerceIn(0, rows - 1)
                val bottom = (p(1, rows) - 1).coerceIn(0, rows - 1)
                if (top < bottom) {
                    scrollTop = top
                    scrollBottom = bottom
                } else {
                    scrollTop = 0
                    scrollBottom = rows - 1
                }
                cursorRow = 0
                cursorCol = 0
                wrapPending = false
            }
            's' -> {
                savedCursorRow = cursorRow
                savedCursorCol = cursorCol
            }
            'u' -> {
                cursorRow = savedCursorRow.coerceIn(0, rows - 1)
                cursorCol = savedCursorCol.coerceIn(0, cols - 1)
                wrapPending = false
            }
        }
    }

    private fun applySgr(params: List<Int>) {
        if (params.isEmpty()) {
            currentStyle = TerminalStyle.DEFAULT
            return
        }
        var i = 0
        while (i < params.size) {
            when (val code = params[i]) {
                0 -> currentStyle = TerminalStyle.DEFAULT
                1 -> currentStyle = currentStyle.copy(bold = true)
                2 -> currentStyle = currentStyle.copy(dim = true)
                3 -> currentStyle = currentStyle.copy(italic = true)
                4 -> currentStyle = currentStyle.copy(underline = true)
                7 -> currentStyle = currentStyle.copy(inverse = true)
                22 -> currentStyle = currentStyle.copy(bold = false, dim = false)
                23 -> currentStyle = currentStyle.copy(italic = false)
                24 -> currentStyle = currentStyle.copy(underline = false)
                27 -> currentStyle = currentStyle.copy(inverse = false)
                in 30..37 -> currentStyle = currentStyle.copy(fgArgb = ANSI_16[code - 30])
                39 -> currentStyle = currentStyle.copy(fgArgb = TerminalStyle.DEFAULT_FG)
                in 40..47 -> currentStyle = currentStyle.copy(bgArgb = ANSI_16[code - 40])
                49 -> currentStyle = currentStyle.copy(bgArgb = TerminalStyle.DEFAULT_BG)
                in 90..97 -> currentStyle = currentStyle.copy(fgArgb = ANSI_16[code - 90 + 8])
                in 100..107 -> currentStyle = currentStyle.copy(bgArgb = ANSI_16[code - 100 + 8])
                38, 48 -> {
                    val isFg = (code == 38)
                    val mode = params.getOrNull(i + 1)
                    if (mode == 5 && i + 2 < params.size) {
                        val color = xterm256Color(params[i + 2])
                        currentStyle = if (isFg) currentStyle.copy(fgArgb = color) else currentStyle.copy(bgArgb = color)
                        i += 2
                    } else if (mode == 2 && i + 4 < params.size) {
                        val r = params[i + 2].coerceIn(0, 255)
                        val g = params[i + 3].coerceIn(0, 255)
                        val b = params[i + 4].coerceIn(0, 255)
                        val color = 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
                        currentStyle = if (isFg) currentStyle.copy(fgArgb = color) else currentStyle.copy(bgArgb = color)
                        i += 4
                    }
                }
            }
            i++
        }
    }

    private fun putChar(ch: Char) {
        if (wrapPending) {
            cursorCol = 0
            lineFeed()
            wrapPending = false
        }
        screen[cursorRow][cursorCol] = Cell(ch, currentStyle)
        if (cursorCol == cols - 1) {
            wrapPending = true
        } else {
            cursorCol++
        }
    }

    private fun lineFeed() {
        wrapPending = false
        if (cursorRow == scrollBottom) {
            val saveToHistory = !usingAltScreen && scrollTop == 0 && scrollBottom == rows - 1
            scrollUp(scrollTop, scrollBottom, 1, pushToScrollback = saveToHistory)
        } else if (cursorRow < rows - 1) {
            cursorRow++
        }
    }

    private fun scrollUp(top: Int, bottom: Int, count: Int, pushToScrollback: Boolean) {
        val n = min(count, bottom - top + 1)
        if (pushToScrollback) {
            for (r in top until top + n) {
                scrollback.addLast(rowToStyledLine(screen[r]))
                if (scrollback.size > maxScrollback) {
                    scrollback.removeFirst()
                }
            }
        }
        for (r in top..bottom - n) {
            screen[r] = screen[r + n]
        }
        for (r in (bottom - n + 1)..bottom) {
            screen[r] = Array(cols) { Cell() }
        }
    }

    private fun scrollDown(top: Int, bottom: Int, count: Int) {
        val n = min(count, bottom - top + 1)
        for (r in bottom downTo top + n) {
            screen[r] = screen[r - n]
        }
        for (r in top until top + n) {
            screen[r] = Array(cols) { Cell() }
        }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                for (c in cursorCol until cols) screen[cursorRow][c] = Cell()
                for (r in (cursorRow + 1) until rows) screen[r] = Array(cols) { Cell() }
            }
            1 -> {
                for (r in 0 until cursorRow) screen[r] = Array(cols) { Cell() }
                for (c in 0..cursorCol) screen[cursorRow][c] = Cell()
            }
            2 -> clearGrid(screen)
            3 -> {
                scrollback.clear()
                clearGrid(screen)
            }
        }
    }

    private fun eraseLine(mode: Int) {
        when (mode) {
            0 -> for (c in cursorCol until cols) screen[cursorRow][c] = Cell()
            1 -> for (c in 0..cursorCol) screen[cursorRow][c] = Cell()
            2 -> screen[cursorRow] = Array(cols) { Cell() }
        }
    }

    private fun deleteChars(count: Int) {
        val row = screen[cursorRow]
        val n = min(count, cols - cursorCol)
        for (c in cursorCol until cols - n) row[c] = row[c + n]
        for (c in cols - n until cols) row[c] = Cell()
    }

    private fun insertChars(count: Int) {
        val row = screen[cursorRow]
        val n = min(count, cols - cursorCol)
        for (c in cols - 1 downTo cursorCol + n) row[c] = row[c - n]
        for (c in cursorCol until cursorCol + n) row[c] = Cell()
    }

    private fun eraseChars(count: Int) {
        val row = screen[cursorRow]
        val end = min(cols, cursorCol + count)
        for (c in cursorCol until end) row[c] = Cell()
    }

    private fun enterAltScreen() {
        if (usingAltScreen) return
        savedMainScreen = screen
        savedMainRow = cursorRow
        savedMainCol = cursorCol
        screen = newGrid(rows, cols)
        cursorRow = 0
        cursorCol = 0
        scrollTop = 0
        scrollBottom = rows - 1
        wrapPending = false
        usingAltScreen = true
    }

    private fun leaveAltScreen() {
        if (!usingAltScreen) return
        val restored = savedMainScreen
        if (restored != null) {
            screen = restored
            if (screen.size != rows || (screen.isNotEmpty() && screen[0].size != cols)) {
                val resized = newGrid(rows, cols)
                val rCopy = min(screen.size, rows)
                val cCopy = if (screen.isNotEmpty()) min(screen[0].size, cols) else 0
                for (r in 0 until rCopy) {
                    for (c in 0 until cCopy) resized[r][c] = screen[r][c]
                }
                screen = resized
            }
        } else {
            screen = newGrid(rows, cols)
        }
        savedMainScreen = null
        cursorRow = savedMainRow.coerceIn(0, rows - 1)
        cursorCol = savedMainCol.coerceIn(0, cols - 1)
        scrollTop = 0
        scrollBottom = rows - 1
        wrapPending = false
        usingAltScreen = false
    }

    private fun rowToStyledLine(row: Array<Cell>): StyledLine {
        var end = row.size - 1
        while (end >= 0 && row[end].ch == ' ' && row[end].style.bgArgb == TerminalStyle.DEFAULT_BG && !row[end].style.inverse) {
            end--
        }
        if (end < 0) return StyledLine.EMPTY

        val spans = ArrayList<StyledSpan>(4)
        var runStyle = row[0].style
        val sb = StringBuilder(end + 1)
        for (c in 0..end) {
            val cell = row[c]
            if (cell.style != runStyle) {
                if (sb.isNotEmpty()) {
                    spans.add(StyledSpan(sb.toString(), runStyle))
                    sb.setLength(0)
                }
                runStyle = cell.style
            }
            sb.append(cell.ch)
        }
        if (sb.isNotEmpty()) {
            spans.add(StyledSpan(sb.toString(), runStyle))
        }
        return StyledLine(spans)
    }

    private fun newGrid(r: Int, c: Int): Array<Array<Cell>> =
        Array(r) { Array(c) { Cell() } }

    private fun clearGrid(grid: Array<Array<Cell>>) {
        for (r in grid.indices) {
            grid[r] = Array(cols) { Cell() }
        }
    }

    companion object {
        // GitHub Dark / Tokyo Night inspired 16-color ANSI palette
        private val ANSI_16 = longArrayOf(
            0xFF484F58L, // 0 Black
            0xFFFF7B72L, // 1 Red
            0xFF3FB950L, // 2 Green
            0xFFD29922L, // 3 Yellow
            0xFF58A6FFL, // 4 Blue
            0xFFBC8CFFL, // 5 Magenta
            0xFF39C5CFL, // 6 Cyan
            0xFFB1BAC4L, // 7 White
            0xFF6E7681L, // 8 Bright Black
            0xFFFFA198L, // 9 Bright Red
            0xFF56D364L, // 10 Bright Green
            0xFFE3B341L, // 11 Bright Yellow
            0xFF79C0FFL, // 12 Bright Blue
            0xFFD2A8FFL, // 13 Bright Magenta
            0xFF56D4DDL, // 14 Bright Cyan
            0xFFF0F6FCL  // 15 Bright White
        )

        private fun xterm256Color(index: Int): Long {
            val n = index.coerceIn(0, 255)
            if (n < 16) return ANSI_16[n]
            if (n >= 232) {
                val gray = 8 + (n - 232) * 10
                return 0xFF000000L or (gray.toLong() shl 16) or (gray.toLong() shl 8) or gray.toLong()
            }
            val cube = n - 16
            val rIdx = cube / 36
            val gIdx = (cube % 36) / 6
            val bIdx = cube % 6
            val levels = intArrayOf(0, 95, 135, 175, 215, 255)
            val r = levels[rIdx]
            val g = levels[gIdx]
            val b = levels[bIdx]
            return 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
        }

        private val ANSI_REGEX = Regex(
            """\u001B\[[0-?]*[ -/]*[@-~]|\u001B\][^\u0007\u001B]*(?:\u0007|\u001B\\)|\u001B[@-Z\\-_]"""
        )

        fun stripAnsi(text: String): String =
            ANSI_REGEX.replace(text, "").replace("\r\n", "\n").replace("\r", "\n")
    }
}
