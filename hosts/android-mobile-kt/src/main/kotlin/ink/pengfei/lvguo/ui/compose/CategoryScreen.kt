package ink.pengfei.lvguo.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Repo
import org.json.JSONObject
import java.util.UUID

private data class FilterGroup(val name: String, val options: List<Pair<String, String>>, val selected: String = "")

/** 分类：上游 selector 驱动的多组筛选 + 结果海报墙。 */
@Composable
fun CategoryScreen(onOpen: (Series) -> Unit) {
    val items = remember { mutableStateListOf<Series>() }
    val groups = remember { mutableStateListOf<FilterGroup>() }
    val selected = remember { mutableStateOf(JSONObject()) }
    val optionsReady = remember { mutableStateOf(false) }
    val loading = remember { mutableStateOf(true) }
    val more = remember { mutableStateOf(true) }
    val cursor = remember { mutableStateOf(0) }
    val session = remember { mutableStateOf(UUID.randomUUID().toString()) }
    val generation = remember { mutableStateOf(0) }
    val seen = remember { mutableSetOf<String>() }

    fun load(reset: Boolean) {
        if (loading.value) return
        loading.value = true
        val token = if (reset) ++generation.value else generation.value
        val offset = if (reset) 0 else cursor.value
        val sel = selected.value
        runIo {
            val result = Browse.categoryPage("all", Repo.BOARD_RECOMMEND, sel, offset, session.value)
            uiPost {
                if (token != generation.value) return@uiPost
                loading.value = false
                cursor.value = result.next
                more.value = result.more
                for (s in result.items) {
                    val id = s.seriesId ?: continue
                    if (seen.add(id)) items.add(s)
                }
            }
        }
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
            uiPost { groups.addAll(list); optionsReady.value = true; loading.value = false; load(true) }
        }
    }

    Column(Modifier.fillMaxSize().background(appColors().bg)) {
        T(
            "分类", 21, appColors().text, true,
            modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        // 沿用旧版分类页排版：每组一行（左侧组名 + 右侧横向可滚动筛选），三行同时可见。
        Column(
            Modifier.fillMaxWidth().heightIn(max = 168.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
        ) {
            groups.forEachIndexed { index, group ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    T(group.name, 12, appColors().text3, modifier = Modifier.width(48.dp))
                    Row(
                        Modifier.weight(1f).horizontalScroll(rememberScrollState())
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)),
                    ) {
                        group.options.forEach { (id, label) ->
                            val on = id == group.selected
                            Box(
                                modifier = Modifier.padding(end = 6.dp)
                                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                    .background(if (on) appColors().tint else appColors().surface)
                                    .clickable {
                                        val next = JSONObject(selected.value.toString())
                                        if (id.isEmpty()) next.remove(group.name) else next.put(group.name, id)
                                        selected.value = next
                                        groups[index] = group.copy(selected = id)
                                        items.clear(); seen.clear(); cursor.value = 0; more.value = true
                                        loading.value = false
                                        load(true)
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) { T(label, 12, if (on) appColors().accent else appColors().text2, on) }
                        }
                    }
                }
            }
        }
        Box(Modifier.weight(1f)) {
            SeriesGrid(
                items = items,
                onOpen = onOpen,
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                onNearEnd = { if (!loading.value && more.value) load(false) },
            )
        }
        Box(Modifier.fillMaxWidth().padding(8.dp)) {
            if (loading.value) T("加载中…", 13, appColors().text3)
            else if (items.isEmpty()) T(if (optionsReady.value) "暂无相关短剧" else "分类加载失败，请重试", 13, appColors().text3)
        }
    }
}
