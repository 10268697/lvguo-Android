package ink.pengfei.lvguo.ui.compose

import android.widget.Toast
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ink.pengfei.lvguo.model.Series
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.store.Store
import ink.pengfei.lvguo.ui.AppIcons
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppSettings
import top.yukonga.miuix.kmp.symbol.Symbol
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import kotlinx.coroutines.launch

/** 时段问候语（对应 lvguo-mobile 的 _greeting）。 */
private fun greeting(): String {
    val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    return when {
        h < 6 -> "夜深了"
        h < 11 -> "早上好"
        h < 14 -> "中午好"
        h < 18 -> "下午好"
        else -> "晚上好"
    }
}

/** 我的页：照搬 lvguo-mobile me_page——问候语+设置圆钮、开放式个人区、三栏切换条、横滑三列海报墙。 */
@Composable
fun MeScreen(
    onLogin: () -> Unit,
    onOpen: (Series) -> Unit,
    onSettings: () -> Unit,
) {
    val c = appColors()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val logged = remember { mutableStateOf(Session.loggedIn()) }
    val profile = remember { mutableStateOf(Session.profile()) }
    val history = remember { mutableStateListOf<Store.Item>() }
    val favorites = remember { mutableStateListOf<Store.Item>() }
    val reservations = remember { mutableStateListOf<Account.Entry>() }
    val pager = rememberPagerState(pageCount = { 3 })
    val tab = pager.currentPage
    val confirmLogout = remember { mutableStateOf(false) }
    val deleteTarget = remember { mutableStateOf<Store.Item?>(null) }
    val gridStates = remember { listOf(LazyGridState(), LazyGridState(), LazyGridState()) }

    fun renderLocal() {
        val h = Store.history()
        val f = Store.favorites()
        uiPost {
            history.clear(); history.addAll(h.take(60))
            favorites.clear(); favorites.addAll(f.take(60))
        }
    }

    fun loadReservations() {
        if (!Session.loggedIn()) {
            uiPost { reservations.clear() }
            return
        }
        runIo {
            val on = try { Account.reservations(true).items } catch (ignored: Exception) { emptyList<Account.Entry>() }
            val up = try { Account.reservations(false).items } catch (ignored: Exception) { emptyList<Account.Entry>() }
            uiPost {
                if (Session.loggedIn()) {
                    reservations.clear(); reservations.addAll(on); reservations.addAll(up)
                } else reservations.clear()
            }
        }
    }

    DisposableEffect(Unit) {
        renderLocal()
        val storeListener = object : Store.Listener {
            override fun onLibraryChanged() = renderLocal()
        }
        val sessionListener = Runnable {
            uiPost {
                logged.value = Session.loggedIn()
                profile.value = Session.profile()
                loadReservations()
            }
        }
        Store.listen(storeListener)
        Session.listen(sessionListener)
        loadReservations()
        if (Session.loggedIn()) runIo { try { Account.profile() } catch (ignored: Exception) {} }
        onDispose {
            Store.unlisten(storeListener)
            Session.unlisten(sessionListener)
        }
    }

    fun toSeries(h: Store.Item) = Series().apply {
        seriesId = h.seriesId; title = h.title; cover = h.cover; firstVid = h.vid; episodeCount = h.episodeCount
    }

    fun toSeries(e: Account.Entry) = Series().apply {
        seriesId = e.seriesId; title = e.title; cover = e.cover; firstVid = e.vid; episodeCount = e.episodeCount
    }

    val stat = when (tab) {
        0 -> "${history.size}" to "条历史"
        1 -> (if (logged.value) "${favorites.size}" else "—") to "部追剧"
        else -> (if (logged.value) "${reservations.size}" else "—") to "部预约"
    }
    val showTop by remember { derivedStateOf { gridStates[pager.currentPage].firstVisibleItemIndex > 6 } }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        AmbientBg {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    // 顶部行：时段问候语 + 设置玻璃圆钮（对应 _buildOpenProfileHeader 第一段）
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        T(greeting(), 22, c.text, true)
                        Spacer(Modifier.weight(1f))
                        GlassCircleButton(MiuixIcons.Symbol.AppSettings) { onSettings() }
                    }
                    Spacer(Modifier.height(14.dp))
                    // 无卡片横向个人区：头像 + 昵称/ID + 右侧随 Tab 切换的数据
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(58.dp)
                                .clip(CircleShape)
                                .border(
                                    1.6.dp,
                                    if (logged.value) c.accent.copy(alpha = 0.55f) else c.text3.copy(alpha = 0.35f),
                                    CircleShape,
                                )
                                .background(if (logged.value) c.tint else c.surface2)
                                .clickable { if (logged.value) confirmLogout.value = true else onLogin() }
                                .padding(2.5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (profile.value.avatar.isNotEmpty()) {
                                PosterImage(profile.value.avatar, Modifier.fillMaxSize().clip(CircleShape))
                            } else {
                                VectorIcon(AppIcons.Person, c.accent, Modifier.size(26.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            T(
                                if (logged.value && profile.value.name.isNotEmpty()) profile.value.name else "点击登录",
                                19, c.text, true, maxLines = 1,
                                modifier = if (logged.value) Modifier else Modifier.clickable { onLogin() },
                            )
                            Spacer(Modifier.height(5.dp))
                            if (logged.value && profile.value.uid.isNotEmpty()) {
                                Row(
                                    Modifier.clickable {
                                        clipboard.setText(AnnotatedString(profile.value.uid))
                                        Toast.makeText(ctx, "已复制 ID：${profile.value.uid}", Toast.LENGTH_SHORT).show()
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    T("ID ${profile.value.uid}", 12, c.text2, maxLines = 1)
                                    Spacer(Modifier.width(3.dp))
                                    VectorIcon(AppIcons.Copy, c.text3, Modifier.size(11.dp))
                                }
                            } else if (!logged.value) {
                                T("立即登录 ›", 13, c.accent, true, modifier = Modifier.clickable { onLogin() })
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            T(stat.first, 20, c.text, true)
                            T(stat.second, 11, c.text2, modifier = Modifier.padding(top = 3.dp))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    // 三栏切换条：文字 + 底部短横条指示器（对应 _buildStickyTabBar）
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        listOf("观看历史", "我的追剧", "我的预约").forEachIndexed { i, title ->
                            val on = tab == i
                            val lineWidth by animateDpAsState(if (on) 20.dp else 0.dp, label = "meTabLine")
                            Column(Modifier.clickable { scope.launch { pager.animateScrollToPage(i) } }) {
                                T(title, 14, if (on) c.text else c.text2, on)
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.size(lineWidth, 2.dp).clip(RoundedCornerShape(1.dp)).background(c.accent))
                            }
                        }
                    }
                }
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    when (page) {
                        0 -> if (history.isEmpty()) EmptyView("暂无观看历史")
                        else LibraryGrid(
                            history.map { toSeries(it) }, gridStates[0], onOpen,
                        ) { s -> deleteTarget.value = history.firstOrNull { it.seriesId == s.seriesId } }
                        1 -> if (!logged.value) EmptyView("登录后查看我的追剧", "去登录", onLogin)
                        else if (favorites.isEmpty()) EmptyView("暂无追剧记录")
                        else LibraryGrid(favorites.map { toSeries(it) }, gridStates[1], onOpen)
                        else -> if (!logged.value) EmptyView("登录后查看我的预约", "去登录", onLogin)
                        else if (reservations.isEmpty()) EmptyView("暂无预约剧集")
                        else LibraryGrid(reservations.map { toSeries(it) }, gridStates[2], onOpen)
                    }
                }
            }
        }

        if (showTop) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 96.dp)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(c.surface.copy(alpha = 0.85f))
                    .border(0.6.dp, c.separator.copy(alpha = 0.6f), CircleShape)
                    .clickable { scope.launch { gridStates[pager.currentPage].scrollToItem(0) } },
                contentAlignment = Alignment.Center,
            ) {
                VectorIcon(AppIcons.ArrowUp, c.text, Modifier.size(18.dp))
            }
        }
    }

    if (confirmLogout.value) {
        ConfirmDialog(
            title = "退出登录",
            message = "确定要退出当前账号吗？",
            confirmText = "退出登录",
            onConfirm = {
                confirmLogout.value = false
                Toast.makeText(ctx, "已退出登录", Toast.LENGTH_SHORT).show()
                runIo { try { Session.logout() } catch (ignored: Throwable) {} }
            },
            onDismiss = { confirmLogout.value = false },
        )
    }
    deleteTarget.value?.let { item ->
        ConfirmDialog(
            title = "删除观看记录",
            message = "确定删除《${item.title ?: ""}》的观看历史吗？",
            confirmText = "删除",
            onConfirm = {
                deleteTarget.value = null
                Store.remove("history", item.seriesId)
                Toast.makeText(ctx, "已删除", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { deleteTarget.value = null },
        )
    }
}

/** 三列海报墙（对应 Flutter 的 _buildTabGrid 网格）。 */
@Composable
private fun LibraryGrid(
    items: List<Series>,
    gridState: LazyGridState,
    onOpen: (Series) -> Unit,
    onLongPress: ((Series) -> Unit)? = null,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items) { _, s ->
            val long: (() -> Unit)? = onLongPress?.let { cb -> { cb(s) } }
            PosterCardM(s, null, onOpen, long)
        }
    }
}

