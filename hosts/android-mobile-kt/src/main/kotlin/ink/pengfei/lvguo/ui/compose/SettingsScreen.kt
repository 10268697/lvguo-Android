package ink.pengfei.lvguo.ui.compose

import android.app.Activity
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.care.RestMode
import ink.pengfei.lvguo.core.CoreUpdateManager
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.update.UpdateManager

/** 设置：主题、播放、弹幕、休息、更新与关于。设置入口在「我的」页内。 */
@Composable
fun SettingsScreen(onBack: () -> Unit, onAbout: () -> Unit) {
    val ctx = LocalContext.current
    val tick = remember { mutableStateOf(0) }

    fun refresh() { tick.value++ }

    // 订阅 tick：写 tick 时本组合重组，选中态/时间段文案立即刷新（不读它写入就无效）
    val rerender = tick.value

    Column(Modifier.fillMaxSize().background(appColors().bg).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            T("‹", 28, appColors().text, true, modifier = Modifier.clickable { onBack() })
            Spacer(Modifier.width(10.dp))
            T("设置", 20, appColors().text, true)
        }

        Group("外观") {
            val modes = listOf("跟随系统" to Ui.MODE_SYSTEM, "浅色" to Ui.MODE_LIGHT, "深色" to Ui.MODE_DARK, "按时间段" to Ui.MODE_SCHEDULE)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                modes.forEach { (label, mode) ->
                    val on = Ui.savedMode() == mode
                    Box(Modifier.weight(1f).padding(end = 6.dp).height(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(if (on) appColors().tint else appColors().surface)
                        .clickable {
                            // 主题切换必须整棵重建：静态调色板不是 Compose 状态，只有 recreate 才能让
                            // Compose 区与 Java View 区同时换肤（旧 Java 壳同款机制）。
                            val wasDark = Ui.isDark
                            Ui.saveMode(mode); Ui.applyTheme(ctx); refresh()
                            if (Ui.isDark != wasDark) (ctx as? Activity)?.recreate()
                        },
                        contentAlignment = Alignment.Center) {
                        T(label, 12, if (on) appColors().accent else appColors().text2, on)
                    }
                }
            }
            val lines = App.prefs().getInt("card_title_lines", 1)
            ChoiceRow("卡片标题行数", listOf("1 行", "2 行", "3 行")[lines - 1], listOf("1 行", "2 行", "3 行")) { i ->
                App.prefs().edit().putInt("card_title_lines", i + 1).apply()
                Ui.loadCardTitleLines(ctx); refresh()
            }
            ChoiceRow("深色时间段", Ui.darkWindowLabel(), listOf("19:00 – 07:00", "20:00 – 08:00", "21:00 – 09:00", "22:00 – 08:00")) { i ->
                val starts = intArrayOf(19 * 60, 20 * 60, 21 * 60, 22 * 60)
                val ends = intArrayOf(7 * 60, 8 * 60, 9 * 60, 8 * 60)
                Ui.saveDarkWindow(starts[i], ends[i]); refresh()
            }
        }

        Group("播放") {
            val resume = App.prefs().getInt("resume_on_launch", 1)
            ChoiceRow("启动续播", listOf("不提示", "弹窗询问", "直接续播")[resume.coerceIn(0, 2)],
                listOf("不提示", "弹窗询问", "直接续播")) { i ->
                App.prefs().edit().putInt("resume_on_launch", i).apply(); refresh()
            }
            val qualities = listOf("360p", "480p", "720p", "1080p")
            val quality = App.prefs().getString("quality", "720p") ?: "720p"
            ChoiceRow("清晰度", quality, qualities) { i ->
                App.prefs().edit().putString("quality", qualities[i]).apply(); refresh()
            }
            SwitchRow("自动播放下一集", App.prefs().getBoolean("autoplay_next", true)) { on ->
                App.prefs().edit().putBoolean("autoplay_next", on).apply(); refresh()
            }
            SwitchRow("倍速锁定", App.prefs().getBoolean("speed_lock", false)) { on ->
                App.prefs().edit().putBoolean("speed_lock", on).apply(); refresh()
            }
        }

        Group("弹幕") {
            SwitchRow("显示弹幕", App.prefs().getBoolean("dm_on", true)) { on ->
                App.prefs().edit().putBoolean("dm_on", on).apply(); refresh()
            }
            // 与播放器共用 DanmakuView 的档位与索引（旧语义 0-3 已废弃），保证两边互通
            val areas = ink.pengfei.lvguo.ui.widget.DanmakuView.AREA_LABELS
            val area = ink.pengfei.lvguo.ui.widget.DanmakuView.areaIndex()
            ChoiceRow("显示区域", areas[area], areas.toList()) { i ->
                App.prefs().edit().putInt("dm_area", i).apply(); refresh()
            }
        }

        Group("休息提醒") {
            SwitchRow("启用休息提醒", RestMode.enabled()) { RestMode.setEnabled(it); refresh() }
            ValueRow("开始时间", RestMode.label(RestMode.startMinute()))
            ValueRow("结束时间", RestMode.label(RestMode.endMinute()))
            ValueRow("提前提醒", RestMode.warnLabel(RestMode.warnSeconds()))
        }

        Group("更新与关于") {
            ValueRow("软件更新", UpdateManager.statusLabel(), modifier = Modifier.clickable { UpdateManager.onItemClick(ctx as Activity) })
            ValueRow("核心更新", CoreUpdateManager.statusLabel(), modifier = Modifier.clickable { CoreUpdateManager.onItemClick(ctx as Activity) })
            ValueRow("关于", "版本 ${App.prefs().getInt("last_seen_app_version", 0)}", modifier = Modifier.clickable { onAbout() })
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
        .clip(RoundedCornerShape(14.dp)).background(appColors().surface).padding(12.dp)) {
        T(title, 14, appColors().accent, true)
        content()
    }
}

@Composable
private fun ValueRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, 14, appColors().text)
        Spacer(Modifier.weight(1f))
        T(value, 13, appColors().text3)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        T(label, 14, appColors().text)
        Spacer(Modifier.weight(1f))
        top.yukonga.miuix.kmp.basic.Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceRow(label: String, value: String, options: List<String>, onPick: (Int) -> Unit) {
    val dialog = remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).clickable { dialog.value = true },
        verticalAlignment = Alignment.CenterVertically) {
        T(label, 14, appColors().text)
        Spacer(Modifier.weight(1f))
        T(value, 13, appColors().text3)
    }
    if (dialog.value) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { dialog.value = false }) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(appColors().surface).padding(16.dp)) {
                T(label, 17, appColors().text, true)
                options.forEachIndexed { i, opt ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp).clickable {
                        onPick(i); dialog.value = false
                    }) { T(opt, 15, if (opt == value) appColors().accent else appColors().text) }
                }
            }
        }
    }
}
