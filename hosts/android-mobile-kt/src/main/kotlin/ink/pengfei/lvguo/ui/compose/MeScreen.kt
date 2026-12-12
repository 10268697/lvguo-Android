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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store

/** 我的：账号资料、登录入口、观看历史、收藏与设置入口（设置已并入本页）。 */
@Composable
fun MeScreen(
    onLogin: () -> Unit,
    onOpen: (Series) -> Unit,
    onSettings: () -> Unit,
    onHistoryAll: () -> Unit,
) {
    val logged = remember { mutableStateOf(Session.loggedIn()) }
    val profile = remember { mutableStateOf(Session.profile()) }
    val history = remember { mutableStateListOf<Store.Item>() }
    val favorites = remember { mutableStateListOf<Store.Item>() }

    fun renderLibrary() {
        val h = Store.history()
        val f = Store.favorites()
        uiPost {
            history.clear(); history.addAll(h.take(12))
            favorites.clear(); favorites.addAll(f.take(12))
        }
    }

    LaunchedEffect(Unit) {
        renderLibrary()
        Store.listen(object : Store.Listener {
            override fun onLibraryChanged() = renderLibrary()
        })
        if (Session.loggedIn()) {
            runIo {
                val p = ink.pengfei.lvguo.net.Account.profile()
                uiPost { profile.value = p; logged.value = Session.loggedIn() }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(appColors().bg).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(60.dp).clip(CircleShape).background(appColors().surface2), contentAlignment = Alignment.Center) {
                if (profile.value.avatar.isNotEmpty()) {
                    PosterImage(profile.value.avatar, Modifier.fillMaxSize())
                } else {
                    T((profile.value.name ?: "游").take(1), 26, appColors().accent, true)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                T(if (logged.value && profile.value.name.isNotEmpty()) profile.value.name else "未登录", 18, appColors().text, true)
                val sub = when {
                    logged.value && profile.value.vip -> "会员 · 已同步红果书架"
                    logged.value -> "已登录 · 进度与收藏自动同步"
                    else -> "登录后可同步进度与收藏"
                }
                T(sub, 12, appColors().text3, modifier = Modifier.padding(top = 4.dp))
            }
        }

        if (!logged.value) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(14.dp)).background(appColors().tint)
                    .clickable { onLogin() }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    T("登录红果", 16, appColors().accent, true)
                    T("扫码登录，同步进度与收藏", 12, appColors().text2, modifier = Modifier.padding(top = 3.dp))
                }
                T("去登录 →", 14, appColors().accent, true)
            }
        }

        Spacer(Modifier.height(16.dp))
        T("观看历史", 19, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp))
        if (history.isEmpty()) {
            T("暂无观看记录", 13, appColors().text3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(20.dp))
        } else {
            history.take(6).forEach { h ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onOpen(Series().apply { seriesId = h.seriesId; title = h.title; cover = h.cover; firstVid = h.vid })
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(8.dp)).background(appColors().surface2)) {
                        PosterImage(h.cover, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        T(h.title ?: "", 14, appColors().text, true, maxLines = 1)
                        val ep = if (h.episodeCount > 0) "看到 ${h.lastEpisode}/${h.episodeCount} 集" else "看到第 ${h.lastEpisode} 集"
                        T(ep, 12, appColors().text3, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
            T("查看全部", 13, appColors().accent, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).clickable { onHistoryAll() })
        }

        Spacer(Modifier.height(12.dp))
        T("我的收藏", 19, appColors().text, true, modifier = Modifier.padding(horizontal = 16.dp))
        if (favorites.isEmpty()) {
            T("暂无收藏", 13, appColors().text3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(20.dp))
        } else {
            favorites.take(6).forEach { f ->
                Row(
                    Modifier.fillMaxWidth().clickable {
                        onOpen(Series().apply { seriesId = f.seriesId; title = f.title; cover = f.cover; firstVid = f.vid })
                    }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(48.dp, 64.dp).clip(RoundedCornerShape(8.dp)).background(appColors().surface2)) {
                        PosterImage(f.cover, Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.width(12.dp))
                    T(f.title ?: "", 14, appColors().text, true, maxLines = 1)
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
                .clickable { onSettings() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            T("设置", 16, appColors().text, true)
            Spacer(Modifier.weight(1f))
            T("›", 20, appColors().text3)
        }
        Spacer(Modifier.height(24.dp))
    }
}
