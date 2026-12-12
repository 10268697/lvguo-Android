package ink.pengfei.lvguo.ui.compose

import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
) {
    val ctx = LocalContext.current
    val reqW = remember(ctx) { Ui.dp(ctx, 260f) }
    val reqH = remember(ctx) { Ui.dp(ctx, 340f) }
    AndroidView(
        modifier = modifier,
        factory = {
            ImageView(it).apply {
                scaleType = when (contentScale) {
                    ContentScale.Fit -> ImageView.ScaleType.FIT_CENTER
                    else -> ImageView.ScaleType.CENTER_CROP
                }
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        update = { ImageLoader.load(url, it, reqW, reqH) },
    )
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
