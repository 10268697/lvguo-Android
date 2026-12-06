package ink.pengfei.lvguo.ui.page;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import ink.pengfei.lvguo.App;
import ink.pengfei.lvguo.img.ImageLoader;
import ink.pengfei.lvguo.media.VideoCache;
import ink.pengfei.lvguo.net.Session;
import ink.pengfei.lvguo.store.Store;
import ink.pengfei.lvguo.ui.IconView;
import ink.pengfei.lvguo.ui.Page;
import ink.pengfei.lvguo.ui.RootActivity;
import ink.pengfei.lvguo.ui.Ui;
import ink.pengfei.lvguo.ui.widget.DanmakuView;
import ink.pengfei.lvguo.ui.widget.FocusScrollView;
import ink.pengfei.lvguo.ui.widget.TvDialog;
import ink.pengfei.lvguo.ui.widget.TimeDialog;
import ink.pengfei.lvguo.care.RestMode;
import ink.pengfei.lvguo.care.WatchCare;

import java.util.ArrayList;
import java.util.List;

/**
 * 设置（手机版两级结构）：
 * - 一级：本页是一列分类入口（图标 + 标题 + 当前值摘要 + 箭头），如「播放 1080P >」。
 * - 二级：点分类用 host.openList 压栈打开 SectionPage，顶部「返回」+ 该分类的设置项；
 *   系统返回键逐层回退（RootActivity.closeOverlay 的页面栈）。
 * - 设置项枚举仍弹 TvDialog 二级选择框，选完原地刷新数值。
 */
public class SettingsPage extends Page {

    private interface Value { String get(); }
    private interface Action { void run(View row); }
    private static final class Item {
        final String key, label; final Value value; final Action action; final boolean danger;
        Item(String key, String label, Value value, Action action) { this(key, label, value, action, false); }
        Item(String key, String label, Value value, Action action, boolean danger) { this.key = key; this.label = label; this.value = value; this.action = action; this.danger = danger; }
    }
    private static final class Section {
        final String key, title, note; final int icon; final List<Item> items = new ArrayList<>();
        Section(String key, String title, int icon, String note) { this.key = key; this.title = title; this.icon = icon; this.note = note; }
        /** 一级入口右侧的当前值摘要：取第一个设置项的当前值。 */
        String summary() { return items.isEmpty() || items.get(0).value == null ? "" : items.get(0).value.get(); }
    }

    private static final String[] QUALITIES = {"1080p", "720p", "540p", "480p", "360p"};
    private static final String[] QUALITY_LABEL = {"1080P 超清", "720P 高清", "540P 标清", "480P 流畅", "360P 省流"};
    private static final String[] THEME_LABEL = {"跟随系统", "浅色", "深色", "按时间段"};
    private static final String[] RESUME_LABEL = {"询问", "直接继续", "不提示"};

    private final List<Section> sections = new ArrayList<>();
    private final List<View> entryViews = new ArrayList<>();
    private int navId;
    private String cacheTotal = "正在统计…", cacheDetail = null;
    private String lastRowKey;
    private boolean rebuildingRows;

