package ink.pengfei.lvguo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 自绘底栏图标（避免依赖 miuix 图标库的 VariableSymbol→ImageVector 转换）。 */
object AppIcons {
    private fun build(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(Color.Black),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 0f,
                strokeLineCap = StrokeCap.Butt,
                strokeLineJoin = StrokeJoin.Miter,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
                pathBuilder = block,
            )
        }.build()

    private fun buildStroke(name: String, width: Float, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                fillAlpha = 0f,
                stroke = SolidColor(Color.Black),
                strokeAlpha = 1f,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
                pathBuilder = block,
            )
        }.build()

    /** 首页右上角放大镜。 */
    val Search: ImageVector = buildStroke("search", 2f) {
        moveTo(10.8f, 4.5f)
        curveTo(7.25f, 4.5f, 4.5f, 7.25f, 4.5f, 10.8f)
        curveTo(4.5f, 14.35f, 7.25f, 17.1f, 10.8f, 17.1f)
        curveTo(14.35f, 17.1f, 17.1f, 14.35f, 17.1f, 10.8f)
        curveTo(17.1f, 7.25f, 14.35f, 4.5f, 10.8f, 4.5f)
        close()
        moveTo(13.4f, 13.4f)
        lineTo(19f, 19f)
    }

    /** 精选大卡“立即播放”三角。 */
    val Play: ImageVector = build("play") {
        moveTo(7f, 4f)
        lineTo(20f, 12f)
        lineTo(7f, 20f)
        close()
    }

    /** 胶囊按钮“>”。 */
    val ChevronRight: ImageVector = buildStroke("chevron_right", 2.2f) {
        moveTo(9f, 5f)
        lineTo(16f, 12f)
        lineTo(9f, 19f)
    }

    val Home: ImageVector = build("home") {
        moveTo(12f, 2f)
        lineTo(2f, 10f)
        lineTo(4f, 10f)
        lineTo(4f, 21f)
        lineTo(9f, 21f)
        lineTo(9f, 14f)
        lineTo(15f, 14f)
        lineTo(15f, 21f)
        lineTo(20f, 21f)
        lineTo(20f, 10f)
        lineTo(22f, 10f)
        close()
    }

    val Feed: ImageVector = build("feed") {
        moveTo(3f, 4f)
        lineTo(21f, 4f)
        lineTo(21f, 7f)
        lineTo(3f, 7f)
        close()
        moveTo(3f, 10f)
        lineTo(21f, 10f)
        lineTo(21f, 13f)
        lineTo(3f, 13f)
        close()
        moveTo(3f, 16f)
        lineTo(15f, 16f)
        lineTo(15f, 19f)
        lineTo(3f, 19f)
        close()
    }

    val Rank: ImageVector = build("rank") {
        moveTo(4f, 20f)
        lineTo(4f, 12f)
        lineTo(8f, 12f)
        lineTo(8f, 20f)
        close()
        moveTo(10f, 20f)
        lineTo(10f, 6f)
        lineTo(14f, 6f)
        lineTo(14f, 20f)
        close()
        moveTo(16f, 20f)
        lineTo(16f, 14f)
        lineTo(20f, 14f)
        lineTo(20f, 20f)
        close()
    }

    val Grid: ImageVector = build("grid") {
        moveTo(3f, 3f)
        lineTo(11f, 3f)
        lineTo(11f, 11f)
        lineTo(3f, 11f)
        close()
        moveTo(13f, 3f)
        lineTo(21f, 3f)
        lineTo(21f, 11f)
        lineTo(13f, 11f)
        close()
        moveTo(3f, 13f)
        lineTo(11f, 13f)
        lineTo(11f, 21f)
        lineTo(3f, 21f)
        close()
        moveTo(13f, 13f)
        lineTo(21f, 13f)
        lineTo(21f, 21f)
        lineTo(13f, 21f)
        close()
    }

    val Me: ImageVector = build("me") {
        moveTo(12f, 12f)
        lineTo(7f, 12f)
        lineTo(3f, 21f)
        lineTo(21f, 21f)
        lineTo(17f, 12f)
        close()
        moveTo(12f, 3f)
        lineTo(8f, 3f)
        lineTo(8f, 7f)
        lineTo(12f, 7f)
        close()
        moveTo(12f, 5f)
        lineTo(16f, 5f)
        lineTo(16f, 9f)
        lineTo(12f, 9f)
        close()
    }

    /** 我的页头像占位（人形描边）。 */
    val Person: ImageVector = buildStroke("person", 2f) {
        moveTo(15.6f, 8.2f)
        curveTo(15.6f, 10.19f, 13.99f, 11.8f, 12f, 11.8f)
        curveTo(10.01f, 11.8f, 8.4f, 10.19f, 8.4f, 8.2f)
        curveTo(8.4f, 6.21f, 10.01f, 4.6f, 12f, 4.6f)
        curveTo(13.99f, 4.6f, 15.6f, 6.21f, 15.6f, 8.2f)
        close()
        moveTo(4.5f, 19.5f)
        curveTo(4.5f, 15.66f, 7.92f, 13.6f, 12f, 13.6f)
        curveTo(16.08f, 13.6f, 19.5f, 15.66f, 19.5f, 19.5f)
    }

    /** ID 复制小图标。 */
    val Copy: ImageVector = buildStroke("copy", 2f) {
        moveTo(9f, 9f)
        lineTo(19f, 9f)
        lineTo(19f, 19f)
        lineTo(9f, 19f)
        close()
        moveTo(15f, 9f)
        lineTo(15f, 5f)
        lineTo(5f, 5f)
        lineTo(5f, 15f)
        lineTo(9f, 15f)
    }

    /** 返回顶部悬浮钮。 */
    val ArrowUp: ImageVector = buildStroke("arrow_up", 2.2f) {
        moveTo(12f, 19f)
        lineTo(12f, 5.5f)
        moveTo(5.8f, 11.7f)
        lineTo(12f, 5.5f)
        lineTo(18.2f, 11.7f)
    }

    val Settings: ImageVector = build("settings") {
        moveTo(19.4f, 13f)
        lineTo(21f, 13f)
        lineTo(21f, 11f)
        lineTo(19.4f, 11f)
        lineTo(19f, 9.6f)
        lineTo(20.1f, 8.5f)
        lineTo(18.7f, 7.1f)
        lineTo(17.6f, 8.2f)
        lineTo(16.2f, 7.8f)
        lineTo(16f, 6f)
        lineTo(14f, 6f)
        lineTo(13.8f, 7.8f)
        lineTo(12.4f, 8.2f)
        lineTo(11.3f, 7.1f)
        lineTo(9.9f, 8.5f)
        lineTo(11f, 9.6f)
        lineTo(10.6f, 11f)
        lineTo(9f, 11f)
        lineTo(9f, 13f)
        lineTo(10.6f, 13f)
        lineTo(11f, 14.4f)
        lineTo(9.9f, 15.5f)
        lineTo(11.3f, 16.9f)
        lineTo(12.4f, 15.8f)
        lineTo(13.8f, 16.2f)
        lineTo(14f, 18f)
        lineTo(16f, 18f)
        lineTo(16.2f, 16.2f)
        lineTo(17.6f, 15.8f)
        lineTo(18.7f, 16.9f)
        lineTo(20.1f, 15.5f)
        lineTo(19f, 14.4f)
        close()
        moveTo(15f, 12f)
        lineTo(13f, 12f)
        lineTo(13f, 10f)
        lineTo(15f, 10f)
        close()
    }
}
