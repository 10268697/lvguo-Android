package ink.pengfei.lvguo.ui.compose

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import kotlinx.coroutines.launch
import java.util.UUID

private val RANK_BOARDS = listOf(
    "ranklist_hot_sc" to "推荐榜",
    "ranklist_hot_play_sc" to "热播榜",
    "ranklist_new_rank_sc" to "新剧榜",
    "ranklist_prestige" to "口碑榜",
    "ranklist_complete_sc" to "完结榜",
    "ranklist_collect_sc" to "必看榜",
    "ranklist_hot_search_sc" to "热搜榜",
)

/** 每个榜单独持有列表与分页状态，左右滑动切榜时互不干扰（对应 Flutter 的 _BoardState）。 */
private class BoardState {
    val items = mutableStateListOf<Series>()
    var loading by mutableStateOf(false)
    var more by mutableStateOf(true)
    var cursor = 0
    var session = UUID.randomUUID().toString()
    var generation = 0
    val seen = mutableSetOf<String>()
}

/** 榜单：照抄 lvguo-mobile——固定标题 + 横滑胶囊榜单项 + 三列 TOP 海报墙，左右滑动切榜。 */
@Composable
fun RankScreen(onOpen: (Series) -> Unit) {
    val c = appColors()
    val boards = remember { RANK_BOARDS }
    val states = remember { boards.associate { it.first to BoardState() } }
    val grids = remember { mutableMapOf<String, LazyGridState>() }
    val pager = rememberPagerState(pageCount = { boards.size })
    val tabState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun load(id: String, reset: Boolean) {
        val st = states[id] ?: return
        if (st.loading) return
        st.loading = true
        val token = if (reset) ++st.generation else st.generation
        val offset = if (reset) 0 else st.cursor
        runIo {
            val result = try {
                Browse.page("all", id, "", offset, st.session)
            } catch (ignored: Exception) { null }
            uiPost {
                if (token != st.generation) return@uiPost
                st.loading = false
                if (result == null) return@uiPost
                if (reset) { st.items.clear(); st.seen.clear() }
                st.cursor = result.next
                st.more = result.more
                for (s in result.items) {
                    val sid = s.seriesId ?: continue
                    if (st.seen.add(sid)) st.items.add(s)
                }
            }
        }
    }

    // 首屏落在「推荐榜」，并预热相邻榜
    LaunchedEffect(Unit) {
        val firstId = boards[pager.currentPage].first
        if (states[firstId]?.items?.isEmpty() != false) load(firstId, true)
        if (pager.currentPage + 1 < boards.size) load(boards[pager.currentPage + 1].first, true)
    }

    // 选中标签自动居中
    LaunchedEffect(pager.currentPage) {
        val target = (pager.currentPage - 2).coerceAtLeast(0)
        tabState.animateScrollToItem(target)
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        AmbientBg {
            Column(Modifier.fillMaxSize()) {
                // 头部按正常流排在网格上方，网格占剩余高度——结构上不可能与海报重叠
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    T("榜单", 21, c.text, true, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                    LazyRow(
                        state = tabState,
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(boards.size) { i ->
                            val (id, label) = boards[i]
                            val on = i == pager.currentPage
                            Box(
                                Modifier
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(if (on) c.primary else c.surface.copy(alpha = 0.8f))
                                    .then(
                                        if (on) Modifier else Modifier.border(
                                            0.6.dp, c.separator.copy(alpha = 0.5f), RoundedCornerShape(15.dp)
                                        )
                                    )
                                    .clickable {
                                        if (!on) {
                                            scope.launch { pager.animateScrollToPage(i) }
                                            if (states[id]?.items?.isEmpty() != false) load(id, true)
                                        }
                                    }
                                    .padding(horizontal = 13.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                T(label, 13, if (on) c.onAccent else c.text.copy(alpha = 0.88f), on)
                            }
                        }
                    }
                }
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxSize(),
                    beyondViewportPageCount = 1,
                ) { page ->
                    val (id, label) = boards[page]
                    val st = states[id] ?: return@HorizontalPager
                    val grid = grids.getOrPut(id) { LazyGridState() }
                    val lastVisible = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    LaunchedEffect(page, lastVisible, st.items.size) {
                        if (st.items.isNotEmpty() && lastVisible >= st.items.size - 6 && !st.loading && st.more) {
                            load(id, false)
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        state = grid,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(st.items) { i, s -> PosterCardM(s, if (i < 30) i else null, onOpen) }
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                                when {
                                    st.loading && st.items.isNotEmpty() -> T("加载中…", 12, c.text3)
                                    st.items.isEmpty() && st.loading -> T("加载中…", 12, c.text3)
                                    st.items.isEmpty() -> T("暂无${label}数据", 12, c.text3)
                                    !st.more -> T("已经到底了", 11, c.text3)
                                    else -> Spacer(Modifier.height(12.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