    @Override protected View build() {
        buildSections();
        FrameLayout root = new FrameLayout(ctx);
        FocusScrollView scroll = new FocusScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout list = Ui.column(ctx);
        Ui.padding(list, 12, 12, 12, 24);
        for (int i = 0; i < sections.size(); i++) {
            View entry = entryRow(sections.get(i));
            list.addView(entry, entryLp());
            entryViews.add(entry);
        }
        scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < entryViews.size(); i++) {
            View v = entryViews.get(i);
            v.setNextFocusUpId(i == 0 ? v.getId() : entryViews.get(i - 1).getId());
            v.setNextFocusDownId(i == entryViews.size() - 1 ? v.getId() : entryViews.get(i + 1).getId());
        }
        return root;
    }

    /** 一级入口：图标 + 标题（下带当前值摘要）+ 右箭头。 */
    private View entryRow(Section sec) {
        LinearLayout row = Ui.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setId(View.generateViewId());
        row.setTag(sec.key);
        Ui.padding(row, 16, 0, 14, 0);
        IconView ic = new IconView(ctx, sec.icon, 24);
        row.addView(ic, Ui.lp(Ui.dp(ctx, 24), Ui.dp(ctx, 24)));
        LinearLayout text = Ui.column(ctx);
        LinearLayout.LayoutParams tl = Ui.lp(0, -2, 1); tl.leftMargin = Ui.dp(ctx, 16);
        text.setMinimumWidth(0);
        row.addView(text, tl);
        TextView title = Ui.text(ctx, sec.title, 17, Ui.TEXT, true);
        title.setSingleLine(true);
        text.addView(title, Ui.lp(-2, -2));
        TextView summary = Ui.text(ctx, sec.summary(), 13, Ui.TEXT_3, false);
        summary.setSingleLine(true);
        summary.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sl = Ui.lp(-1, -2); sl.topMargin = Ui.dp(ctx, 3);
        text.addView(summary, sl);
        IconView chev = new IconView(ctx, IconView.CHEVRON_RIGHT, 16);
        chev.setColor(Ui.TEXT_3);
        LinearLayout.LayoutParams cl = Ui.lp(Ui.dp(ctx, 16), Ui.dp(ctx, 16)); cl.leftMargin = Ui.dp(ctx, 10);
        row.addView(chev, cl);
        Runnable paint = () -> {
            boolean f = row.hasFocus();
            row.setBackground(Ui.round(ctx, f ? Ui.FOCUS_FILL : Ui.FILL_2, 14));
            ic.setColor(f ? Ui.ON_FOCUS : Ui.ACCENT_TEXT);
            title.setTextColor(f ? Ui.ON_FOCUS : Ui.TEXT);
            summary.setTextColor(f ? Ui.ON_FOCUS : Ui.TEXT_3);
            chev.setColor(f ? Ui.ON_FOCUS : Ui.TEXT_3);
        };
        paint.run();
        row.setOnFocusChangeListener((v, has) -> paint.run());
        row.setOnClickListener(v -> openSection(sec));
        return row;
    }

    private LinearLayout.LayoutParams entryLp() { LinearLayout.LayoutParams lp = Ui.lp(-1, Ui.dp(ctx, 66)); lp.bottomMargin = Ui.dp(ctx, 8); return lp; }

    /** 打开二级分类页：整页压栈，返回键逐层回退。 */
    private void openSection(Section sec) {
        host.openList(new SectionPage(sec));
    }

    // ------------------------------------------------------------ 内容

    private void buildSections() {
        sections.clear();

        Section play = new Section("play", "播放", IconView.PLAY_CIRCLE, null);
        play.items.add(new Item("resume", "启动续播", () -> RESUME_LABEL[resumeMode()], row ->
                TvDialog.choose(host, "启动续播", null, RESUME_LABEL, resumeMode(), row, i -> {
                    App.prefs().edit().putInt("resume_on_launch", i).apply(); refreshRows(); })));
        play.items.add(new Item("quality", "默认画质", () -> QUALITY_LABEL[qualityIndex()], row ->
                TvDialog.choose(host, "默认画质", null, QUALITY_LABEL, qualityIndex(), row, i -> {
                    App.prefs().edit().putString("quality", QUALITIES[i]).apply(); refreshRows(); })));
        play.items.add(new Item("autoplay", "自动连播", () -> App.prefs().getBoolean("autoplay_next", true) ? "开启" : "关闭", row ->
                choiceOnOff(row, "自动连播", null, App.prefs().getBoolean("autoplay_next", true),
                        on -> App.prefs().edit().putBoolean("autoplay_next", on).apply())));
        play.items.add(new Item("speedlock", "保持倍速", () -> App.prefs().getBoolean("speed_lock", false) ? "开启" : "关闭", row ->
                choiceOnOff(row, "保持倍速", "换集后沿用倍速", App.prefs().getBoolean("speed_lock", false),
                        on -> App.prefs().edit().putBoolean("speed_lock", on).apply())));
        sections.add(play);

        Section danmaku = new Section("danmaku", "弹幕", IconView.DANMAKU, null);
        danmaku.items.add(new Item("dm_on", "弹幕显示", () -> DanmakuView.enabled() ? "开启" : "关闭", row ->
                choiceOnOff(row, "弹幕显示", null, DanmakuView.enabled(), on -> App.prefs().edit().putBoolean("dm_on", on).apply())));
        danmaku.items.add(new Item("dm_density", "弹幕密度", () -> DanmakuView.DENSITY_LABELS[DanmakuView.densityIndex()], row ->
                TvDialog.choose(host, "弹幕密度", null, DanmakuView.DENSITY_LABELS, DanmakuView.densityIndex(), row, i -> { App.prefs().edit().putInt("dm_density", i).apply(); refreshRows(); })));
        danmaku.items.add(new Item("dm_area", "显示区域", () -> DanmakuView.AREA_LABELS[DanmakuView.areaIndex()], row ->
                TvDialog.choose(host, "显示区域", null, DanmakuView.AREA_LABELS, DanmakuView.areaIndex(), row, i -> { App.prefs().edit().putInt("dm_area", i).apply(); refreshRows(); })));
        danmaku.items.add(new Item("dm_speed", "弹幕速度", () -> DanmakuView.SPEED_LABELS[DanmakuView.speedIndex()], row ->
                TvDialog.choose(host, "弹幕速度", null, DanmakuView.SPEED_LABELS, DanmakuView.speedIndex(), row, i -> { App.prefs().edit().putInt("dm_speed", i).apply(); refreshRows(); })));
        danmaku.items.add(new Item("dm_size", "弹幕字号", () -> DanmakuView.SIZE_LABELS[DanmakuView.sizeIndex()], row ->
                TvDialog.choose(host, "弹幕字号", null, DanmakuView.SIZE_LABELS, DanmakuView.sizeIndex(), row, i -> { App.prefs().edit().putInt("dm_size", i).apply(); refreshRows(); })));
        danmaku.items.add(new Item("dm_alpha", "弹幕透明", () -> DanmakuView.ALPHAS[DanmakuView.alphaIndex()] + "%", row -> {
            String[] a = new String[DanmakuView.ALPHAS.length];
            for (int i = 0; i < a.length; i++) a[i] = DanmakuView.ALPHAS[i] + "%";
            TvDialog.choose(host, "弹幕透明度", null, a, DanmakuView.alphaIndex(), row, i -> { App.prefs().edit().putInt("dm_alpha", i).apply(); refreshRows(); });
        }));
        sections.add(danmaku);

        buildCareSections();

        // 偏好（原「外观」）：主题选「按时间段」后接着选时间段（二级），不再单独占一行
        Section look = new Section("look", "偏好", IconView.SLIDERS, null);
        look.items.add(new Item("theme", "界面主题", () -> Ui.savedMode() == Ui.MODE_SCHEDULE ? "按时间段 · " + Ui.darkWindowLabel() : THEME_LABEL[Ui.savedMode()], row ->
                TvDialog.choose(host, "界面主题", null, THEME_LABEL, Ui.savedMode(), row, i -> {
                    if (i == Ui.MODE_SCHEDULE) { chooseWindow(row); return; }
                    if (i == Ui.savedMode()) return;
                    Ui.saveMode(i);
                    host.applyThemeInPlace("theme");
                })));

        look.items.add(new Item("rail_labels", "导航文字", () -> ink.pengfei.lvguo.ui.RootActivity.railLabels() ? "显示" : "隐藏", row ->
                TvDialog.choose(host, "导航文字", null, new String[]{"显示", "隐藏"}, ink.pengfei.lvguo.ui.RootActivity.railLabels() ? 0 : 1, row, i -> {
                    App.prefs().edit().putBoolean("rail_labels", i == 0).apply();
                    host.applyRailLabels();
                    refreshRows();
                })));

        final String[] cardLines = {"1 行", "2 行", "3 行"};
        look.items.add(new Item("card_lines", "剧名行数", () -> cardLines[Ui.cardTitleLines - 1], row ->
                TvDialog.choose(host, "剧名行数", "卡片标题最多显示几行", cardLines, Ui.cardTitleLines - 1, row, i -> {
                    App.prefs().edit().putInt("card_title_lines", i + 1).apply();
                    Ui.loadCardTitleLines(host);
                    host.invalidateCardPages();   // 其他页下次进入时按新行数重建；设置页只刷新这一行
                    refreshRows();
                })));
        sections.add(look);

        // 数据：缓存、观看记录各一行，清理操作都在二级菜单里
        Section storage = new Section("storage", "数据", IconView.STORAGE, null);
        storage.items.add(new Item("cache", "缓存占用", () -> cacheTotal, row -> App.io().execute(() -> {
            long v = VideoCache.usedBytes(App.ctx()), im = ImageLoader.diskBytes();
            host.runOnUiThread(() -> ink.pengfei.lvguo.ui.widget.DetailPanel.show(host, new ink.pengfei.lvguo.ui.widget.DetailPanel.Spec()
                    .icon(IconView.DOWNLOAD).title("缓存 " + mb(v + im)).subtitle("清理不影响收藏和观看记录")
                    .fact("视频片段", mb(v)).fact("封面图片", mb(im)).fact("内存中的图片", ImageLoader.memoryCount() + " 张")
                    .action("清理缓存", false, () -> App.io().execute(() -> {
                        ImageLoader.clearDisk(); ImageLoader.clearMemory(); VideoCache.clear(App.ctx());
                        host.runOnUiThread(() -> { host.toast("缓存已清理"); refreshCache(); });
                    })), row));
        })));
        storage.items.add(new Item("records", "观看记录", () -> Store.history().size() + " 部", row -> {
            List<Store.Item> h = Store.history();
            ink.pengfei.lvguo.ui.widget.DetailPanel.Spec spec = new ink.pengfei.lvguo.ui.widget.DetailPanel.Spec()
                    .icon(IconView.HISTORY).title("观看记录").subtitle("与手机红果 App 同步")
                    .fact("看过的剧", h.size() + " 部");
            if (!h.isEmpty()) spec.fact("最近在看", h.get(0).title == null ? "—" : h.get(0).title);
            ink.pengfei.lvguo.ui.widget.DetailPanel.show(host, spec.action("清空观看记录", true, () ->
                    TvDialog.confirm(host, "清空观看记录？", "将同步清空红果 App 的观看历史。", "清空", () -> { Store.clearHistory(); host.toast("正在同步删除记录"); refreshRows(); })), row);
        }));
        sections.add(storage);

        Section account = new Section("account", "账号", IconView.USER, null);
        account.items.add(new Item("account", "账号信息", () -> { String n = Session.profile().name; return n == null || n.isEmpty() ? "已登录" : n; }, row -> {
            Session.Profile pf = Session.profile();
            String nick = pf.name == null || pf.name.isEmpty() ? "红果用户" : pf.name;
            ink.pengfei.lvguo.ui.widget.DetailPanel.Spec spec = new ink.pengfei.lvguo.ui.widget.DetailPanel.Spec()
                    .avatar(ink.pengfei.lvguo.img.ImageUrls.compatible(pf.avatar), nick.substring(0, nick.offsetByCodePoints(0, 1)))
                    .title(nick).subtitle(pf.signature == null || pf.signature.isEmpty() ? "红果账号 · 收藏与进度实时同步" : pf.signature);
            if (pf.vip) spec.fact("会员", "VIP");
            long hours = pf.watchMs / 3_600_000L;
            if (hours > 0) spec.fact("累计观看", hours + " 小时");
            if (pf.activeDays > 0) spec.fact("活跃", pf.activeDays + " 天");
            spec.fact("看过 / 追剧", Store.history().size() + " / " + Store.favorites().size());
            ink.pengfei.lvguo.ui.widget.DetailPanel.show(host, spec.action("退出登录", true, () ->
                        TvDialog.confirm(host, "退出登录？", "退出后需重新登录。", "退出登录", () -> {
                            String cookie = Session.cookieHeader();
            App.io().execute(() -> ink.pengfei.lvguo.net.Account.logoutRemote(cookie));
                            Session.logout();
                            host.toast("已退出登录");
                            refreshRows();
                        })), row);
        }));
        // 账号不放在设置里：退出在「我的」页右上角

        Section about = new Section("about", "关于", IconView.INFO, "APK 从分发渠道更新 · Core 从官方更新");
        String v = ""; try { v = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Exception ignored) {}
        final String version = v.split("-")[0];
        about.items.add(new Item("core_channel", "自动更新",
                () -> "disabled".equals(ink.pengfei.lvguo.core.CoreUpdateManager.currentMode()) ? "关闭" : "开启", row -> {
            String[] labels = {"开启", "关闭"};
            String[] modes = {"default", "disabled"};
            int cur = "disabled".equals(ink.pengfei.lvguo.core.CoreUpdateManager.currentMode()) ? 1 : 0;
            TvDialog.choose(host, "自动更新", "开启后自动检查：APK 从本项目分发渠道，Core 从官方渠道", labels, cur, row, idx ->
                    ink.pengfei.lvguo.core.CoreUpdateManager.setChannel(host, modes[idx], "", this::refreshRows));
        }));
        about.items.add(new Item("update", "软件更新", ink.pengfei.lvguo.update.UpdateManager::statusLabel, row -> {
            ink.pengfei.lvguo.update.UpdateManager.onItemClick(host);
            row.postDelayed(this::refreshRows, 1500);
        }));
        about.items.add(new Item("core_update", "Core 更新", ink.pengfei.lvguo.core.CoreUpdateManager::statusLabel, row -> {
            ink.pengfei.lvguo.core.CoreUpdateManager.onItemClick(host);
            row.postDelayed(this::refreshRows, 1500);
        }));
        about.items.add(new Item("diagnostics", "设备诊断", () -> "网络 / 内存 / 性能 / 播放", row -> showDiagnostics(row)));
        about.items.add(new Item("about", "关于软件", () -> version, row -> host.openList(new AboutPage())));
        sections.add(about);
    }

    private void showDiagnostics(View anchor) {
        host.toast("正在采集设备诊断信息…");
        App.io().execute(() -> {
            try {
                org.json.JSONObject diag = ink.pengfei.lvguo.media.PlaybackDiagnostics.fullDiagnostics(true);
                org.json.JSONObject net = diag.optJSONObject("network");
                org.json.JSONObject mem = diag.optJSONObject("memory");
                org.json.JSONObject perf = diag.optJSONObject("performance");
                org.json.JSONObject pb = diag.optJSONObject("playback");
                org.json.JSONObject up = net != null ? net.optJSONObject("upstream") : null;
                org.json.JSONObject upd = net != null ? net.optJSONObject("update") : null;

                String netVal = (net != null ? net.optString("type", "未知") : "未知") + " · 上游 "
                        + (up != null && up.optBoolean("ok") ? up.optLong("ms") + "ms" : "超时/失败")
                        + " · 更新 " + (upd != null && upd.optBoolean("ok") ? upd.optLong("ms") + "ms" : "失败");
                String memVal = mem != null
                        ? ("系统可用 " + mem.optLong("sysAvailMb") + "/" + mem.optLong("sysTotalMb") + " MB · 堆 "
                                + mem.optLong("heapUsedMb") + "/" + mem.optLong("heapMaxMb") + " MB · 磁盘剩 "
                                + mem.optLong("diskAvailMb") + " MB")
                        : "—";
                String perfVal = perf != null
                        ? (perf.optString("model") + " · Android " + perf.optString("android") + " · "
                                + perf.optInt("cpuCores") + "核 · " + perf.optString("abi") + " · "
                                + perf.optString("screen", "-") + "@" + perf.optDouble("refreshHz", 60.0) + "Hz")
                        : "—";
                org.json.JSONArray decs = pb != null ? pb.optJSONArray("hevcDecoders") : null;
                int hevcCnt = decs != null ? decs.length() : 0;
                org.json.JSONArray evs = pb != null ? pb.optJSONArray("events") : null;
                String lastEv = "暂无播放事件";
                if (evs != null && evs.length() > 0) {
                    org.json.JSONObject last = evs.optJSONObject(evs.length() - 1);
                    if (last != null) lastEv = last.optString("stage") + ": " + last.optString("detail");
                }
                final String finalLastEv = lastEv;
                String pbVal = "HEVC硬解 " + hevcCnt + " 个 · 上限 " + (pb != null ? pb.optInt("maximumQuality") : 0)
                        + "p · Core " + (pb != null ? pb.optString("coreVersion", "") : "");

                host.runOnUiThread(() -> {
                    ink.pengfei.lvguo.ui.widget.DetailPanel.Spec spec = new ink.pengfei.lvguo.ui.widget.DetailPanel.Spec()
                            .icon(IconView.INFO)
                            .title("设备与播放诊断")
                            .subtitle("覆盖网络、内存、性能与硬件解码能力")
                            .fact("网络连通", netVal)
                            .fact("内存与存储", memVal)
                            .fact("设备与性能", perfVal)
                            .fact("解码能力", pbVal)
                            .fact("最近播放事件", finalLastEv)
                            .action("重新诊断", false, () -> showDiagnostics(anchor));
                    ink.pengfei.lvguo.ui.widget.DetailPanel.show(host, spec, anchor);
                });
            } catch (Exception e) {
                host.runOnUiThread(() -> host.toast("诊断失败: " + e.getMessage()));
            }
        });
    }

    // ------------------------------------------------------------ 观看时间 / 强制休息 / 遥控安全


    private static int indexOf(int[] options, int value, int fallback) {
        for (int i = 0; i < options.length; i++) if (options[i] == value) return i;
        return fallback;
    }
    /** 倒计时阶段和休息中不能改休息规则（防止用倒计时期间去关掉它）。 */
    private boolean restLocked() {
        if (!RestMode.locked()) return false;
        host.toast("休息中，暂不可修改");
        return true;
    }
    /** 改完休息规则后：如果现在已经落在休息时段内，立即进入休息。 */
    private void afterRestChange() { refreshRows(); RestMode.enforce(host); }

    private void buildCareSections() {
        Section care = new Section("care", "提醒", IconView.HISTORY,
                "仅在播放时提示。");
        care.items.add(new Item("care_remind", "久看提醒", () -> WatchCare.remindOn() ? "开启" : "关闭", row ->
                choiceOnOff(row, "久看提醒", "连续观看每满 1 小时提示一次",
                        WatchCare.remindOn(), on -> WatchCare.setRemindOn(on))));
        care.items.add(new Item("care_clock", "整点报时", () -> WatchCare.clockLabel(WatchCare.clockStep()), row -> {
            String[] labels = new String[WatchCare.CLOCK_OPTIONS.length];
            for (int i = 0; i < labels.length; i++) labels[i] = WatchCare.clockLabel(WatchCare.CLOCK_OPTIONS[i]);
            TvDialog.choose(host, "整点报时", "在画面右上角显示当前时间",
                    labels, indexOf(WatchCare.CLOCK_OPTIONS, WatchCare.clockStep(), 0), row, i -> {
                        WatchCare.setClock(WatchCare.CLOCK_OPTIONS[i]); refreshRows(); });
        }));
        sections.add(care);

        Section rest = new Section("rest", "休息", IconView.MOON,
                "休息时段内无法使用应用。");
        rest.items.add(new Item("rest_on", "强制休息", () -> RestMode.enabled() ? "开启" : "关闭", row -> {
            if (restLocked()) return;
            TvDialog.choose(host, "强制休息", null, new String[]{"开启", "关闭"}, RestMode.enabled() ? 0 : 1, row, i -> {
                boolean on = i == 0;
                if (on && !RestMode.enabled()
                        && RestMode.inWindowNow(RestMode.startMinute(), RestMode.endMinute())) {
                    TvDialog.confirm(host, "现在已在休息时段内", "开启后将立即进入强制休息，直到 " + RestMode.label(RestMode.endMinute()) + " 才能继续使用。", "开启",
                            () -> { RestMode.setEnabled(true); afterRestChange(); });
                    return;
                }
                RestMode.setEnabled(on);
                afterRestChange();
            });
        }));
        rest.items.add(new Item("rest_range", "休息时段", () -> RestMode.rangeLabel(), row -> {
            if (restLocked()) return;
            ink.pengfei.lvguo.ui.widget.TimeRangeDialog.show(host, "休息时段", "结束早于开始则为次日", RestMode.startMinute(), RestMode.endMinute(), row,
                    (start, end) -> { RestMode.setStart(start); RestMode.setEnd(end); afterRestChange(); });
        }));
        rest.items.add(new Item("rest_warn", "提前预告", () -> RestMode.warnLabel(RestMode.warnSeconds()), row -> {
            if (restLocked()) return;
            String[] labels = new String[RestMode.WARN_OPTIONS.length];
            for (int i = 0; i < labels.length; i++) labels[i] = RestMode.warnLabel(RestMode.WARN_OPTIONS[i]);
            TvDialog.choose(host, "提前预告", "休息前提示，随后左上角显示秒数", labels,
                    indexOf(RestMode.WARN_OPTIONS, RestMode.warnSeconds(), -1), row, i -> {
                        RestMode.setWarn(RestMode.WARN_OPTIONS[i]); refreshRows(); });
        }));
        sections.add(rest);

        // 手机版：已移除「手机遥控」相关设置（TV 遥控分区）
    }

    /** 主题 →「按时间段」：依次设定深色开始、结束时间（任意时分），设好即生效。 */
    private void chooseWindow(View row) {
        TimeDialog.show(host, "深色开始时间", "从这个时间开始使用深色", Ui.darkStart(), row, start ->
                TimeDialog.show(host, "深色结束时间", "早于开始时间即表示到第二天", Ui.darkEnd(), row, end -> {
                    if (start == end) { host.toast("开始和结束时间不能相同"); return; }
                    Ui.saveDarkWindow(start, end);
                    Ui.saveMode(Ui.MODE_SCHEDULE);
                    host.applyThemeInPlace("theme");
                }));
    }

    private interface OnOff { void set(boolean on); }
    private void choiceOnOff(View row, String title, String hint, boolean on, OnOff apply) {
        TvDialog.choose(host, title, hint, new String[]{"开启", "关闭"}, on ? 0 : 1, row, i -> { apply.set(i == 0); refreshRows(); });
    }

    private static int resumeMode() { return Math.max(0, Math.min(2, App.prefs().getInt("resume_on_launch", 0))); }
    private static int qualityIndex() {
        String q = App.prefs().getString("quality", "720p");
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i].equals(q)) return i;
        return 1;
    }

    // ------------------------------------------------------------ 二级页渲染（SectionPage 复用）

    /** 把某个分类的设置项渲染进容器 rows，并接好上下焦点链。 */
    private void renderSection(Section sec, LinearLayout rows, TextView title, TextView note, View upTarget) {
        title.setText(sec.title);
        note.setText(sec.note == null ? "" : sec.note);
        note.setVisibility(sec.note == null ? View.GONE : View.VISIBLE);
        rows.removeAllViews();
        for (Item item : sec.items) rows.addView(row(item), rowLp());
        List<View> f = new ArrayList<>();
        for (int i = 0; i < rows.getChildCount(); i++) if (rows.getChildAt(i).isFocusable()) f.add(rows.getChildAt(i));
        for (int i = 0; i < f.size(); i++) {
            View r = f.get(i);
            r.setNextFocusUpId(i == 0 ? upTarget.getId() : f.get(i - 1).getId());
            r.setNextFocusDownId((i == f.size() - 1 ? r : f.get(i + 1)).getId());
            r.setNextFocusRightId(r.getId());
            r.setNextFocusLeftId(r.getId());
        }
        if ("storage".equals(sec.key)) refreshCache();
    }

    private LinearLayout.LayoutParams rowLp() { LinearLayout.LayoutParams lp = Ui.lp(-1, Ui.dp(ctx, 56)); lp.bottomMargin = Ui.dp(ctx, 8); return lp; }

    private View row(Item item) {
        LinearLayout row = Ui.row(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setTag(item.key);
        row.setFocusable(item.action != null);
        row.setId(View.generateViewId());
        Ui.padding(row, 16, 0, 12, 0);
        TextView label = Ui.text(ctx, item.label, 17, item.danger ? 0xFFFF6B60 : Ui.TEXT, false);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lbl = Ui.lp(0, -2, 1);
        label.setMinimumWidth(0);
        row.addView(label, lbl);
        TextView value = Ui.text(ctx, item.value == null ? "" : item.value.get(), 15, Ui.TEXT_2, false);
        value.setSingleLine(true);
        value.setEllipsize(android.text.TextUtils.TruncateAt.END);
        value.setGravity(Gravity.RIGHT);
        LinearLayout.LayoutParams vl = Ui.lp(-2, -2); vl.leftMargin = Ui.dp(ctx, 10);
        value.setMinimumWidth(0);
        row.addView(value, vl);
        IconView chev = new IconView(ctx, IconView.CHEVRON_RIGHT, 16);
        LinearLayout.LayoutParams cl = Ui.lp(Ui.dp(ctx, 16), Ui.dp(ctx, 16)); cl.leftMargin = Ui.dp(ctx, 8);
        chev.setVisibility(item.action == null ? View.GONE : View.VISIBLE);
        row.addView(chev, cl);
        Runnable paint = () -> {
            boolean f = row.hasFocus();
            row.setBackground(Ui.round(ctx, f ? Ui.FOCUS_FILL : Ui.FILL_2, 14));
            label.setTextColor(f ? Ui.ON_FOCUS : item.danger ? 0xFFFF6B60 : Ui.TEXT);
            label.setTypeface(null, f ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            value.setTextColor(f ? Ui.ON_FOCUS : Ui.TEXT_2);
            chev.setColor(f ? Ui.ON_FOCUS : Ui.TEXT_3);
        };
        paint.run();
        row.setOnFocusChangeListener((v, has) -> paint.run());
        if (item.action != null) row.setOnClickListener(v -> { lastRowKey = item.key; item.action.run(row); });
        return row;
    }

    /** 选项改完后原地刷新当前二级页的数值，焦点留在原行。 */
    private void refreshRows() {
        if (mActiveSection == null || mActiveRows == null) { refreshEntries(); return; }
        String key = lastRowKey;
        rebuildingRows = true;
        try {
            renderSection(mActiveSection, mActiveRows, mActiveTitle, mActiveNote, mActiveBack);
            if (key != null) focusRow(mActiveRows, key);
        } finally { rebuildingRows = false; }
        if (key != null) mActiveRows.post(() -> {
            rebuildingRows = true;
            try { focusRow(mActiveRows, key); }
            finally { rebuildingRows = false; }
        });
        refreshEntries();
    }

    private void focusRow(LinearLayout rows, String key) {
        for (int i = 0; i < rows.getChildCount(); i++) {
            View r = rows.getChildAt(i);
            if (key.equals(r.getTag())) { r.requestFocus(); return; }
        }
    }

    /** 一级入口的摘要值随二级页修改同步刷新。 */
    private void refreshEntries() {
        for (View v : entryViews) {
            Object tag = v.getTag();
            if (tag == null || !(v instanceof LinearLayout)) continue;
            LinearLayout row = (LinearLayout) v;
            LinearLayout text = (LinearLayout) row.getChildAt(1);
            if (text == null || text.getChildCount() < 2) continue;
            for (Section sec : sections) if (sec.key.equals(tag)) {
                ((TextView) text.getChildAt(1)).setText(sec.summary());
                break;
            }
        }
    }

    private void refreshCache() {
        App.io().execute(() -> {
            long v = VideoCache.usedBytes(App.ctx()), im = ImageLoader.diskBytes();
            final String total = mb(v + im), detail = "视频 " + mb(v) + " · 封面 " + mb(im);
            host.runOnUiThread(() -> {
                cacheTotal = total; cacheDetail = detail;
                if (mActiveSection != null && "storage".equals(mActiveSection.key) && mActiveRows != null)
                    for (int i = 0; i < mActiveRows.getChildCount(); i++) { View r = mActiveRows.getChildAt(i);
                        if ("cache".equals(r.getTag())) ((TextView) ((LinearLayout) r).getChildAt(1)).setText(total); }
                refreshEntries();
            });
        });
    }

    private static String mb(long bytes) {
        double m = bytes / 1048576.0;
        return m < 0.1 ? "0 MB" : String.format(java.util.Locale.US, m < 10 ? "%.1f MB" : "%.0f MB", m);
    }

    // 当前显示的二级页上下文（主题原地重建后用于把焦点放回对应项）
    private Section mActiveSection;
    private LinearLayout mActiveRows;
    private TextView mActiveTitle, mActiveNote;
    private View mActiveBack;

    /** 主题原地重建后：回到「偏好」分类并打开二级页，焦点放回刚改的那一项。 */
    public void restoreFocus(String key) {
        Section target = null;
        for (Section sec : sections) for (Item it : sec.items) if (it.key.equals(key)) { target = sec; break; }
        if (target == null) target = sections.isEmpty() ? null : sections.get(0);
        final Section sec = target;
        if (sec == null) return;
        root.post(() -> {
            openSection(sec);
            if (mActiveRows != null) mActiveRows.post(() -> focusRow(mActiveRows, key));
        });
    }

    // ------------------------------------------------------------ 二级分类页

    private final class SectionPage extends Page {
        private final Section sec;
        SectionPage(Section sec) { this.sec = sec; }

        @Override protected View build() {
            LinearLayout root = Ui.column(ctx);
            root.setBackgroundColor(Ui.BG);
            // 顶部返回栏
            LinearLayout back = Ui.row(ctx);
            back.setGravity(Gravity.CENTER_VERTICAL);
            back.setFocusable(true);
            back.setId(View.generateViewId());
            back.setBackground(Ui.round(ctx, Ui.FILL_2, 0));
            Ui.padding(back, 12, 10, 12, 10);
            IconView backIcon = new IconView(ctx, IconView.BACK, 22);
            backIcon.setColor(Ui.TEXT);
            back.addView(backIcon, Ui.lp(Ui.dp(ctx, 22), Ui.dp(ctx, 22)));
            TextView backText = Ui.text(ctx, "返回", 16, Ui.TEXT, true);
            LinearLayout.LayoutParams btl = Ui.lp(-2, -2); btl.leftMargin = Ui.dp(ctx, 8);
            back.addView(backText, btl);
            TextView head = Ui.text(ctx, sec.title, 18, Ui.TEXT, true);
            head.setGravity(Gravity.RIGHT);
            back.addView(head, Ui.lp(0, -2, 1));
            Runnable paintBack = () -> {
                boolean f = back.hasFocus();
                back.setBackgroundColor(f ? Ui.FOCUS_FILL : Ui.FILL_2);
                backIcon.setColor(f ? Ui.ON_FOCUS : Ui.TEXT);
                backText.setTextColor(f ? Ui.ON_FOCUS : Ui.TEXT);
                head.setTextColor(f ? Ui.ON_FOCUS : Ui.TEXT);
            };
            paintBack.run();
            back.setOnFocusChangeListener((v, has) -> paintBack.run());
            back.setOnClickListener(v -> host.closeOverlay());
            root.addView(back, Ui.lp(-1, Ui.dp(ctx, 54)));

            View divider = new View(ctx);
            divider.setBackgroundColor(Ui.SEPARATOR);
            root.addView(divider, Ui.lp(-1, 1));

            FocusScrollView scroll = new FocusScrollView(ctx);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setClipToPadding(false);
            LinearLayout body = Ui.column(ctx);
            Ui.padding(body, 16, 18, 16, 32);
            TextView title = Ui.text(ctx, sec.title, 20, Ui.TEXT, true);
            body.addView(title, Ui.lp(-1, -2));
            TextView note = Ui.text(ctx, "", 13, Ui.TEXT_3, false);
            LinearLayout.LayoutParams nl = Ui.lp(-1, -2); nl.topMargin = Ui.dp(ctx, 6);
            body.addView(note, nl);
            LinearLayout rows = Ui.column(ctx);
            LinearLayout.LayoutParams rl = Ui.lp(-1, -2); rl.topMargin = Ui.dp(ctx, 14);
            body.addView(rows, rl);
            scroll.addView(body, new FrameLayout.LayoutParams(-1, -2));
            root.addView(scroll, Ui.lp(-1, 0, 1));

            // 记住当前二级页上下文，供 refreshRows / restoreFocus 使用
            mActiveSection = sec; mActiveRows = rows; mActiveTitle = title; mActiveNote = note; mActiveBack = back;
            renderSection(sec, rows, title, note, back);
            back.setNextFocusDownId(rows.getChildCount() > 0 ? rows.getChildAt(0).getId() : back.getId());
            return root;
        }

        @Override public void onShow() { refreshRows(); }
        @Override public void focusFirst() { if (mActiveRows != null && mActiveRows.getChildCount() > 0) mActiveRows.getChildAt(0).requestFocus(); }
    }

    @Override public void onShow() { root.setBackgroundColor(Ui.BG); refreshEntries(); }
    @Override public void focusFirst() { if (!entryViews.isEmpty()) entryViews.get(0).requestFocus(); }
    @Override public void bindNav(int id) { navId = id; if (!entryViews.isEmpty()) entryViews.get(0).setNextFocusLeftId(id); }
}
