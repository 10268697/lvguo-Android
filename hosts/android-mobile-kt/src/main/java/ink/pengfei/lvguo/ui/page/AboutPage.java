package ink.pengfei.lvguo.ui.page;

import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import ink.pengfei.lvguo.ui.Page;
import ink.pengfei.lvguo.ui.Ui;
import ink.pengfei.lvguo.ui.widget.RoundFrame;

/**
 * 关于：图标、名称、版本、开源地址二维码与免责声明。
 * 手机版改为单栏纵向布局，窄屏下文字不折成竖排。
 * 发现新版本时这里出现唯一的「更新」按钮（签名模块类更新只在这里提示，不弹首页弹窗）。
 */
public class AboutPage extends Page {
    public static final String GITHUB = "https://github.com/Amor5207/lvguo-core";
    private View updateAction;

    @Override protected View build() {
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout root = Ui.column(ctx);
        Ui.padding(root, 22, 28, 22, 40);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        // 品牌区：图标 / 名称 / 版本 / 更新按钮（居中）
        RoundFrame iconFrame = new RoundFrame(ctx, 24);
        ImageView icon = new ImageView(ctx);
        icon.setImageResource(ink.pengfei.lvguo.R.drawable.app_icon);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iconFrame.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams il = Ui.lp(Ui.dp(ctx, 96), Ui.dp(ctx, 96)); il.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(iconFrame, il);

        TextView name = Ui.text(ctx, "绿果手机版", 26, Ui.TEXT, true);
        LinearLayout.LayoutParams nl = Ui.lp(-2, -2); nl.topMargin = Ui.dp(ctx, 14); nl.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(name, nl);

        String v = "";
        try { v = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        String cv = ink.pengfei.lvguo.core.CoreBridge.version();
        if (cv.startsWith("v") || cv.startsWith("V")) cv = cv.substring(1);
        TextView ver = Ui.text(ctx, "版本号 " + v + " · Core " + cv, 14, Ui.TEXT_3, false);
        LinearLayout.LayoutParams vl = Ui.lp(-2, -2); vl.topMargin = Ui.dp(ctx, 6); vl.gravity = Gravity.CENTER_HORIZONTAL;
        root.addView(ver, vl);

        String next = ink.pengfei.lvguo.update.UpdateManager.availableVersion();
        if (next != null) {
            updateAction = Ui.action(ctx, "更新到 " + next, -1, true);
            updateAction.setOnClickListener(x -> ink.pengfei.lvguo.update.UpdateManager.onItemClick(host));
            LinearLayout.LayoutParams al = Ui.lp(-2, -2); al.topMargin = Ui.dp(ctx, 14); al.gravity = Gravity.CENTER_HORIZONTAL;
            root.addView(updateAction, al);
        }

        // 开源地址卡片：二维码 + 文字横排，全宽
        LinearLayout gh = Ui.row(ctx);
        gh.setGravity(Gravity.CENTER_VERTICAL);
        Ui.padding(gh, 14, 14, 18, 14);
        gh.setBackground(Ui.round(ctx, Ui.SURFACE, 16));
        RoundFrame qrFrame = new RoundFrame(ctx, 8);
        qrFrame.setBackground(Ui.round(ctx, 0xFFFFFFFF, 8));
        ImageView qr = new ImageView(ctx);
        Bitmap bmp = qr(GITHUB);
        if (bmp != null) qr.setImageBitmap(bmp);
        qrFrame.addView(qr, new FrameLayout.LayoutParams(Ui.dp(ctx, 76), Ui.dp(ctx, 76), Gravity.CENTER));
        gh.addView(qrFrame, Ui.lp(Ui.dp(ctx, 86), Ui.dp(ctx, 86)));
        LinearLayout ghText = Ui.column(ctx);
        ghText.addView(Ui.text(ctx, "开源地址", 14, Ui.TEXT, true));
        TextView url = Ui.text(ctx, "github.com/Amor5207/lvguo-core", 13, Ui.ACCENT_TEXT, false);
        url.setSingleLine(true);
        url.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ul = Ui.lp(-1, -2); ul.topMargin = Ui.dp(ctx, 5);
        ghText.addView(url, ul);
        TextView scan = Ui.text(ctx, "扫码打开，欢迎反馈问题", 12, Ui.TEXT_3, false);
        scan.setSingleLine(true);
        LinearLayout.LayoutParams scl = Ui.lp(-1, -2); scl.topMargin = Ui.dp(ctx, 5);
        ghText.addView(scan, scl);
        LinearLayout.LayoutParams gtl = Ui.lp(0, -2, 1); gtl.leftMargin = Ui.dp(ctx, 14);
        gh.addView(ghText, gtl);
        LinearLayout.LayoutParams ghl = Ui.lp(-1, -2); ghl.topMargin = Ui.dp(ctx, 26);
        root.addView(gh, ghl);

        // 免责声明：全宽标题 + 编号段落
        TextView disclaimerTitle = Ui.text(ctx, "免责声明", 18, Ui.TEXT, true);
        LinearLayout.LayoutParams dtl = Ui.lp(-1, -2); dtl.topMargin = Ui.dp(ctx, 26);
        root.addView(disclaimerTitle, dtl);
        String[] paras = {
                "绿果手机版是个人开发的开源第三方客户端，与红果短剧及其关联公司无关，未获其授权或背书。",
                "剧集、封面、评论等内容均来自红果短剧公开服务，版权归原权利人所有；本应用不存储、不修改、不分发任何视频。",
                "登录凭证仅保存在本机。",
                "本项目仅供学习交流，请勿用于商业用途，使用后果由使用者自行承担。如权利人认为侵犯了合法权益，请通过 GitHub 联系，我们会及时处理。",
        };
        for (int i = 0; i < paras.length; i++) {
            LinearLayout pr = Ui.row(ctx);
            pr.setGravity(Gravity.TOP);
            TextView dot = Ui.text(ctx, String.valueOf(i + 1), 12, Ui.ACCENT_TEXT, true);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(Ui.round(ctx, Ui.TINT_PRIMARY, 10));
            LinearLayout.LayoutParams dl = Ui.lp(Ui.dp(ctx, 20), Ui.dp(ctx, 20)); dl.topMargin = Ui.dp(ctx, 2);
            pr.addView(dot, dl);
            TextView p = Ui.text(ctx, paras[i], 14, Ui.TEXT_2, false);
            p.setLineSpacing(Ui.dp(ctx, 4), 1);
            LinearLayout.LayoutParams pl = Ui.lp(0, -2, 1); pl.leftMargin = Ui.dp(ctx, 12);
            pr.addView(p, pl);
            LinearLayout.LayoutParams prl = Ui.lp(-1, -2); prl.topMargin = Ui.dp(ctx, i == 0 ? 14 : 12);
            root.addView(pr, prl);
        }

        return scroll;
    }

    @Override public void onShow() { focusFirst(); }
    @Override public void focusFirst() { if (updateAction != null) updateAction.requestFocus(); }

    private static Bitmap qr(String text) {
        try {
            java.util.Map<com.google.zxing.EncodeHintType, Object> hints = new java.util.HashMap<>();
            hints.put(com.google.zxing.EncodeHintType.MARGIN, 0);
            com.google.zxing.common.BitMatrix m = new com.google.zxing.MultiFormatWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 228, 228, hints);
            Bitmap bmp = Bitmap.createBitmap(m.getWidth(), m.getHeight(), Bitmap.Config.RGB_565);
            for (int y = 0; y < m.getHeight(); y++) for (int x = 0; x < m.getWidth(); x++) bmp.setPixel(x, y, m.get(x, y) ? 0xFF111111 : 0xFFFFFFFF);
            return bmp;
        } catch (Exception e) { return null; }
    }
}
