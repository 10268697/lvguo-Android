package ink.pengfei.lvguo.ui.compose

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Repo
import org.json.JSONObject
import java.util.UUID

private data class FilterGroup(val name: String, val options: List<Pair<String, String>>, val selected: String = "")

/** 分类：1:1 照抄 lvguo-mobile——标题 + 纯文字多行筛选（随列表滚走）+ 三列结果海报墙。 */
@Composable
fun CategoryScreen(onOpen: (Series) -> Unit) {
    val c = appColors()
    val items = remember { mutableStateListOf<Series>() }
    val groups = remember { mutableStateListOf<FilterGroup>() }
    val selected = remember { mutableStateOf(JSONObject()) }
    val loading = remember { mutableStateOf(false) }
    val more = remember { mutableStateOf(true) }
    val cursor = remember { mutableStateOf(0) }
    val session = remember { mutableStateOf(UUID.randomUUID().toString()) }
    val generation = remember { mutableStateOf(0) }
    val seen = remember { mutableSetOf<String>() }
    val grid = rememberLazyGridState()

    fun load(reset: Boolean) {
        if (loading.value) return
        loading.value = true
        val token = if (reset) ++generation.value else generation.value
        val offset = if (reset) 0 else cursor.value
        val sel = selected.value
        runIo {
            val result = try {
                Browse.categoryPage("all", Repo.BOARD_RECOMMEND, sel, offset, session.value)
            } catch (ignored: Exception) { null }
            uiPost {
                if (token != generation.value) return@uiPost
                loading.value = false
                if (result == null) return@uiPost
                cursor.value = result.next
                more.value = result.more
                for (s in result.items) {
                    val id = s.seriesId ?: continue
                    if (seen.add(id)) items.add(s)
                }
            }
        }
    }

    fun restart() {
        items.clear(); seen.clear(); cursor.value = 0
        more.value = true; loading.value = false
        load(true)
    }

    LaunchedEffect(Unit) {
        runIo {
            val data = Browse.categoryOptions("all")
            val list = mutableListOf<FilterGroup>()
            val rows = data?.optJSONArray("boards")?.optJSONObject(0)?.optJSONArray("groups")
            if (rows != null) {
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val opts = row.optJSONArray("items") ?: continue
                    val pairs = mutableListOf("" to "全部")
                    for (k in 0 until opts.length()) {
                        val opt = opts.optJSONObject(k) ?: continue
                        pairs.add(opt.optString("id") to opt.optString("label"))
                    }
                    list.add(FilterGroup(row.optString("name"), pairs))
                }
            }
            uiPost {
                groups.addAll(list)
                loading.value = false
                load(true)
            }
        }
    }

    val lastVisible = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
    LaunchedEffect(lastVisible, items.size) {
        if (items.isNotEmpty() && lastVisible >= items.size - 4 && !loading.value && more.value) load(false)
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        AmbientBg {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                state = grid,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 0.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 「分类」标题 + 筛选行一起随列表自然滚动收起，不再固定占位
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth().height(30.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            T("分类", 20, c.text, true)
                            Spacer(Modifier.weight(1f))
                            if (selected.value.length() > 0) {
                                T(
                                    "重置 (${selected.value.length()})", 12, c.accent, true,
                                    modifier = Modifier.clickable {
                                        selected.value = JSONObject()
                                        groups.indices.forEach { groups[it] = groups[it].copy(selected = "") }
                                        restart()
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        groups.forEachIndexed { index, group ->
                            FilterRow(group) { id ->
                                val next = JSONObject(selected.value.toString())
                                if (id.isEmpty()) next.remove(group.name) else next.put(group.name, id)
                                selected.value = next
                                groups[index] = group.copy(selected = id)
                                restart()
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                }

                itemsIndexed(items) { i, s -> PosterCardM(s, null, onOpen) }

                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                        when {
                            loading.value && items.isNotEmpty() -> T("加载中…", 12, c.text3)
                            !more.value && items.isNotEmpty() -> T("已经到底了", 11, c.text3)
                            else -> Spacer(Modifier.height(12.dp))
                        }
                    }
                }
            }
        }
        if (loading.value && items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                T("加载中…", 13, c.text3)
            }
        } else if (items.isEmpty() && groups.isNotEmpty()) {
            Box(Modifier.fillMaxSize().padding(top = 160.dp), contentAlignment = Alignment.TopCenter) {
                T("暂无符合条件的剧集", 13, c.text3)
            }
        }
    }
}

/** TV/PC 风格纯文字筛选行：左侧固定两字标题 + 竖线 + 默认「全部」起头 + 选中文字高亮（无气泡）。 */
@Composable
private fun FilterRow(group: FilterGroup, onSelect: (String) -> Unit) {
    val c = appColors()
    val title = remember(group.name) { shortRowTitle(group.name) }
    Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
        T(title, 12, c.text3, true, maxLines = 1, modifier = Modifier.width(30.dp))
        Box(Modifier.width(0.7.dp).height(12.dp).background(c.separator.copy(alpha = 0.7f)))
        LazyRow(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(group.options.size) { i ->
                val (id, label) = group.options[i]
                val on = if (i == 0) (group.selected.isEmpty() || group.selected == id) else group.selected == id
                T(
                    if (i == 0) "全部" else label, 13,
                    if (on) c.accent else c.text2,
                    on,
                    maxLines = 1,
                    modifier = Modifier
                        .padding(end = 14.dp)
                        .clickable { onSelect(id) },
                )
            }
        }
    }
}

/** 行标题取前两个字（去掉冒号），与 lvguo-mobile 的 _shortRowTitle 一致。 */
private fun shortRowTitle(raw: String): String {
    val clean = raw.trim().replace(":", "").replace("：", "")
    if (clean.length >= 2) return clean.substring(0, 2)
    return clean.ifEmpty { "题材" }
}