/** 空态/未登录占位（对应 Flutter 的 EmptyState）。 */
@Composable
private fun EmptyView(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        T(title, 14, appColors().text3)
        if (action != null && onAction != null) {
            Box(
                Modifier
                    .padding(top = 16.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(appColors().tint)
                    .clickable { onAction() }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            ) { T(action, 14, appColors().accent, true) }
        }
    }
}

/** 顶部右侧玻璃圆钮（对应 lgw.GlassButton.custom 的简化版）。 */
@Composable
private fun GlassCircleButton(icon: ImageVector, onClick: () -> Unit) {
    val c = appColors()
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(c.surface.copy(alpha = 0.72f))
            .border(0.6.dp, c.separator.copy(alpha = 0.6f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) { VectorIcon(icon, c.text, Modifier.size(20.dp)) }
}

/** 玻璃圆钮的 miuix Symbol 图标版（可变字体符号，视觉上比自绘矢量更大更圆润）。 */
@Composable
private fun GlassCircleButton(icon: VariableSymbol, onClick: () -> Unit) {
    val c = appColors()
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(c.surface.copy(alpha = 0.72f))
            .border(0.6.dp, c.separator.copy(alpha = 0.6f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Symbol(
            icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            weight = 1f,
            tint = c.text,
        )
    }
}

/** 退出/删除二次确认框（对应 showGlassDialog 的简版）。 */
@Composable
private fun ConfirmDialog(title: String, message: String, confirmText: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = appColors()
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(c.surface)
                .padding(20.dp),
        ) {
            T(title, 17, c.text, true)
            T(message, 14, c.text2, modifier = Modifier.padding(top = 10.dp))
            Row(
                Modifier.fillMaxWidth().padding(top = 18.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T("取消", 14, c.text2, modifier = Modifier.clickable { onDismiss() }.padding(horizontal = 12.dp, vertical = 6.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFFE5484D))
                        .clickable { onConfirm() }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) { T(confirmText, 14, Color.White, true) }
            }
        }
    }
}
