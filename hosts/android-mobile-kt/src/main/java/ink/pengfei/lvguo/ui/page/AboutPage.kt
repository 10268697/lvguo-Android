package ink.pengfei.lvguo.ui.page

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.core.CoreBridge
import ink.pengfei.lvguo.ui.Page
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.widget.RoundFrame
import ink.pengfei.lvguo.update.UpdateManager

/**
 * 关于：图标、名称、版本、开源地址二维码与免责声明。
 * 手机版改为单栏纵向布局，窄屏下文字不折成竖排。
 * 发现新版本时这里出现唯一的「更新」按钮（签名模块类更新只在这里提示，不弹首页弹窗）。
 */
open class AboutPage : Page() {
    companion object {
        const val GITHUB = "https://github.com/Amor5207/lvguo-core"

        private fun qr(text: String): Bitmap? = try {
            val hints = HashMap<com.google.zxing.EncodeHintType, Any>()
            hints[com.google.zxing.EncodeHintType.MARGIN] = 0
            val m = com.google.zxing.MultiFormatWriter().encode(
                text, com.google.zxing.BarcodeFormat.QR_CODE, 228, 228, hints
            )
            val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565)
            for (y in 0 until m.height) for (x in 0 until m.width) {
                bmp.setPixel(x, y, if (m[x, y]) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())
            }
            bmp
        } catch (e: Exception) {
            null
        }
    }

    private var updateAction: View? = null

    override fun build(): View {
        val c = ctx!!
        val scroll = ScrollView(c)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        val root = Ui.column(c)
        Ui.padding(root, 22f, 28f, 22f, 40f)
        root.gravity = Gravity.CENTER_HORIZONTAL
        scroll.addView(root, FrameLayout.LayoutParams(-1, -2))

        // 品牌区：图标 / 名称 / 版本 / 更新按钮（居中）
        val iconFrame = RoundFrame(c, 24f)
        val icon = ImageView(c)
        icon.setImageResource(R.drawable.app_icon)
        icon.scaleType = ImageView.ScaleType.CENTER_CROP
        iconFrame.addView(icon, FrameLayout.LayoutParams(-1, -1))
        val il = Ui.lp(Ui.dp(c, 96f), Ui.dp(c, 96f))
        il.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(iconFrame, il)

        val name = Ui.text(c, "绿果手机版", 26f, Ui.TEXT, true)
        val nl = Ui.lp(-2, -2)
        nl.topMargin = Ui.dp(c, 14f)
        nl.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(name, nl)

        var v = ""
        try {
            v = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
        } catch (ignored: Exception) {
        }
        var cv = CoreBridge.version()
        if (cv.startsWith("v") || cv.startsWith("V")) cv = cv.substring(1)
        val ver = Ui.text(c, "版本号 $v · Core $cv", 14f, Ui.TEXT_3, false)
        val vl = Ui.lp(-2, -2)
        vl.topMargin = Ui.dp(c, 6f)
        vl.gravity = Gravity.CENTER_HORIZONTAL
        root.addView(ver, vl)

        val next = UpdateManager.availableVersion()
        if (next != null) {
            updateAction = Ui.action(c, "更新到 $next", -1, true)
            updateAction!!.setOnClickListener { UpdateManager.onItemClick(host!!) }
            val al = Ui.lp(-2, -2)
            al.topMargin = Ui.dp(c, 14f)
            al.gravity = Gravity.CENTER_HORIZONTAL
            root.addView(updateAction, al)
        }

        // 开源地址卡片：二维码 + 文字横排，全宽
        val gh = Ui.row(c)
        gh.gravity = Gravity.CENTER_VERTICAL
        Ui.padding(gh, 14f, 14f, 18f, 14f)
        gh.background = Ui.round(c, Ui.SURFACE, 16f)
        val qrFrame = RoundFrame(c, 8f)
        qrFrame.background = Ui.round(c, 0xFFFFFFFF.toInt(), 8f)
        val qrCode = ImageView(c)
        val bmp = qr(GITHUB)
        if (bmp != null) qrCode.setImageBitmap(bmp)
        qrFrame.addView(qrCode, FrameLayout.LayoutParams(Ui.dp(c, 76f), Ui.dp(c, 76f), Gravity.CENTER))
        gh.addView(qrFrame, Ui.lp(Ui.dp(c, 86f), Ui.dp(c, 86f)))
        val ghText = Ui.column(c)
        ghText.addView(Ui.text(c, "开源地址", 14f, Ui.TEXT, true))
        val url = Ui.text(c, "github.com/Amor5207/lvguo-core", 13f, Ui.ACCENT_TEXT, false)
        url.isSingleLine = true
        url.ellipsize = android.text.TextUtils.TruncateAt.END
        val ul = Ui.lp(-1, -2)
        ul.topMargin = Ui.dp(c, 5f)
        ghText.addView(url, ul)
        val scan = Ui.text(c, "扫码打开，欢迎反馈问题", 12f, Ui.TEXT_3, false)
        scan.isSingleLine = true
        val scl = Ui.lp(-1, -2)
        scl.topMargin = Ui.dp(c, 5f)
        ghText.addView(scan, scl)
        val gtl = Ui.lp(0, -2, 1f)
        gtl.leftMargin = Ui.dp(c, 14f)
        gh.addView(ghText, gtl)
        val ghl = Ui.lp(-1, -2)
        ghl.topMargin = Ui.dp(c, 26f)
        root.addView(gh, ghl)

        // 免责声明：全宽标题 + 编号段落
        val disclaimerTitle = Ui.text(c, "免责声明", 18f, Ui.TEXT, true)
        val dtl = Ui.lp(-1, -2)
        dtl.topMargin = Ui.dp(c, 26f)
        root.addView(disclaimerTitle, dtl)
        val paras = arrayOf(
            "绿果手机版是个人开发的开源第三方客户端，与红果短剧及其关联公司无关，未获其授权或背书。",
            "剧集、封面、评论等内容均来自红果短剧公开服务，版权归原权利人所有；本应用不存储、不修改、不分发任何视频。",
            "登录凭证仅保存在本机。",
            "本项目仅供学习交流，请勿用于商业用途，使用后果由使用者自行承担。如权利人认为侵犯了合法权益，请通过 GitHub 联系，我们会及时处理。"
        )
        for (i in paras.indices) {
            val pr = Ui.row(c)
            pr.gravity = Gravity.TOP
            val dot = Ui.text(c, (i + 1).toString(), 12f, Ui.ACCENT_TEXT, true)
            dot.gravity = Gravity.CENTER
            dot.background = Ui.round(c, Ui.TINT_PRIMARY, 10f)
            val dl = Ui.lp(Ui.dp(c, 20f), Ui.dp(c, 20f))
            dl.topMargin = Ui.dp(c, 2f)
            pr.addView(dot, dl)
            val p = Ui.text(c, paras[i], 14f, Ui.TEXT_2, false)
            p.setLineSpacing(Ui.dp(c, 4f).toFloat(), 1f)
            val pl = Ui.lp(0, -2, 1f)
            pl.leftMargin = Ui.dp(c, 12f)
            pr.addView(p, pl)
            val prl = Ui.lp(-1, -2)
            prl.topMargin = Ui.dp(c, if (i == 0) 14f else 12f)
            root.addView(pr, prl)
        }

        return scroll
    }

    override fun onShow() {
        focusFirst()
    }

    override fun focusFirst() {
        updateAction?.requestFocus()
    }
}
