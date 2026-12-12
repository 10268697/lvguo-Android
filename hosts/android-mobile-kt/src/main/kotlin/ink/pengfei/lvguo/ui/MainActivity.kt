package ink.pengfei.lvguo.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.PlayerActivity
import ink.pengfei.lvguo.PlaybackHostActivity
import ink.pengfei.lvguo.core.CoreUpdateManager
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.compose.AppTheme
import ink.pengfei.lvguo.ui.compose.CategoryScreen
import ink.pengfei.lvguo.ui.compose.DetailScreen
import ink.pengfei.lvguo.ui.compose.HomeScreen
import ink.pengfei.lvguo.ui.compose.MeScreen
import ink.pengfei.lvguo.ui.compose.RankScreen
import ink.pengfei.lvguo.ui.compose.SearchScreen
import ink.pengfei.lvguo.ui.compose.SettingsScreen
import ink.pengfei.lvguo.ui.compose.T
import ink.pengfei.lvguo.ui.compose.appColors
import ink.pengfei.lvguo.ui.compose.runIo
import ink.pengfei.lvguo.ui.compose.uiPost
import ink.pengfei.lvguo.update.UpdateManager
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationBar
import top.yukonga.miuix.kmp.glass.GlassNavigationItem

private enum class Overlay { NONE, DETAIL, SEARCH, SETTINGS, ABOUT, HISTORY }

