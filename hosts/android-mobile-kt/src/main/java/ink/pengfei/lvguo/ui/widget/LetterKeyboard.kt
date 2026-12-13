package ink.pengfei.lvguo.ui.widget

import android.content.Context
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import ink.pengfei.lvguo.ui.Ui

/**
 * 快搜键盘：5 键一行，用「行 = LinearLayout」手工排，保证每一列严格对齐。
 *
 * [删除][清空] / ABCDE / FGHIJ / KLMNO / PQRST / UVWXY / Z[空格][删除] / 12345 / 67890
 *
 * 删除出现两次（顶部大条 + Z 行右侧），因为它是高频操作。
 */
class LetterKeyboard(c: Context) : LinearLayout(c) {
    interface Listener {
        fun onChar(c: Char)
        fun onBackspace()
        fun onClear()
    }

    private val keys = LinkedHashMap<Char, TextView>()
    private val deleteKeys = ArrayList<TextView>()
    private val clearKeys = ArrayList<TextView>()
    private val leftEdge = ArrayList<View>()
    private val topRow = ArrayList<View>()
    private var spaceKey: TextView? = null
    private var listener: Listener? = null

    companion object {
        const val KEY_DP = 36
        const val GAP_DP = 5
        const val COLS = 5
        const val ROWS = 9
        const val WIDTH_DP = COLS * (KEY_DP + GAP_DP)
        const val HEIGHT_DP = ROWS * (KEY_DP + GAP_DP)

        /** 空格插入的可见符号（发送给服务端前会还原成普通空格）。 */
        const val SPACE_CHAR = '·'

        private val LETTER_ROWS = arrayOf("ABCDE", "FGHIJ", "KLMNO", "PQRST", "UVWXY")
        private const val DELETE_LABEL = "⌫"
        private const val CLEAR_LABEL = "清空"
        private const val SPACE_LABEL = "空格"
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        val key = Ui.dp(c, KEY_DP.toFloat())
        val gap = Ui.dp(c, GAP_DP.toFloat())

        // 第 0 行：删除(3 格) + 清空(2 格)
        val top = row(c)
        val topDelete = keyView(c, DELETE_LABEL, unit(key, gap, 3), key)
        top.addView(topDelete, cell(unit(key, gap, 3), key, 0, gap))
        deleteKeys.add(topDelete)
        val topClear = keyView(c, CLEAR_LABEL, unit(key, gap, 2), key)
        top.addView(topClear, cell(unit(key, gap, 2), key, 1, gap))
        clearKeys.add(topClear)
        topRow.add(topDelete)
        topRow.add(topClear)
        leftEdge.add(topDelete)
        addView(top, rowLp(key, gap, 0))

        // 第 1-5 行：A-Y
        for (r in LETTER_ROWS.indices) {
            val line = row(c)
            val chars = LETTER_ROWS[r]
            for (i in 0 until COLS) {
                val ch = chars[i]
                val view = keyView(c, ch.toString(), key, key)
                keys[ch] = view
                line.addView(view, cell(key, key, i, gap))
                if (i == 0) leftEdge.add(view)
            }
            addView(line, rowLp(key, gap, r + 1))
        }

        // 第 6 行：Z + 空格(2 格) + 删除(2 格)
        val zLine = row(c)
        val z = keyView(c, "Z", key, key)
        keys['Z'] = z
        zLine.addView(z, cell(key, key, 0, gap))
        leftEdge.add(z)
        spaceKey = keyView(c, SPACE_LABEL, unit(key, gap, 2), key)
        zLine.addView(spaceKey, cell(unit(key, gap, 2), key, 1, gap))
        val rowDelete = keyView(c, DELETE_LABEL, unit(key, gap, 2), key)
        zLine.addView(rowDelete, cell(unit(key, gap, 2), key, 2, gap))
        deleteKeys.add(rowDelete)
        addView(zLine, rowLp(key, gap, 6))

        // 第 7-8 行：1-9 再 0
        val digits = "1234567890"
        for (r in 0..1) {
            val line = row(c)
            for (i in 0 until COLS) {
                val ch = digits[r * COLS + i]
                val view = keyView(c, ch.toString(), key, key)
                keys[ch] = view
                line.addView(view, cell(key, key, i, gap))
                if (i == 0) leftEdge.add(view)
            }
            addView(line, rowLp(key, gap, 7 + r))
        }

        wireFocus()
    }

    private fun unit(key: Int, gap: Int, span: Int): Int = span * key + (span - 1) * gap

    private fun row(c: Context): LinearLayout {
        val line = Ui.row(c)
        line.clipChildren = false
        return line
    }

    private fun rowLp(key: Int, gap: Int, row: Int): LinearLayout.LayoutParams {
        val lp = Ui.lp(LayoutParams.WRAP_CONTENT, key)
        if (row > 0) lp.topMargin = gap
        return lp
    }

    private fun cell(width: Int, height: Int, index: Int, gap: Int): LinearLayout.LayoutParams {
        val lp = Ui.lp(width, height)
        if (index > 0) lp.leftMargin = gap
        return lp
    }

