package ink.pengfei.lvguo.ui.compose

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.PlayerActivity
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.model.Episode
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.store.Store

/** 详情：封面 + 简介 + 剧集表 + 开始/继续播放。播放复用现有 Java 播放器（View 层）。 */
@Composable
fun DetailScreen(
    seriesId: String,
    cover: String? = null,
    title: String? = null,
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val detail = remember { mutableStateOf<Repo.Detail?>(null) }
    val failed = remember { mutableStateOf(false) }
    val favorite = remember { mutableStateOf(Store.isFavorite(seriesId)) }

    LaunchedEffect(seriesId) {
        runIo {
            val d = try { Repo.detail(seriesId) } catch (e: Throwable) { null }
            uiPost { detail.value = d; failed.value = d == null }
        }
    }

    Column(Modifier.fillMaxSize().background(appColors().bg).verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().height(230.dp).clip(RoundedCornerShape(1.dp))) {
            PosterImage(detail.value?.cover ?: cover, Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                listOf(
                    androidx.compose.ui.graphics.Color.Transparent,
                    appColors().bg.copy(alpha = 0.55f),
                    appColors().bg,
                ),
            )))
            T("‹", 30, androidx.compose.ui.graphics.Color.White, true,
                modifier = Modifier.padding(12.dp).clip(RoundedCornerShape(20.dp))
                    .background(appColors().surface.copy(alpha = 0.6f))
                    .clickable { onBack() }.padding(horizontal = 12.dp, vertical = 2.dp))
        }
        val d = detail.value
        if (d == null && failed.value) {
            T("详情加载失败", 15, appColors().text2, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
        } else if (d == null) {
            T("加载中…", 14, appColors().text3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
        } else {
            T(d.title.ifEmpty { title ?: "" }, 22, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp))
            val meta = buildString {
                if (d.rating.isNotEmpty()) append("评分 ${d.rating}")
                if (d.episodeCount > 0) { if (isNotEmpty()) append(" · "); append("全${d.episodeCount}集") }
                if (d.heatText.isNotEmpty()) { if (isNotEmpty()) append(" · "); append(d.heatText) }
            }
            if (meta.isNotEmpty()) T(meta, 13, appColors().text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            if (d.intro.isNotEmpty()) T(d.intro, 14, appColors().text2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp), maxLines = 3)

            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Box(Modifier.height(44.dp).weight(1f).clip(RoundedCornerShape(22.dp)).background(appColors().primary)
                    .clickable { play(ctx, seriesId, d, null) }, contentAlignment = Alignment.Center) {
                    T("开始播放", 16, appColors().text, true)
                }
                Spacer(Modifier.width(12.dp))
                Box(Modifier.height(44.dp).width(88.dp).clip(RoundedCornerShape(22.dp)).background(appColors().surface)
                    .clickable {
                        Store.toggleFavorite(seriesId, d.title, d.cover, d.episodes.firstOrNull()?.vid)
                        favorite.value = Store.isFavorite(seriesId)
                    }, contentAlignment = Alignment.Center) {
                    T(if (favorite.value) "已收藏" else "收藏", 15, if (favorite.value) appColors().accent else appColors().text)
                }
            }

            if (d.episodes.isNotEmpty()) {
                T("选集", 18, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(5),
                    modifier = Modifier.fillMaxWidth().height(320.dp).padding(horizontal = 12.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                ) {
                    items(d.episodes.size) { i ->
                        val ep = d.episodes[i]
                        val watched = Store.watched(seriesId)
                        val done = watched != null && watched.episodeIndex > i
                        Box(
                            Modifier.height(44.dp).clip(RoundedCornerShape(8.dp))
                                .background(if (done) appColors().surface2 else appColors().surface)
                                .clickable { play(ctx, seriesId, d, ep) },
                            contentAlignment = Alignment.Center,
                        ) { T("${ep.index}", 14, if (done) appColors().text3 else appColors().text) }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun play(ctx: Context, seriesId: String, d: Repo.Detail, ep: Episode?) {
    val i = Intent(ctx, PlayerActivity::class.java)
    i.putExtra(PlaybackHostActivity.EXTRA_SERIES, seriesId)
    i.putExtra(PlaybackHostActivity.EXTRA_TITLE, d.title)
    i.putExtra(PlaybackHostActivity.EXTRA_COVER, d.cover)
    i.putExtra(PlaybackHostActivity.EXTRA_INDEX, ep?.index?.minus(1)?.coerceAtLeast(0) ?: 0)
    if (ep != null) {
        i.putExtra(PlaybackHostActivity.EXTRA_VID, ep.vid)
        i.putExtra(PlaybackHostActivity.EXTRA_EPISODE_NO, ep.index)
    }
    ctx.startActivity(i)
}
