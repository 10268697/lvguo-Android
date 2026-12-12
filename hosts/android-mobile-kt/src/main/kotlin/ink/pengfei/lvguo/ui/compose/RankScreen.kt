package ink.pengfei.lvguo.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Repo
import java.util.UUID

/** 榜单：推荐 / 热播 / 新剧三榜切换，滚动到底自动续页。 */
@Composable
fun RankScreen(onOpen: (Series) -> Unit) {
    // FilterChips 的 Pair 是 (id, label)，这里传 ID 在前、显示名在后。
    val boards = listOf(Repo.BOARD_RECOMMEND to "推荐", Repo.BOARD_HOT to "热播", Repo.BOARD_NEW to "新剧")
    val board = remember { mutableStateOf(Repo.BOARD_RECOMMEND) }
    val items = remember { mutableStateListOf<Series>() }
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
        val b = board.value
        runIo {
            val result = Browse.page("all", b, "", offset, session.value)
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

    LaunchedEffect(board.value) {
        items.clear(); seen.clear(); cursor.value = 0; session.value = UUID.randomUUID().toString()
        more.value = true; loading.value = false
        load(true)
    }

    Column(Modifier.fillMaxSize().background(appColors().bg)) {
        FilterChips(boards, board.value) { next ->
            if (next != board.value) board.value = next
        }
        androidx.compose.foundation.layout.Box(Modifier.weight(1f)) {
            SeriesGrid(
                items = items,
                onOpen = onOpen,
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                onNearEnd = { if (!loading.value && more.value) load(false) },
            )
        }
        Box(Modifier.fillMaxWidth().padding(8.dp)) {
            if (loading.value) T("加载中…", 13, appColors().text3)
        }
    }
}