    private fun keyView(c: Context, label: String, width: Int, height: Int): TextView {
        var size = if (label.length == 1) 15 else 13
        if (DELETE_LABEL == label) size = 15
        val view = Ui.text(c, label, size.toFloat(), Ui.TEXT, false)
        view.gravity = Gravity.CENTER
        view.isSingleLine = true
        view.setIncludeFontPadding(false)
        view.isFocusable = true
        view.isClickable = true
        view.id = View.generateViewId()
        view.contentDescription = if (DELETE_LABEL == label) "删除"
        else if (CLEAR_LABEL == label) "清空"
        else if (SPACE_LABEL == label) "空格"
        else label
        Ui.tile(view, false, false, 8f)
        view.setOnFocusChangeListener { v, focused -> Ui.tile(v as TextView, focused, false, 8f) }
        view.setOnClickListener { dispatch(label) }
        view.setOnKeyListener { _, _, event -> onHardwareKey(event) }
        return view
    }

    /** 行内左右按物理相邻连好；删除/清空按左统一回 M；Z 行单独连。 */
    private fun wireFocus() {
        joinRow(keys['A'], keys['B'], keys['C'], keys['D'], keys['E'])
        joinRow(keys['F'], keys['G'], keys['H'], keys['I'], keys['J'])
        joinRow(keys['K'], keys['L'], keys['M'], keys['N'], keys['O'])
        joinRow(keys['P'], keys['Q'], keys['R'], keys['S'], keys['T'])
        joinRow(keys['U'], keys['V'], keys['W'], keys['X'], keys['Y'])
        joinRow(keys['1'], keys['2'], keys['3'], keys['4'], keys['5'])
        joinRow(keys['6'], keys['7'], keys['8'], keys['9'], keys['0'])

        val m = keys['M']
        val z = keys['Z']
        val rowDelete = if (deleteKeys.size > 1) deleteKeys[1] else null
        val topDelete = deleteKeys[0]
        val topClear = clearKeys[0]

        if (z != null && spaceKey != null) z.nextFocusRightId = spaceKey!!.id
        if (spaceKey != null) {
            if (z != null) spaceKey!!.nextFocusLeftId = z.id
            if (rowDelete != null) spaceKey!!.nextFocusRightId = rowDelete.id
        }
        if (rowDelete != null && spaceKey != null) rowDelete.nextFocusLeftId = spaceKey!!.id

        topDelete.nextFocusRightId = topClear.id
        topClear.nextFocusLeftId = topDelete.id
        if (m != null) topDelete.nextFocusLeftId = m.id
        val c = keys['C']
        if (c != null) topDelete.nextFocusDownId = c.id

        if (spaceKey != null) {
            val w = keys['W']
            val three = keys['3']
            if (w != null) spaceKey!!.nextFocusUpId = w.id
            if (three != null) spaceKey!!.nextFocusDownId = three.id
        }
    }

    private fun joinRow(vararg row: TextView?) {
        for (i in row.indices) {
            val view = row[i] ?: continue
            if (i > 0 && row[i - 1] != null) view.nextFocusLeftId = row[i - 1]!!.id
            if (i < row.size - 1 && row[i + 1] != null) view.nextFocusRightId = row[i + 1]!!.id
        }
    }

    private fun onHardwareKey(event: KeyEvent?): Boolean {
        if (event == null || event.action != KeyEvent.ACTION_DOWN) return false
        val code = event.keyCode
        if (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z) {
            dispatch(('A'.code + code - KeyEvent.KEYCODE_A).toChar().toString())
            return true
        }
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            dispatch(('0'.code + code - KeyEvent.KEYCODE_0).toChar().toString())
            return true
        }
        if (code == KeyEvent.KEYCODE_DEL) {
            listener?.onBackspace()
            return true
        }
        return false
    }

    private fun dispatch(label: String) {
        val l = listener ?: return
        when {
            DELETE_LABEL == label -> l.onBackspace()
            CLEAR_LABEL == label -> l.onClear()
            SPACE_LABEL == label -> l.onChar(SPACE_CHAR)
            else -> l.onChar(label[0].lowercaseChar())
        }
    }

    fun setListener(value: Listener) { listener = value }

    fun firstKey(): View {
        val a = keys['A']
        return a ?: getChildAt(0)
    }

    /** 字母 M 的视图：快搜模式下作为结果区「按左」的落点。 */
    fun letterM(): View? = keys['M']

    /** 默认落点 / 删除键按左的统一落点。 */
    fun focusLetterM() { keys['M']?.requestFocus() }

    /** 从候选区按返回时落到删除键。 */
    fun focusDelete() { if (deleteKeys.isNotEmpty()) deleteKeys[0].requestFocus() }

    /** 键盘边界出口：↑ 到快搜按钮（顶部那行），← 到左侧导航栏（第一列）。 */
    fun bindExits(upId: Int, leftId: Int) {
        if (upId != 0) for (view in topRow) view.nextFocusUpId = upId
        if (leftId != 0) for (view in leftEdge) view.nextFocusLeftId = leftId
    }
}
