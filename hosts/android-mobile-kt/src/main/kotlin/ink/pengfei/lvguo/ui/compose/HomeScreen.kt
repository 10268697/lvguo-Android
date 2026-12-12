package ink.pengfei.lvguo.ui.compose

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Repo
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.AppIcons
import java.util.UUID

/**
 * 首页：1:1 照抄 lvguo-mobile 的版式——电影感轮播精选 + 继续观看横轨 + 热播剧场三列海报流。
 */
@Composable
fun HomeScreen(
    onOpen: (Series) -> Unit,
    onSearch: () -> Unit,
    onRank: () -> Unit,
    onCategory: () -> Unit,
) {
    val c = appColors()
    val heroes = remember { mutableStateListOf<Series>() }
    val items = remember { mutableStateListOf<Series>() }
    val history = remember { mutableStateListOf<Store.Item>() }
    val loading = remember { mutableStateOf(false) }
    val more = remember { mutableStateOf(true) }
    val cursor = remember { mutableStateOf(0) }
    val session = remember { mutableStateOf(UUID.randomUUID().toString()) }
    val generation = remember { mutableStateOf(0) }
    val seen = remember { mutableSetOf<String>() }
    val grid = rememberLazyGridState()
    val pager = rememberPagerState(pageCount = { heroes.size.coerceAtLeast(1) })

    fun mergeHot(list: List<Series>) {
        for (s in list) {
            val id = s.seriesId ?: continue
            if (seen.add(id)) items.add(s)
        }
    }

    fun load(reset: Boolean) {
        if (loading.value) return
        loading.value = true
        val token = if (reset) ++generation.value else generation.value
        val offset = if (reset) 0 else cursor.value
        runIo {
            var forYou: Browse.Result? = null
            var hot: Browse.Result? = null
            try { forYou = Browse.forYou(Browse.CH_RECOMMEND, offset, reset) } catch (ignored: Exception) {}
            try { if (reset) hot = Browse.page("all", Repo.BOARD_RECOMMEND, "", 0, "") } catch (ignored: Exception) {}
            uiPost {
                if (token != generation.value) return@uiPost
                loading.value = false
                val f = forYou
                if (f != null) {
                    cursor.value = f.next
                    more.value = f.more
                    mergeHot(f.items)
                }
                hot?.let { h ->
                    heroes.clear()
                    heroes.addAll(h.items.take(5))
                    mergeHot(h.items)
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        val h = Store.history().filter {
            val ep = if (it.episodeIndex > 0) it.episodeIndex else it.lastEpisode
            it.episodeCount <= 0 || ep < it.episodeCount
        }
        uiPost { history.addAll(h.take(8)) }
        load(true)
    }

    // 上滑到底自动加载更多（与 Flutter 版 380px 阈值一致）
    val lastVisible = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
    LaunchedEffect(lastVisible, items.size) {
        if (items.isNotEmpty() && lastVisible >= items.size - 6 && !loading.value && more.value) load(false)
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        AmbientBg {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 0.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 轮播精选大卡（212dp，清晰头图 + 底部渐变文字 + 右下立即播放）
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(88.dp))
                        if (heroes.isNotEmpty()) {
                            Box(Modifier.fillMaxWidth().height(212.dp)) {
                                HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth()) { page ->
                                    val s = heroes.getOrNull(page) ?: heroes[0]
                                    HeroCard(s, page) { onOpen(s) }
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                repeat(heroes.size) { i ->
                                    Box(
                                        Modifier
                                            .padding(horizontal = 3.dp)
                                            .width(if (i == pager.currentPage) 16.dp else 5.dp)
                                            .height(4.5.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(
                                                if (i == pager.currentPage) c.primary else c.text3.copy(alpha = 0.3f)
                                            ),
                                    )
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }

                // 继续观看横向快进轨道
                if (history.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth()) {
                            T(
                                "继续观看", 15, c.text, true,
                                modifier = Modifier.padding(start = 2.dp, end = 2.dp, bottom = 8.dp),
                            )
                            LazyRow(
                                Modifier.fillMaxWidth().height(186.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(history.size) { i -> ContinueCard(history[i]) { onOpen(history[i].toSeries()) } }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }
                }

                // 热播剧场标题栏
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        T("热播剧场", 16, c.text, true)
                        Spacer(Modifier.weight(1f))
                        CapsuleLink("榜单", onRank)
                        Spacer(Modifier.width(6.dp))
                        CapsuleLink("分类", onCategory)
                    }
                }

                // 三列精致海报流 + 下滑自动加载更多
                itemsIndexed(items) { i, s -> PosterCardM(s, if (i < 3) i else null, onOpen) }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        when {
                            loading.value -> T("加载中…", 12, c.text3)
                            !more.value && items.isNotEmpty() -> T("已经到底了", 11, c.text3)
                            else -> Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }

            // 顶部品牌栏：Logo + 绿果 + 圆形搜索，背景渐进消融
            Box {
                TopFade(104, 0.94f)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        painter = painterResource(R.drawable.logo_mark),
                        contentDescription = null,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(9.dp)),
                    )
                    Spacer(Modifier.width(9.dp))
                    T("绿果", 20, c.text, true)
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(c.surface.copy(alpha = 0.72f))
                            .clickable { onSearch() },
                        contentAlignment = Alignment.Center,
                    ) {
                        VectorIcon(AppIcons.Search, c.text, Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCard(s: Series, rank: Int, onOpen: () -> Unit) {
    val c = appColors()
    Box(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 5.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black)
            .clickable { onOpen() },
    ) {
        PosterImage(s.cover, Modifier.fillMaxSize(), verticalBias = 0.28f)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color(0x24000000),
                    0.36f to Color(0x30000000),
                    0.72f to Color(0x9E000000),
                    1f to Color(0xE0000000),
                )
            ),
        )
        Box(
            Modifier.matchParentSize().border(0.8.dp, Color(0x3DFFFFFF), RoundedCornerShape(22.dp)),
        )
        Column(Modifier.fillMaxSize().padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 14.dp)) {
            Row {
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(Brush.horizontalGradient(listOf(Color(0xFFFF7A3D), Color(0xFFE63E6D))))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) { T("今日热播 TOP${rank + 1}", 10, Color.White, true) }
                if (s.episodeCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp))
                            .background(Color(0x6B000000))
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) { T("全${s.episodeCount}集", 10, Color.White, true) }
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    T(s.title ?: "", 18, Color.White, true, maxLines = 1)
                    Spacer(Modifier.height(3.dp))
                    val sub = s.intro?.trim()?.ifEmpty { s.category } ?: s.playText()
                    T(sub, 12, Color(0xCCFFFFFF), maxLines = 1)
                }
                Spacer(Modifier.width(10.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(c.primary)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VectorIcon(AppIcons.Play, c.onAccent, Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                    T("立即播放", 12, c.onAccent, true)
                }
            }
        }
    }
}

