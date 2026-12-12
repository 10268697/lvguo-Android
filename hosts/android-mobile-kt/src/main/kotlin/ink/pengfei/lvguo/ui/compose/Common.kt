package ink.pengfei.lvguo.ui.compose

import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.ui.Ui

/** 不依赖 material3 的矢量图标。 */
@Composable
fun VectorIcon(vector: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    Image(
        imageVector = vector,
        contentDescription = null,
        modifier = modifier,
        colorFilter = ColorFilter.tint(tint),
    )
}

/** 后台执行 + 主线程回填，避免 Compose 状态在非主线程写入。 */
private val MAIN = Handler(Looper.getMainLooper())

fun runIo(block: () -> Unit) {
    App.io().execute {
        try {
            block()
        } catch (e: Throwable) {
            android.util.Log.w("LvguoCompose", "后台任务失败", e)
        }
    }
}

fun uiPost(block: () -> Unit) {
    MAIN.post { try { block() } catch (ignored: Throwable) {} }
}

@Composable
fun T(
    text: String,
    size: Int = 14,
    color: Color = appColors().text,
    bold: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign? = null,
    modifier: Modifier = Modifier,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            fontSize = size.sp,
            lineHeight = (size * 1.35f).sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            color = color,
            textAlign = align ?: TextAlign.Start,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun PosterImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    /** 竖向裁切权重：0 = 顶部对齐(保头部)，0.5 = 居中(默认)，1 = 底部对齐。 */
    verticalBias: Float = 0.5f,
) {
    val ctx = LocalContext.current
    val reqW = remember(ctx) { Ui.dp(ctx, 260f) }
    val reqH = remember(ctx) { Ui.dp(ctx, 340f) }
    AndroidView(
        modifier = modifier,
        factory = {
            BiasImageView(it).apply {
                bias = verticalBias
                scaleType = if (contentScale == ContentScale.Fit) ImageView.ScaleType.FIT_CENTER
                else if (verticalBias == 0.5f) ImageView.ScaleType.CENTER_CROP
                else ImageView.ScaleType.MATRIX
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        update = { ImageLoader.load(url, it, reqW, reqH) },
    )
}

/** 支持竖向裁切权重的 ImageView：bias<0.5 时优先保留画面上部（避免竖版海报放进扁卡后只剩身子）。 */
private class BiasImageView(ctx: android.content.Context) : ImageView(ctx) {
    var bias = 0.5f

    override fun setImageDrawable(drawable: android.graphics.drawable.Drawable?) {
        super.setImageDrawable(drawable)
        applyBias()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyBias()
    }

    private fun applyBias() {
        if (bias == 0.5f || scaleType != ImageView.ScaleType.MATRIX) return
        val d = drawable ?: return
        val iw = d.intrinsicWidth
        val ih = d.intrinsicHeight
        if (iw <= 0 || ih <= 0 || width == 0 || height == 0) return
        val s = maxOf(width.toFloat() / iw, height.toFloat() / ih)
        val dx = (width - iw * s) / 2f
        val dy = -(ih * s - height) * bias
        imageMatrix = android.graphics.Matrix().apply {
            setScale(s, s)
            postTranslate(dx, dy)
        }
    }
}

@Composable
fun SectionHeader(
    title: String,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(title, 19, appColors().text, true)
        Spacer(Modifier.weight(1f))
        if (action != null) {
            T(action, 14, appColors().accent, true, modifier = Modifier.clickable { onAction() })
        }
    }
}

@Composable
fun FilterChips(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        options.forEach { (id, label) ->
            val on = id == selected
            Box(
                modifier = Modifier
                    .padding(end = 6.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (on) appColors().tint else appColors().surface)
                    .clickable { onSelect(id) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                T(label, 14, if (on) appColors().accent else appColors().text2, on)
            }
        }
    }
}

@Composable
fun SeriesGrid(
    items: List<Series>,
    onOpen: (Series) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    state: LazyGridState? = null,
    onNearEnd: () -> Unit = {},
) {
    val gridState = state ?: rememberLazyGridState()
    val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
    LaunchedEffect(lastVisible, items.size) {
        if (items.isNotEmpty() && lastVisible >= items.size - 4) onNearEnd()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        modifier = modifier.fillMaxSize(),
        state = gridState,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(items) { _, s ->
            SeriesCard(s, onOpen)
        }
    }
}

@Composable
fun SeriesCard(s: Series, onOpen: (Series) -> Unit) {
    Column(modifier = Modifier.clickable { onOpen(s) }) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(12.dp))
                .background(appColors().surface2),
        ) {
            PosterImage(s.cover, Modifier.fillMaxSize())
            if (s.rank > 0 && s.showRank) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (s.rank <= 3) appColors().gold else appColors().surface.copy(alpha = 0.8f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) { T("${s.rank}", 12, if (s.rank <= 3) Color(0xFF14200B) else appColors().text, true) }
            }
        }
        T(
            s.title ?: "", 14, appColors().text, true, maxLines = Ui.cardTitleLines,
            modifier = Modifier.padding(top = 6.dp),
        )
        val meta = buildString {
            if (s.episodeCount > 0) append(s.epText())
            if (s.playText().isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(s.playText())
            }
        }
        if (meta.isNotEmpty()) T(meta, 12, appColors().text3, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
fun LoadingHint(text: String = "加载中…") {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        T(text, 13, appColors().text3, align = TextAlign.Center)
    }
}

