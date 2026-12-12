package ink.pengfei.lvguo.ui.compose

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import java.util.UUID

/** 首页：封面看板 + 继续观看 + 频道切换 + 推荐海报墙（滚动到底自动续页）。 */
@Composable
fun HomeScreen(
    onOpen: (Series) -> Unit,
    onSearch: () -> Unit,
) {
    val items = remember { mutableStateListOf<Series>() }
    val history = remember { mutableStateListOf<Store.Item>() }
    val channels = remember { mutableStateListOf<Pair<String, String>>() }
    val loading = remember { mutableStateOf(true) }
    val more = remember { mutableStateOf(true) }
    val channel = remember { mutableStateOf(Browse.CH_RECOMMEND) }
    val cursor = remember { mutableStateOf(0) }
    val session = remember { mutableStateOf(UUID.randomUUID().toString()) }
    val generation = remember { mutableStateOf(0) }
    val seen = remember { mutableSetOf<String>() }

    fun load(reset: Boolean) {
        if (loading.value) return
        loading.value = true
        val token = if (reset) ++generation.value else generation.value
        val offset = if (reset) 0 else cursor.value
        val ch = channel.value
        runIo {
            val result = Browse.forYou(ch, offset)
            uiPost {
                if (token != generation.value) return@uiPost
                loading.value = false
                cursor.value = result.next
                more.value = result.more
                var added = 0
                for (s in result.items) {
                    val id = s.seriesId ?: continue
                    if (seen.add(id)) { items.add(s); added++ }
                }
                if (reset && result.items.isEmpty() && result.more) {
                    // 上游首屏偶发空页：让下一次滚动继续拉，不把 more 关掉
                    more.value = true
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val h = Store.history()
        uiPost { history.addAll(h.take(10)) }
        if (Session.loggedIn()) {
            runIo {
                val list = Browse.feedChannels().map { it[0] to it[1] }
                uiPost { channels.addAll(list) }
            }
        }
        loading.value = false
        load(true)
    }

    Column(Modifier.fillMaxSize().background(appColors().bg)) {
        val first = items.firstOrNull()
        Box(Modifier.fillMaxWidth().height(200.dp)) {
            PosterImage(first?.cover, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, appColors().bg))))
            Row(
                Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(appColors().surface.copy(alpha = 0.66f))
                    .clickable { onSearch() }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) { T("搜索短剧", 14, appColors().text) }
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 16.dp, vertical = 12.dp)) {
                T(first?.title ?: "绿果短剧", 24, appColors().text, true, maxLines = 2)
                val meta = first?.let { buildString { if (it.episodeCount > 0) append(it.epText()); if (it.playText().isNotEmpty()) { if (isNotEmpty()) append(" · "); append(it.playText()) } } } ?: ""
                if (meta.isNotEmpty()) T(meta, 13, appColors().text2)
            }
        }

        if (history.isNotEmpty()) {
            T("继续观看", 17, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            LazyRow(Modifier.fillMaxWidth().height(112.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                items(history) { h ->
                    Column(
                        Modifier.width(78.dp).clickable {
                            val s = Series().apply {
                                seriesId = h.seriesId
                                title = h.title
                                cover = h.cover
                                firstVid = h.vid
                            }
                            onOpen(s)
                        },
                    ) {
                        Box(Modifier.fillMaxWidth().height(82.dp).clip(RoundedCornerShape(10.dp)).background(appColors().surface2)) {
                            PosterImage(h.cover, Modifier.fillMaxSize())
                        }
                        T(h.title ?: "", 12, appColors().text2, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }

        T("为你推荐", 19, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        if (channels.size > 1) {
            FilterChips(channels, channel.value) { next ->
                if (next != channel.value) {
                    channel.value = next
                    items.clear(); seen.clear(); cursor.value = 0; more.value = true; loading.value = false
                    load(true)
                }
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
            SeriesGrid(
                items = items,
                onOpen = onOpen,
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                onNearEnd = { if (!loading.value && more.value) load(false) },
            )
        }
        Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
            when {
                loading.value -> T("加载中…", 13, appColors().text3)
                !more.value -> T("没有更多了", 13, appColors().text3)
                else -> T("上滑加载更多", 12, appColors().text3, modifier = Modifier.clickable { load(false) })
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