@Composable
private fun CapsuleLink(label: String, onClick: () -> Unit) {
    val c = appColors()
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(c.surface2)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(label, 12, c.text2, true)
        VectorIcon(AppIcons.ChevronRight, c.text3, Modifier.size(11.dp))
    }
}

@Composable
private fun ContinueCard(h: Store.Item, onOpen: () -> Unit) {
    val c = appColors()
    val ep = if (h.episodeIndex > 0) h.episodeIndex else h.lastEpisode
    val total = h.episodeCount
    val ratio = if (total > 0) (ep.toFloat() / total).coerceIn(0.08f, 1f) else 0.35f
    Column(
        Modifier.width(106.dp).clickable { onOpen() },
        horizontalAlignment = Alignment.Start,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(142.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surface2),
        ) {
            PosterImage(h.cover, Modifier.fillMaxSize())
            // 底部暗角渐变
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(54.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xC7000000)))),
            )
            T(
                if (total > 0) "第${ep}/${total}集" else "看到第${ep}集",
                10, Color.White, true, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = 7.dp, bottom = 12.dp, end = 34.dp),
            )
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 10.dp)
                    .size(24.dp).clip(CircleShape)
                    .background(c.primary),
                contentAlignment = Alignment.Center,
            ) {
                VectorIcon(AppIcons.Play, c.onAccent, Modifier.size(10.dp))
            }
            // 底部 3dp 进度条
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                    .background(Color(0x38FFFFFF)),
            ) {
                Box(
                    Modifier.fillMaxWidth(ratio).height(3.dp).background(c.primary),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        T(h.title ?: "", 12, c.text, true, maxLines = 1)
        Spacer(Modifier.height(1.dp))
        T("继续观看", 10, c.text3, maxLines = 1)
    }
}

private fun Store.Item.toSeries(): Series = Series().apply {
    seriesId = this@toSeries.seriesId
    title = this@toSeries.title
    cover = this@toSeries.cover
    firstVid = this@toSeries.vid
    episodeCount = this@toSeries.episodeCount
}
