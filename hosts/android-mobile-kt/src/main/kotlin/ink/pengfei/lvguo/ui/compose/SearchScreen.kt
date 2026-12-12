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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.OnlineSearch

/** 搜索：输入即联想，回车/点搜索取结果。 */
@Composable
fun SearchScreen(onOpen: (Series) -> Unit, onBack: () -> Unit) {
    val query = remember { mutableStateOf("") }
    val results = remember { mutableStateListOf<Series>() }
    val words = remember { mutableStateListOf<String>() }
    val searched = remember { mutableStateOf(false) }

    fun search(q: String) {
        if (q.isBlank()) return
        searched.value = true
        results.clear()
        runIo {
            val page = OnlineSearch.page(q, 1)
            uiPost { results.addAll(page.items) }
        }
    }

    Column(Modifier.fillMaxSize().background(appColors().bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            T("‹", 28, appColors().text, true, modifier = Modifier.clickable { onBack() })
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(21.dp)).background(appColors().surface)
                .padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = query.value,
                    onValueChange = { query.value = it },
                    singleLine = true,
                    textStyle = TextStyle(color = appColors().text, fontSize = 15.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (query.value.isEmpty()) T("搜索剧名", 14, appColors().text3)
            }
            Spacer(Modifier.width(8.dp))
            T("搜索", 14, appColors().accent, true, modifier = Modifier.clickable { search(query.value) })
        }
        if (words.isNotEmpty() && !searched.value) {
            T("大家都在搜", 13, appColors().text3, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Row(Modifier.padding(horizontal = 12.dp)) {
                words.take(6).forEach { w ->
                    Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(14.dp)).background(appColors().surface)
                        .clickable { query.value = w; search(w) }.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        T(w, 13, appColors().text2)
                    }
                }
            }
        }
        LaunchedEffect(query.value) {
            val q = query.value.trim()
            if (q.length < 2) { words.clear(); return@LaunchedEffect }
            runIo {
                val suggest = OnlineSearch.suggestRich(q)
                uiPost { words.clear(); words.addAll(suggest.words) }
            }
        }
        Box(Modifier.weight(1f)) {
            if (results.isEmpty() && searched.value) {
                T("没有找到相关短剧", 14, appColors().text3, align = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp))
            } else {
                SeriesGrid(results, onOpen, Modifier.fillMaxSize().padding(horizontal = 14.dp))
            }
        }
    }
}