@Composable
fun Backdrop(url: String?, height: Int = 220, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxWidth().height(height.dp)) {
        PosterImage(url, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, appColors().bg))))
    }
}

/** lvguo-mobile 的液态底色：两团柔和的环境光，让玻璃控件有透光层次。 */
@Composable
fun AmbientBg(content: @Composable () -> Unit) {
    val c = appColors()
    Box(Modifier.fillMaxSize().background(c.bg)) {
        Box(
            Modifier
                .size(340.dp)
                .offset(x = (-80).dp, y = (-110).dp)
                .clip(RoundedCornerShape(170.dp))
                .background(
                    Brush.radialGradient(
                        listOf(
                            c.primary.copy(alpha = 0.17f),
                            Color.Transparent,
                        )
                    )
                ),
        )
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .size(300.dp)
                .offset(x = 100.dp, y = 90.dp)
                .clip(RoundedCornerShape(150.dp))
                .background(
                    Brush.radialGradient(
                        listOf(
                            Color(0xFF3B9EF5).copy(alpha = 0.13f),
                            Color.Transparent,
                        )
                    )
                ),
        )
        content()
    }
}

/** 顶部渐进遮罩：标题/胶囊压在内容上仍清晰，下沿自然消融。 */
@Composable
fun TopFade(height: Int = 100, alpha: Float = 0.9f) {
    val bg = appColors().bg
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .background(
                Brush.verticalGradient(
                    listOf(bg.copy(alpha), bg.copy(alpha * 0.48f), Color.Transparent),
                    endY = height * 2f,
                )
            ),
    )
}

/** lvguo-mobile 同款海报卡：3:4.05 海报 + TOP 徽章 + 集数角标 + 单行标题/副标题。onLongPress 用于观看历史长按删除。 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun PosterCardM(s: Series, rank: Int? = null, onOpen: (Series) -> Unit, onLongPress: (() -> Unit)? = null) {
    val c = appColors()
    val click = if (onLongPress != null) {
        Modifier.combinedClickable(onClick = { onOpen(s) }, onLongClick = onLongPress)
    } else {
        Modifier.clickable { onOpen(s) }
    }
    Column(click) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.7407f)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surface2),
        ) {
            PosterImage(s.cover, Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color(0x61000000)))
                ),
            )
            if (s.episodeCount > 0) {
                Box(
                    Modifier.align(Alignment.BottomStart).padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0x85000000))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) { T("${s.episodeCount}集", 9, Color.White, true) }
            }
            if (rank != null) {
                Box(
                    Modifier.align(Alignment.TopStart).padding(5.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            if (rank <= 3) Brush.horizontalGradient(
                                listOf(Color(0xFFFF7A3D), Color(0xFFE63E6D))
                            ) else Brush.horizontalGradient(listOf(Color(0x8E000000), Color(0x8E000000)))
                        )
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) { T("TOP${rank + 1}", 9, Color.White, true) }
            }
        }
        Spacer(Modifier.height(5.dp))
        T(s.title?.ifEmpty { "未命名剧集" } ?: "未命名剧集", 12, c.text, true, maxLines = 1)
        val sub = buildString {
            if (s.playText().isNotEmpty()) append(s.playText())
            else if (s.episodeCount > 0) append("全${s.episodeCount}集")
            else if (!s.category.isNullOrEmpty()) append(s.category)
        }
        if (sub.isNotEmpty()) Spacer(Modifier.height(1.dp))
        if (sub.isNotEmpty()) T(sub, 10, c.text2, maxLines = 1)
    }
}

/** 三列海报网格，对应 lvguo-mobile 的 0.56 childAspectRatio。 */
@Composable
fun PosterGridM(
    items: List<Series>,
    onOpen: (Series) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyGridState? = null,
    ranks: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(14.dp, 12.dp, 14.dp, 100.dp),
    onNearEnd: () -> Unit = {},
) {
    val gridState = state ?: rememberLazyGridState()
    val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
    LaunchedEffect(lastVisible, items.size) {
        if (items.isNotEmpty() && lastVisible >= items.size - 6) onNearEnd()
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxSize(),
        state = gridState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items) { i, s -> PosterCardM(s, if (ranks && i < 30) i else null, onOpen) }
    }
}

