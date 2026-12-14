package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.ui.compose.T
import ink.pengfei.lvguo.ui.compose.appColors

/**
 * miuix 风格的选项底部弹层：标题 + 一组单选行（右侧可带当前值），选中行显示对勾并高亮。
 *
 * 取代播放页原来手写 View 的 options() 对话框：倍速 / 画质 / 更多 / 弹幕设置及其所有子菜单都走这里，
 * 视觉语言与主壳（MiuixTheme + AppColors）保持一致。
 */
object PickerSheet {

    /**
     * @param labels 每项一行，支持 `"标题\t右侧当前值"` 两段式写法
     * @param selected 当前选中下标，-1 表示纯动作菜单（无选中态）
     */
    @JvmStatic
    fun show(
        activity: Activity,
        heading: String,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
        onDismiss: () -> Unit,
    ): Dialog {
        val holder = arrayOfNulls<Dialog>(1)
        val dialog = showComposeSheet(
            activity,
            onBlankTap = { holder[0]?.dismiss() },
            onDismiss = onDismiss,
        ) {
            PickerContent(heading, labels, selected) { index ->
                holder[0]?.dismiss()
                onPick(index)
            }
        }
        holder[0] = dialog
        // 必须在这里 show()：调用方（options()）只负责保存引用，
        // 漏掉这句会让倍速/画质/更多/弹幕设置点了完全没反应。
        dialog.show()
        return dialog
    }

    @Composable
    private fun PickerContent(
        heading: String,
        labels: List<String>,
        selected: Int,
        onPick: (Int) -> Unit,
    ) {
        val c = appColors()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.separator)
                )
            }
            T(
                heading, 20, c.text, true,
                modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 10.dp),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 12.dp),
            ) {
                labels.forEachIndexed { i, raw ->
                    val parts = raw.split("\t", limit = 2)
                    val on = i == selected
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clickable { onPick(i) }
                            .padding(horizontal = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        T(parts[0], 16, if (on) c.accent else c.text, on)
                        Spacer(Modifier.weight(1f))
                        if (parts.size > 1) {
                            T(parts[1], 14, c.text3, modifier = Modifier.padding(end = 10.dp))
                        }
                        if (on) CheckMark(c.accent) else Spacer(Modifier.width(18.dp))
                    }
                }
            }
        }
    }

    @Composable
    private fun CheckMark(color: Color, size: Int = 18) {
        Canvas(Modifier.size(size.dp)) {
            val w = this.size.width
            val h = this.size.height
            val path = Path().apply {
                moveTo(w * 0.16f, h * 0.54f)
                lineTo(w * 0.40f, h * 0.78f)
                lineTo(w * 0.86f, h * 0.24f)
            }
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