/** Compose + miuix 主壳：玻璃底栏 5 项（首页/刷剧/榜单/分类/我的），设置入口在「我的」页内。 */
class MainActivity : ComponentActivity() {
    private var tab by mutableStateOf(0)
    private var overlay by mutableStateOf(Overlay.NONE)
    private var detail by mutableStateOf(Triple("", null as String?, null as String?))
    private var lastBackAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 主题切换走 Activity.recreate()，恢复 tab / overlay 让用户停在原页面（如设置页）看到换肤效果
        if (savedInstanceState != null) {
            tab = savedInstanceState.getInt("tab", 0)
            overlay = Overlay.entries.firstOrNull { it.name == savedInstanceState.getString("overlay") } ?: Overlay.NONE
        }
        Ui.applyTheme(this)
        Ui.applyEdgeToEdge(this)
        if (ink.pengfei.lvguo.care.RestMode.enforce(this)) return
        try { UpdateManager.cleanup(this) } catch (ignored: Throwable) {}
        CoreUpdateManager.cleanup(this)
        if (App.prefs().getBoolean("usage_consent", false)) enterApplication()
        else ink.pengfei.lvguo.ui.widget.UsageConsent.show(this) { enterApplication() }
    }

    private fun enterApplication() {
        setContent { AppMain() }
        window.decorView.post {
            StartupGate.drawn()
            runIo { Browse.preloadFilters() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putString("overlay", overlay.name)
    }

    override fun onResume() {
        super.onResume()
        Ui.applyTheme(this)
        Ui.applyEdgeToEdge(this)
        if (App.prefs().getBoolean("usage_consent", false) && !ink.pengfei.lvguo.care.RestMode.enforce(this)) {
            window.decorView.post {
                try { UpdateManager.onHomeResume(this) } catch (ignored: Throwable) {}
                try { CoreUpdateManager.onHomeResume(this) } catch (ignored: Throwable) {}
            }
            if (Session.loggedIn()) {
                ink.pengfei.lvguo.net.LibrarySync.keepAliveIfStale()
                ink.pengfei.lvguo.net.LibrarySync.pull()
            }
        }
    }

    @Composable
    private fun AppMain() {
        AppTheme {
            // 玻璃底栏需要采样此层的内容：把主内容录进 LayerBackdrop，GlassNavigationBar 会实时模糊它。
            val navBackdrop = rememberLayerBackdrop()
            Box(Modifier.fillMaxSize().background(appColors().bg).layerBackdrop(navBackdrop)) {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        when (overlay) {
                            Overlay.DETAIL -> DetailScreen(
                                seriesId = detail.first, cover = detail.second, title = detail.third,
                                onBack = { overlay = Overlay.NONE },
                            )
                            Overlay.SEARCH -> SearchScreen(
                                onOpen = { openDetail(it) },
                                onBack = { overlay = Overlay.NONE },
                            )
                            Overlay.SETTINGS -> SettingsScreen(
                                onBack = { overlay = Overlay.NONE },
                                onAbout = { overlay = Overlay.ABOUT },
                            )
                            Overlay.ABOUT -> AboutScreen(onBack = { overlay = Overlay.SETTINGS })
                            Overlay.HISTORY -> HistoryScreen(onOpen = { openDetail(it) }, onBack = { overlay = Overlay.NONE })
                            Overlay.NONE -> when (tab) {
                                0 -> HomeScreen(
                                    onOpen = { openDetail(it) },
                                    onSearch = { overlay = Overlay.SEARCH },
                                    onRank = { overlay = Overlay.NONE; tab = 2 },
                                    onCategory = { overlay = Overlay.NONE; tab = 3 },
                                )
                                1 -> FeedEntry()
                                2 -> RankScreen(onOpen = { openDetail(it) })
                                3 -> CategoryScreen(onOpen = { openDetail(it) })
                                else -> MeScreen(
                                    onLogin = { startActivity(Intent(this@MainActivity, LoginActivity::class.java)) },
                                    onOpen = { openDetail(it) },
                                    onSettings = { overlay = Overlay.SETTINGS },
                                )
                            }
                        }
                    }
                    val labels = listOf("首页", "刷剧", "榜单", "分类", "我的")
                    val icons = listOf(AppIcons.Home, AppIcons.Feed, AppIcons.Rank, AppIcons.Grid, AppIcons.Me)
                    GlassNavigationBar(
                        items = labels.mapIndexed { i, label -> GlassNavigationItem(icon = icons[i], label = label) },
                        selectedIndex = tab,
                        onSelect = { index ->
                            if (index == 1) startFeed()
                            else { overlay = Overlay.NONE; tab = index }
                        },
                        backdrop = navBackdrop,
                        selectedColor = appColors().primary,
                        unselectedColor = appColors().text3,
                    )
                }
            }
        }
        BackHandler(enabled = true) {
            when {
                overlay != Overlay.NONE -> overlay = Overlay.NONE
                tab != 0 -> tab = 0
                System.currentTimeMillis() - lastBackAt < 2000 -> finish()
                else -> {
                    lastBackAt = System.currentTimeMillis()
                    Toast.makeText(this@MainActivity, "再按一次退出", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun openDetail(s: Series) {
        detail = Triple(s.seriesId ?: "", s.cover, s.title)
        overlay = Overlay.DETAIL
    }

    private fun startFeed() {
        val i = Intent(this, PlayerActivity::class.java)
        i.putExtra(PlaybackHostActivity.EXTRA_FEED, true)
        startActivity(i)
    }

    @Composable
    private fun FeedEntry() {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                T("刷剧模式", 20, appColors().text, true)
                T("一部接一部，沉浸式连续播放", 13, appColors().text3, modifier = Modifier.padding(top = 8.dp))
                androidx.compose.foundation.layout.Box(
                    Modifier.padding(top = 20.dp).clip(RoundedCornerShape(22.dp)).background(appColors().primary)
                        .clickable { startFeed() }.padding(horizontal = 28.dp, vertical = 12.dp),
                ) { T("开始刷剧", 16, appColors().text, true) }
            }
        }
    }

    @Composable
    private fun AboutScreen(onBack: () -> Unit) {
        Column(Modifier.fillMaxSize().background(appColors().bg)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                T("‹", 28, appColors().text, true, modifier = Modifier.clickable { onBack() })
                Spacer(Modifier.width(10.dp))
                T("关于", 20, appColors().text, true)
            }
            T("绿果短剧 · Kotlin/Compose 版", 17, appColors().text, true, modifier = Modifier.padding(16.dp))
            T(
                "仅供个人学习与技术研究使用。内容来自公开接口，请遵守当地法律法规。",
                13, appColors().text2, modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }

    @Composable
    private fun HistoryScreen(onOpen: (Series) -> Unit, onBack: () -> Unit) {
        val items = remember { mutableStateOf(Store.history().toList()) }
        Column(Modifier.fillMaxSize().background(appColors().bg)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                T("‹", 28, appColors().text, true, modifier = Modifier.clickable { onBack() })
                Spacer(Modifier.width(10.dp))
                T("观看历史", 20, appColors().text, true)
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                if (items.value.isEmpty()) {
                    T("暂无观看记录", 14, appColors().text3, align = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp))
                } else items.value.forEach { h ->
                    Row(Modifier.fillMaxWidth().clickable {
                        onOpen(Series().apply { seriesId = h.seriesId; title = h.title; cover = h.cover; firstVid = h.vid })
                    }.padding(vertical = 10.dp)) {
                        T(h.title ?: "", 14, appColors().text, maxLines = 1)
                        Spacer(Modifier.weight(1f))
                        T("${h.lastEpisode}集", 12, appColors().text3)
                    }
                }
            }
        }
        uiPost { }
    }
}
