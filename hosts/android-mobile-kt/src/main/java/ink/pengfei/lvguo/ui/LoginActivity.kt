package ink.pengfei.lvguo.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.R
import ink.pengfei.lvguo.care.RestMode
import ink.pengfei.lvguo.net.Account
import ink.pengfei.lvguo.net.PhoneLogin
import ink.pengfei.lvguo.net.QrLogin
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.ui.widget.RoundFrame
import java.net.URLEncoder
import java.util.HashMap
import kotlin.math.max
import kotlin.math.min

/**
 * 扫码登录页。未登录时第一屏；登录成功后进入主界面。
 * 手机版竖屏上下排列：上方文案说明、下方红果 App 扫码二维码（约 60 秒刷新一次），轮询确认状态。
 */
class LoginActivity : Activity() {

    companion object {
        private val QR_STEPS = arrayOf(
            "打开手机上的「红果免费短剧」App",
            "进入「我的」，点右上角扫一扫",
            "扫描下方二维码，在手机上确认登录"
        )
        private val PHONE_STEPS = arrayOf(
            "输入手机号，点「发送验证码」",
            "填写收到的短信验证码",
            "点「登录」；如需安全验证，按提示发一条短信"
        )

        /** 红果短剧 App 包名（与 lvguo-mobile 的 HONGGUO_PKG 一致）。 */
        private const val HONGGUO_PKG = "com.phoenix.read"

        private fun smsTarget(number: String?, content: String?): String? {
            if (number == null || content == null) return null
            val cleanNumber = number.replace(" ", "")
            if (!Regex("\\+?[0-9]{5,20}").matches(cleanNumber) || content.isEmpty() || content.length > 256) return null
            for (i in content.indices) {
                val ch = content[i]
                if (ch.code < 0x20 || ch.code == 0x7f) return null
            }
            return try {
                "https://lvguo.pengfei.ink/shared/sms.html#n=" +
                        URLEncoder.encode(cleanNumber, "UTF-8") +
                        "&m=" + URLEncoder.encode(content, "UTF-8")
            } catch (e: Exception) {
                null
            }
        }

        private fun smsQr(number: String?, content: String?): Bitmap? {
            val target = smsTarget(number, content) ?: return null
            return try {
                val hints = HashMap<EncodeHintType, Any>()
                hints[EncodeHintType.MARGIN] = 0
                hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
                hints[EncodeHintType.ERROR_CORRECTION] = ErrorCorrectionLevel.M
                val m: BitMatrix = MultiFormatWriter().encode(target, BarcodeFormat.QR_CODE, 240, 240, hints)
                val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565)
                for (y in 0 until m.height) for (x in 0 until m.width) {
                    bmp.setPixel(x, y, if (m.get(x, y)) 0xFF111111.toInt() else 0xFFFFFFFF.toInt())
                }
                bmp
            } catch (e: Exception) {
                null
            }
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var login: QrLogin? = null
    private var qrImage: ImageView? = null
    private var hint: TextView? = null
    private var refreshButton: View? = null
    @Volatile private var active = false

    /** 正在轮询的那一代二维码；按代记，换新码时不会被旧请求的 in-flight 状态挡住。 */
    @Volatile private var pollingGen = -1
    private var generation = 0

    // 手机号登录
    private var qrSide: View? = null
    private var phoneForm: View? = null
    private var stepsBox: View? = null
    private var phoneInput: EditText? = null
    private var codeInput: EditText? = null
    private var leftColumn: View? = null
    private var qrCard: View? = null
    private var loginDesc: TextView? = null
    private var loginRow: LinearLayout? = null
    private var sendBtn: TextView? = null
    private var phoneStatus: TextView? = null
    private var tabQr: TextView? = null
    private var tabPhone: TextView? = null
    private var loginTitle: TextView? = null
    private var skipBtn: TextView? = null
    private var loginBtn: TextView? = null
    private var loginExpired = false
    private var phoneMode = false
    private var startupFrameDrawn = false
    private var compactLayout = false
    private var narrowLayout = false
    private var codeSentAt = 0L
    private val account = PhoneLogin()

    private var countdown: TextView? = null
    private var countdownBar: View? = null
    private var countdownTrack: View? = null
    private var scannedMask: View? = null
    private var codeIssuedAt = 0L
    private var codeExpiresAt = 0L
    private var autoRefreshes = 0
    private val ticker = Runnable { tick() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        if (RestMode.enforce(this)) {
            StartupGate.drawn()
            return
        }   // 强制休息时段内：直接进休息页
        // 已登录直接进主界面，不先建一遍登录页（启动 Activity 每次冷启动都会经过这里）
        if (Session.loggedIn()) {
            finishToApp()
            return
        }
        Ui.adaptScreen(this)
        Ui.applyTheme(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // 手机版：透明沉浸状态栏 + 正常虚拟导航栏
        Ui.applyEdgeToEdge(this)
        setContentView(buildUi())
        reportStartupDrawn()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val pText = phoneInput?.text?.toString() ?: ""
        val cText = codeInput?.text?.toString() ?: ""
        val wasPhone = phoneMode
        Ui.adaptScreen(this)
        setContentView(buildUi())
        if (phoneInput != null && pText.isNotEmpty()) phoneInput!!.setText(pText)
        if (codeInput != null && cText.isNotEmpty()) codeInput!!.setText(cText)
        switchMode(wasPhone, false)
        val qr = login
        if (!wasPhone && qr != null && qr.image != null && qrImage != null) {
            val bmp = BitmapFactory.decodeByteArray(qr.image, 0, qr.image!!.size)
            if (bmp != null) {
                qrImage!!.setImageBitmap(bmp)
                qrImage!!.alpha = 1f
            }
            tick()
        }
    }

    private fun reportStartupDrawn() {
        val decor = window.decorView
        decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val observer = decor.viewTreeObserver
                if (observer.isAlive()) observer.removeOnPreDrawListener(this)
                startupFrameDrawn = true
                StartupGate.drawn()
                return true
            }
        })
    }

    private fun buildUi(): View {
        val dm = resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        val heightDp = dm.heightPixels / dm.density
        val compact = widthDp < 820f || heightDp < 480f
        val narrow = widthDp < 560f || heightDp < 400f
        compactLayout = compact
        narrowLayout = narrow

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        // 透明系统栏后，整体内容避开状态栏 / 导航栏
        root.setPadding(0, Ui.statusBarHeight(this), 0, Ui.navBarHeight(this))

        // 顶部品牌条：logo + 名称 + 版本 + 右上角「暂不登录」
        val brand = Ui.row(this)
        brand.gravity = Gravity.CENTER_VERTICAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.logo_mark)
        val logoSize = Ui.dp(this, if (narrow) 28f else 36f)
        brand.addView(logo, Ui.lp(logoSize, logoSize))
        val appName = Ui.text(this, "绿果手机版", if (narrow) 17f else 20f, Ui.TEXT, true)
        val an = Ui.lp(-2, -2)
        an.leftMargin = Ui.dp(this, if (narrow) 8f else 12f)
        brand.addView(appName, an)
        val ver = Ui.text(this, "v${version()}", if (narrow) 12f else 13f, Ui.TEXT_3, false)
        val vl = Ui.lp(-2, -2)
        vl.leftMargin = Ui.dp(this, 8f)
        brand.addView(ver, vl)
        val sidePad = if (narrow) 18 else if (compact) 28 else 56
        val topPad = if (narrow) 12 else if (compact) 18 else 32
        val bl = FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START)
        bl.setMargins(Ui.dp(this, sidePad.toFloat()), Ui.dp(this, topPad.toFloat()), 0, 0)
        root.addView(brand, bl)

        skipBtn = Ui.action(this, "暂不登录", -1, false)
        skipBtn!!.setTextSize(if (narrow) 12.5f else 14f)
        skipBtn!!.minHeight = Ui.dp(this, if (narrow) 34f else 42f)
        Ui.padding(skipBtn!!, if (narrow) 12f else 18f, 0f, if (narrow) 12f else 18f, 0f)
        skipBtn!!.setOnClickListener { dismissLogin() }
        val slp = FrameLayout.LayoutParams(-2, Ui.dp(this, if (narrow) 34f else 42f), Gravity.TOP or Gravity.END)
        slp.setMargins(0, Ui.dp(this, maxOf(8, topPad - 4).toFloat()), Ui.dp(this, sidePad.toFloat()), 0)
        root.addView(skipBtn, slp)

        // 手机版锁竖屏走上下排列（TV 横屏才是左右分栏）：文字占满整行不再挤成多行
        val portrait = widthDp < heightDp
        val row = Ui.row(this)
        row.orientation = if (portrait) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        loginRow = row
        row.gravity = if (portrait) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL

        // 左侧：标题 + 模式切换 + 三步说明
        val left = Ui.column(this)
        val expired = Session.wasExpired()
        loginExpired = expired
        val title = Ui.text(
            this,
            if (expired) "请重新扫码登录" else "用红果 App 扫码登录",
            if (narrow) 19f else if (compact) 23f else 28f,
            Ui.TEXT,
            true
        )
        loginTitle = title
        if (expired) {
            // 登录过期回来的：标题后面同一行一个「登录已过期」标签，说清楚发生了什么
            val titleRow = Ui.row(this)
            titleRow.addView(title)
            val notice = Ui.text(this, "登录已过期", if (narrow) 12f else 14f, 0xFFFF9F0A.toInt(), true)
            Ui.padding(notice, 10f, 4f, 10f, 4f)
            notice.background = Ui.round(this, 0x26FF9F0A.toInt(), 14f)
            val nl = Ui.lp(-2, -2)
            nl.leftMargin = Ui.dp(this, 10f)
            titleRow.addView(notice, nl)
            left.addView(titleRow)
        } else left.addView(title)

        val desc = Ui.text(
            this,
            if (expired) "登录已失效，请重新登录。" else "",
            if (narrow) 12.5f else if (compact) 14f else 15f,
            Ui.TEXT_2,
            false
        )
        desc.setLineSpacing(Ui.dp(this, 4f).toFloat(), 1f)
        loginDesc = desc
        if (!expired) desc.visibility = View.GONE
        val dl = Ui.lp(-1, -2)
        dl.topMargin = Ui.dp(this, 6f)
        left.addView(desc, dl)

        // 顶部切换：扫码登录 / 手机号登录
        val tabsLp = Ui.lp(-2, -2)
        tabsLp.topMargin = Ui.dp(this, if (narrow) 10f else if (compact) 14f else 20f)
        left.addView(buildTabs(), tabsLp)

        stepsBox = Ui.column(this)
        fillSteps(QR_STEPS)
        left.addView(stepsBox, Ui.lp(-1, -2))

        // 右侧：二维码卡（白底，深浅主题下都能扫）+ 有效期倒计时
        // 竖屏上下排列时二维码适当放大居中，方便另一台手机扫码
        val qrCardDp = if (portrait) {
            max(180, min(240, (heightDp * 0.38f).toInt()))
        } else if (narrow) {
            max(132, min(176, (heightDp * 0.48f).toInt()))
        } else if (compact) {
            max(176, min(220, (heightDp * 0.48f).toInt()))
        } else 264
        val qrImgDp = qrCardDp - (if (narrow) 20 else 32)
        val right = Ui.column(this)
        right.gravity = Gravity.CENTER_HORIZONTAL
        val card = RoundFrame(this, if (narrow) 14f else 22f)
        card.background = Ui.round(this, 0xFFFFFFFF.toInt(), if (narrow) 14f else 22f)
        qrImage = ImageView(this)
        qrImage!!.scaleType = ImageView.ScaleType.FIT_CENTER
        card.addView(qrImage, FrameLayout.LayoutParams(Ui.dp(this, qrImgDp.toFloat()), Ui.dp(this, qrImgDp.toFloat()), Gravity.CENTER))
        // 已扫码遮罩：盖在二维码上，告诉用户去手机上确认
        val mask = Ui.column(this)
        mask.gravity = Gravity.CENTER
        mask.setBackgroundColor(0xF2FFFFFF.toInt())
        val okCircle = FrameLayout(this)
        okCircle.background = Ui.round(this, Ui.PRIMARY, if (narrow) 20f else 28f)
        val ok = IconView(this, IconView.CHECK, if (narrow) 20 else 28)
        ok.setColor(Ui.ON_ACCENT)
        okCircle.addView(ok, FrameLayout.LayoutParams(Ui.dp(this, if (narrow) 20f else 28f), Ui.dp(this, if (narrow) 20f else 28f), Gravity.CENTER))
        mask.addView(okCircle, Ui.lp(Ui.dp(this, if (narrow) 40f else 56f), Ui.dp(this, if (narrow) 40f else 56f)))
        val m1 = Ui.text(this, "扫码成功", if (narrow) 16f else 20f, 0xFF1C1C1E.toInt(), true)
        val m1l = Ui.lp(-2, -2)
        m1l.topMargin = Ui.dp(this, if (narrow) 8f else 14f)
        mask.addView(m1, m1l)
        val m2 = Ui.text(this, "请在手机上点「确认登录」", if (narrow) 12f else 14f, 0xFF6E6E73.toInt(), false)
        val m2l = Ui.lp(-2, -2)
        m2l.topMargin = Ui.dp(this, 4f)
        mask.addView(m2, m2l)
        mask.visibility = View.GONE
        scannedMask = mask
        card.addView(mask, FrameLayout.LayoutParams(-1, -1))
        right.addView(card, Ui.lp(Ui.dp(this, qrCardDp.toFloat()), Ui.dp(this, qrCardDp.toFloat())))
        qrCard = card

        // 二维码下方只留一行「xx 秒后刷新」（状态提示也写在这一行），不再放说明文字和进度条
        countdown = Ui.text(this, "正在获取二维码…", if (narrow) 12.5f else 14f, Ui.TEXT_3, false)
        countdown!!.gravity = Gravity.CENTER
        val cl = Ui.lp(-1, -2)
        cl.topMargin = Ui.dp(this, if (narrow) 8f else 14f)
        right.addView(countdown, cl)
        hint = countdown
        countdownTrack = View(this)
        countdownBar = View(this)

        refreshButton = Ui.action(this, "重新获取二维码", IconView.REFRESH, false)
        refreshButton!!.setOnClickListener {
            autoRefreshes = 0
            newCode()
        }
        refreshButton!!.visibility = View.GONE
        val rl = Ui.lp(-2, Ui.dp(this, if (narrow) 38f else 46f))
        rl.topMargin = Ui.dp(this, if (narrow) 8f else 14f)
        right.addView(refreshButton, rl)

        // 一键跳转红果 App：先确保二维码会话有效，再唤起红果 App（未安装则打开网页版）。
        // 用户在红果 App「我的 → 扫一扫」确认后，本页轮询会自动完成登录。
        val oneTap = Ui.actionCentered(this, "一键跳转红果 App 登录", IconView.PLAY_CIRCLE, false)
        oneTap.setOnClickListener { openHongguoForLogin() }
        val ol = Ui.lp(-2, Ui.dp(this, if (narrow) 40f else 48f))
        ol.topMargin = Ui.dp(this, if (narrow) 6f else 10f)
        right.addView(oneTap, ol)

        // 按可用宽度等比分配左右两列（竖屏自动上下堆叠），保证小屏完整展示不裁切
        row.gravity = if (portrait) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        val leftLp = if (portrait) Ui.lp(-1, -2) else Ui.lp(0, -2, if (narrow) 0.92f else 1.05f)
        if (portrait) leftLp.bottomMargin = Ui.dp(this, 24f)
        else {
            leftLp.rightMargin = Ui.dp(this, if (narrow) 16f else if (compact) 28f else 64f)
            leftLp.gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(left, leftLp)
        leftColumn = left
        val rightSlot = FrameLayout(this)
        qrSide = right
        rightSlot.addView(right, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        phoneForm = buildPhoneForm()
        phoneForm!!.visibility = View.GONE
        rightSlot.addView(phoneForm, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        val rightLp = if (portrait) Ui.lp(-1, -2) else Ui.lp(0, -2, if (narrow) 1.08f else 0.95f)
        if (!portrait) rightLp.gravity = Gravity.CENTER_VERTICAL
        row.addView(rightSlot, rightLp)

        val maxRowPx = min(
            dm.widthPixels - Ui.dp(this, if (narrow) 28f else if (compact) 48f else 96f),
            Ui.dp(this, 880f)
        )
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.setFillViewport(true)
        val scrollWrap = FrameLayout(this)
        scrollWrap.addView(row, FrameLayout.LayoutParams(maxRowPx, -2, Gravity.CENTER))
        scroll.addView(scrollWrap, FrameLayout.LayoutParams(-1, -2))
        val scrollLp = FrameLayout.LayoutParams(-1, -1)
        scrollLp.topMargin = Ui.dp(this, if (narrow) 48f else if (compact) 64f else 84f)
        root.addView(scroll, scrollLp)

        wireFocusGraph()
        tabQr?.post {
            if (tabQr != null && !phoneMode) tabQr!!.requestFocus()
        }
        return root
    }

    private fun buildTabs(): View {
        val box = Ui.row(this)
        box.background = Ui.round(this, Ui.FILL, 20f)
        Ui.padding(box, 4f, 4f, 4f, 4f)
        val tabW = Ui.dp(this, if (narrowLayout) 84f else if (compactLayout) 98f else 112f)
        val tabH = Ui.dp(this, if (narrowLayout) 32f else 38f)
        tabQr = tab("扫码登录", false, true)
        tabPhone = tab("手机号登录", true, false)
        box.addView(tabQr, Ui.lp(tabW, tabH))
        box.addView(tabPhone, Ui.lp(tabW, tabH))
        return box
    }

    private fun tab(label: String, phoneTab: Boolean, active: Boolean): TextView {
        val t = Ui.text(this, label, if (narrowLayout) 13f else 15f, if (active) Ui.ON_ACCENT else Ui.TEXT_2, true)
        t.gravity = Gravity.CENTER
        t.background = if (active) Ui.round(this, Ui.PRIMARY, 16f) else null
        t.isFocusable = true
        if (Build.VERSION.SDK_INT >= 26) t.setDefaultFocusHighlightEnabled(false)
        t.setOnClickListener { switchMode(phoneTab, true) }
        t.setOnFocusChangeListener { _, f ->
            if (f) switchMode(phoneTab, false)
            paintTabs()
        }
        return t
    }

    private fun paintTabs() {
        if (tabQr == null || tabPhone == null) return
        paintTab(tabQr!!, !phoneMode)
        paintTab(tabPhone!!, phoneMode)
    }

    /** 选中用品牌色，焦点通过字重表达。 */
    private fun paintTab(t: TextView, selected: Boolean) {
        t.background = if (selected) Ui.round(this, Ui.PRIMARY, 16f) else null
        t.setTextColor(if (selected) Ui.ON_ACCENT else Ui.TEXT_2)
        t.setTypeface(null, if (selected || t.hasFocus()) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun buildPhoneForm(): View {
        val fieldH = Ui.dp(this, if (narrowLayout) 42f else if (compactLayout) 48f else 56f)
        val sendW = Ui.dp(this, if (narrowLayout) 88f else if (compactLayout) 104f else 124f)
        val box = Ui.column(this)
        phoneInput = input("请输入手机号", 11, InputType.TYPE_CLASS_PHONE)
        box.addView(field(phoneInput!!, "+86"), inputLp(0))
        val codeRow = Ui.row(this)
        codeRow.gravity = Gravity.CENTER_VERTICAL
        codeInput = input("请输入验证码", 8, InputType.TYPE_CLASS_NUMBER)
        codeRow.addView(field(codeInput!!, null), Ui.lp(0, fieldH, 1f))
        sendBtn = Ui.text(
            this, "发送验证码",
            if (narrowLayout) 12.5f else if (compactLayout) 13.5f else 15f,
            Ui.PRIMARY, true
        )
        sendBtn!!.gravity = Gravity.CENTER
        sendBtn!!.isFocusable = true
        paintSend(false)
        sendBtn!!.setOnFocusChangeListener { _, f -> paintSend(f) }
        sendBtn!!.setOnClickListener { doSendCode() }
        // 手机号输完「下一步」到验证码；验证码输完「完成」直接登录
        phoneInput!!.imeOptions = EditorInfo.IME_ACTION_NEXT
        phoneInput!!.setOnEditorActionListener { _, _, _ ->
            codeInput?.requestFocus()
            true
        }
        codeInput!!.imeOptions = EditorInfo.IME_ACTION_DONE
        codeInput!!.setOnEditorActionListener { _, _, _ ->
            hideIme(codeInput!!)
            doLogin()
            true
        }
        val sbl = Ui.lp(sendW, fieldH)
        sbl.leftMargin = Ui.dp(this, if (narrowLayout) 8f else 10f)
        codeRow.addView(sendBtn, sbl)
        box.addView(codeRow, inputLp(12))
        // 与输入框同高同圆角；未聚焦为主色淡底，聚焦时整块填充主色（与「发送验证码」一致）
        loginBtn = Ui.text(
            this, "登录",
            if (narrowLayout) 15f else if (compactLayout) 16.5f else 18f,
            Ui.PRIMARY, true
        )
        loginBtn!!.gravity = Gravity.CENTER
        loginBtn!!.isFocusable = true
        loginBtn!!.background = Ui.round(this, Ui.TINT_PRIMARY, 14f)
        loginBtn!!.setOnFocusChangeListener { v, f ->
            v.background = Ui.round(this, if (f) Ui.PRIMARY else Ui.TINT_PRIMARY, 14f)
            (v as TextView).setTextColor(if (f) Ui.ON_ACCENT else Ui.PRIMARY)
        }
        loginBtn!!.setOnClickListener { doLogin() }
        box.addView(loginBtn, inputLp(16))
        phoneStatus = Ui.text(this, "", 13f, Ui.TEXT_3, false)
        phoneStatus!!.gravity = Gravity.CENTER_HORIZONTAL
        phoneStatus!!.visibility = View.GONE
        val psl = Ui.lp(-1, -2)
        psl.topMargin = Ui.dp(this, 12f)
        box.addView(phoneStatus, psl)
        formViews = arrayOfNulls(box.childCount)
        for (i in formViews.indices) formViews[i] = box.getChildAt(i)
        mfaBox = buildMfaBox()
        mfaBox.visibility = View.GONE
        box.addView(mfaBox, Ui.lp(-1, -2))
        return box
    }

    // ------------------------------------------------------------ 二次验证（红果要求本人用登录手机发一条短信）
    private lateinit var formViews: Array<View?>
    private lateinit var mfaBox: LinearLayout
    private var mfaQrCol: View? = null
    private var mfaNumber: TextView? = null
    private var mfaContent: TextView? = null
    private var mfaStatus: TextView? = null
    private var mfaSent: TextView? = null
    private var mfaQr: ImageView? = null
    private var mfaRound = 0

    private fun buildMfaBox(): LinearLayout {
        val b = Ui.column(this)
        b.addView(Ui.text(this, "需要完成短信验证", 20f, Ui.TEXT, true), Ui.lp(-1, -2))
        val d = Ui.text(this, "用登录的手机号发送以下短信，完成后点「我已发送」", 14f, Ui.TEXT_2, false)
        d.setLineSpacing(Ui.dp(this, 3f).toFloat(), 1f)
        val dl = Ui.lp(-1, -2)
        dl.topMargin = Ui.dp(this, 8f)
        b.addView(d, dl)

        val card = Ui.row(this)
        card.gravity = Gravity.CENTER_VERTICAL
        card.background = Ui.round(this, Ui.FILL, 16f)
        Ui.padding(card, 16f, 14f, 16f, 14f)
        val info = Ui.column(this)
        info.addView(Ui.text(this, "发送到", 12f, Ui.TEXT_3, false))
        mfaNumber = Ui.text(this, "", 22f, Ui.TEXT, true)
        mfaNumber!!.setFontFeatureSettings("tnum")
        info.addView(mfaNumber)
        val cl = Ui.text(this, "短信内容", 12f, Ui.TEXT_3, false)
        val cll = Ui.lp(-2, -2)
        cll.topMargin = Ui.dp(this, 10f)
        info.addView(cl, cll)
        mfaContent = Ui.text(this, "", 22f, Ui.PRIMARY, true)
        info.addView(mfaContent)
        card.addView(info, Ui.lp(0, -2, 1f))
        // 手机扫码打开网页短信引导页（与 Web 版同一套 HTTPS 入口），兼容微信/相机识别后一键跳短信。
        val qrCol = Ui.column(this)
        qrCol.gravity = Gravity.CENTER_HORIZONTAL
        mfaQrCol = qrCol
        val qf = RoundFrame(this, 10f)
        qf.background = Ui.round(this, 0xFFFFFFFF.toInt(), 10f)
        mfaQr = ImageView(this)
        qf.addView(mfaQr, FrameLayout.LayoutParams(Ui.dp(this, 96f), Ui.dp(this, 96f), Gravity.CENTER))
        qrCol.addView(qf, Ui.lp(Ui.dp(this, 108f), Ui.dp(this, 108f)))
        val qtl = Ui.lp(-2, -2)
        qtl.topMargin = Ui.dp(this, 4f)
        qrCol.addView(Ui.text(this, "手机扫码直接发", 11f, Ui.TEXT_3, false), qtl)
        val qcl = Ui.lp(-2, -2)
        qcl.leftMargin = Ui.dp(this, 14f)
        card.addView(qrCol, qcl)
        val cardLp = Ui.lp(-1, -2)
        cardLp.topMargin = Ui.dp(this, 14f)
        b.addView(card, cardLp)

        val btns = Ui.row(this)
        mfaSent = Ui.actionCentered(this, "我已发送", IconView.CHECK, true)
        mfaSent!!.setOnClickListener { startMfaCheck() }
        btns.addView(mfaSent, Ui.lp(0, Ui.dp(this, 52f), 1f))
        val cancel = Ui.action(this, "返回", -1, false)
        cancel.setOnClickListener { closeMfa(null) }
        val cxl = Ui.lp(Ui.dp(this, 100f), Ui.dp(this, 52f))
        cxl.leftMargin = Ui.dp(this, 10f)
        btns.addView(cancel, cxl)
        val bl = Ui.lp(-1, -2)
        bl.topMargin = Ui.dp(this, 14f)
        b.addView(btns, bl)
        mfaStatus = Ui.text(this, "", 13f, Ui.TEXT_3, false)
        mfaStatus!!.gravity = Gravity.CENTER_HORIZONTAL
        mfaStatus!!.visibility = View.GONE
        val sl = Ui.lp(-1, -2)
        sl.topMargin = Ui.dp(this, 10f)
        b.addView(mfaStatus, sl)
        return b
    }

    private fun setMfaStatus(text: String?) {
        if (mfaStatus == null) return
        mfaStatus!!.text = text ?: ""
        mfaStatus!!.visibility = if (text != null && text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun showMfa(m: PhoneLogin.Mfa) {
        for (v in formViews) v?.visibility = View.GONE
        mfaNumber!!.text = m.number
        mfaContent!!.text = m.content
        val bmp = smsQr(m.number, m.content)
        if (mfaQrCol != null) mfaQrCol!!.visibility = if (bmp != null) View.VISIBLE else View.GONE
        mfaQr!!.setImageBitmap(bmp)
        mfaSent!!.isEnabled = true
        setMfaStatus("")
        mfaBox.visibility = View.VISIBLE
        realignLeft()
        mfaSent!!.requestFocus()
    }

    private fun closeMfa(message: String?) {
        mfaRound++
        account.cancelMfa()
        mfaBox.visibility = View.GONE
        realignLeft()
        for (v in formViews) v?.visibility = View.VISIBLE
        if (message != null) setPhoneStatus(message)
        else phoneStatus!!.visibility = if (phoneStatus!!.length() > 0) View.VISIBLE else View.GONE
        codeInput!!.requestFocus()
    }

    /** 每 3 秒确认一次，最多等 90 秒；用户没发或服务端还没收到时保持等待。 */
    private fun startMfaCheck() {
        val round = ++mfaRound
        val deadline = System.currentTimeMillis() + 90_000
        mfaSent!!.isEnabled = false
        setMfaStatus("正在确认短信…")
        checkMfa(round, deadline)
    }

    private fun checkMfa(round: Int, deadline: Long) {
        App.pool().execute {
            try {
                val jar = account.verifyMfa()
                Session.begin(jar)
                ui.post { if (round == mfaRound) finishToApp() }
            } catch (p: PhoneLogin.MfaPending) {
                ui.post {
                    if (round != mfaRound) return@post
                    if (System.currentTimeMillis() > deadline) {
                        mfaSent!!.isEnabled = true
                        setMfaStatus("尚未收到短信，请确认已用登录手机发送")
                        return@post
                    }
                    val left = (deadline - System.currentTimeMillis()) / 1000
                    setMfaStatus("正在等待红果确认短信…（$left 秒）")
                    ui.postDelayed({ if (round == mfaRound) checkMfa(round, deadline) }, 3000L)
                }
            } catch (t: Throwable) {
                val fm = t.message ?: "验证失败"
                ui.post { if (round == mfaRound) closeMfa(fm) }
            }
        }
    }

    private fun input(hintText: String, maxLen: Int, type: Int): EditText {
        val e = EditText(this)
        e.hint = hintText
        e.setTextSize(if (narrowLayout) 14f else if (compactLayout) 16f else 18f)
        e.setTextColor(Ui.TEXT)
        e.setHintTextColor(Ui.TEXT_4)
        e.inputType = type
        e.isSingleLine = true
        e.background = null
        e.setPadding(0, 0, 0, 0)
        e.gravity = Gravity.CENTER_VERTICAL
        e.isFocusable = true
        e.isFocusableInTouchMode = true
        e.filters = arrayOf<InputFilter>(InputFilter.LengthFilter(maxLen))
        // 电视上方向键移到输入框不会自动弹键盘：按确定 / 点击时主动弹出；并支持上下左右方向键顺畅移出输入框
        e.setOnKeyListener { _, code, ev ->
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                if (ev.action == KeyEvent.ACTION_UP) showIme(e)
                return@setOnKeyListener true
            }
            if (ev.action == KeyEvent.ACTION_DOWN) {
                if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    hideIme(e)
                    if (e === codeInput && phoneInput != null) phoneInput!!.requestFocus()
                    else if (skipBtn != null) skipBtn!!.requestFocus()
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    hideIme(e)
                    if (e === phoneInput && codeInput != null) codeInput!!.requestFocus()
                    else if (loginBtn != null) loginBtn!!.requestFocus()
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_LEFT && e.selectionStart <= 0) {
                    hideIme(e)
                    if (tabPhone != null) tabPhone!!.requestFocus()
                    return@setOnKeyListener true
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT && e === codeInput && e.selectionEnd >= e.length()) {
                    hideIme(e)
                    if (sendBtn != null) sendBtn!!.requestFocus()
                    return@setOnKeyListener true
                }
            }
            false
        }
        e.setOnClickListener { showIme(e) }
        return e
    }

    /** 输入框外壳：聚焦时整块高亮（浅底 + 主色描边），一眼看出焦点在哪。 */
    private fun field(e: EditText, prefix: String?): View {
        val row = Ui.row(this)
        row.gravity = Gravity.CENTER_VERTICAL
        val hPad = if (narrowLayout) 12f else 18f
        Ui.padding(row, hPad, 0f, hPad, 0f)
        if (prefix != null) {
            val p = Ui.text(this, prefix, if (narrowLayout) 14f else if (compactLayout) 16f else 18f, Ui.TEXT_2, true)
            row.addView(p)
            val bar = View(this)
            bar.setBackgroundColor(Ui.FILL)
            val divM = Ui.dp(this, if (narrowLayout) 8f else 14f)
            val bl = Ui.lp(Ui.dp(this, 1f), Ui.dp(this, if (narrowLayout) 18f else 22f))
            bl.leftMargin = divM
            bl.rightMargin = divM
            row.addView(bar, bl)
        }
        row.addView(e, Ui.lp(0, -1, 1f))
        paintField(row, false)
        e.setOnFocusChangeListener { _, f -> paintField(row, f) }
        return row
    }

    private fun paintField(row: View, focused: Boolean) {
        row.background = if (focused) Ui.roundStroke(this, Ui.SURFACE_2, 14f, Ui.PRIMARY, 2f) else Ui.round(this, Ui.FILL, 14f)
    }

    private fun paintSend(focused: Boolean) {
        sendBtn!!.background = Ui.round(this, if (focused) Ui.PRIMARY else Ui.TINT_PRIMARY, 14f)
        sendBtn!!.setTextColor(if (focused) Ui.ON_ACCENT else Ui.PRIMARY)
    }

    private fun showIme(e: View) {
        e.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(e, InputMethodManager.SHOW_FORCED)
    }

    private fun hideIme(e: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(e.windowToken, 0)
    }

    private fun inputLp(topDp: Int): LinearLayout.LayoutParams {
        val h = Ui.dp(this, if (narrowLayout) 42f else if (compactLayout) 48f else 56f)
        val top = Ui.dp(this, if (narrowLayout) minOf(topDp, 10).toFloat() else topDp.toFloat())
        val p = Ui.lp(-1, h)
        p.topMargin = top
        return p
    }

    /** 左侧位置固定，不随右侧高度变化而位移。 */
    private fun realignLeft() {
        if (leftColumn != null) leftColumn!!.translationY = 0f
    }

    /** 左侧三步指引：扫码与手机号两种模式各一套。 */
    private fun fillSteps(steps: Array<String>) {
        val box = stepsBox as LinearLayout
        box.removeAllViews()
        val badgeDp = if (narrowLayout) 22 else 28
        val stepSp = if (narrowLayout) 12f else if (compactLayout) 13.5f else 15f
        for (i in steps.indices) {
            val st = Ui.row(this)
            st.gravity = Gravity.CENTER_VERTICAL
            val num = Ui.text(this, (i + 1).toString(), if (narrowLayout) 12f else 14f, Ui.PRIMARY, true)
            num.gravity = Gravity.CENTER
            num.background = Ui.round(this, Ui.TINT_PRIMARY, badgeDp / 2f)
            st.addView(num, Ui.lp(Ui.dp(this, badgeDp.toFloat()), Ui.dp(this, badgeDp.toFloat())))
            val t = Ui.text(this, steps[i], stepSp, Ui.TEXT, false)
            t.setLineSpacing(Ui.dp(this, 2f).toFloat(), 1f)
            val tl = Ui.lp(0, -2, 1f)
            tl.leftMargin = Ui.dp(this, if (narrowLayout) 10f else 14f)
            st.addView(t, tl)
            val sl = Ui.lp(-1, -2)
            sl.topMargin = Ui.dp(
                this,
                if (i == 0) (if (narrowLayout) 12f else 22f) else (if (narrowLayout) 8f else 12f)
            )
            box.addView(st, sl)
        }
    }

    private fun wireFocusGraph() {
        if (skipBtn == null || tabQr == null || tabPhone == null || phoneInput == null ||
            codeInput == null || sendBtn == null || loginBtn == null
        ) return
        skipBtn!!.id = View.generateViewId()
        tabQr!!.id = View.generateViewId()
        tabPhone!!.id = View.generateViewId()
        phoneInput!!.id = View.generateViewId()
        codeInput!!.id = View.generateViewId()
        sendBtn!!.id = View.generateViewId()
        loginBtn!!.id = View.generateViewId()
        if (refreshButton != null) refreshButton!!.id = View.generateViewId()

        tabQr!!.nextFocusRightId = tabPhone!!.id
        tabQr!!.nextFocusUpId = skipBtn!!.id
        tabPhone!!.nextFocusLeftId = tabQr!!.id
        tabPhone!!.nextFocusRightId = phoneInput!!.id
        tabPhone!!.nextFocusDownId = phoneInput!!.id
        tabPhone!!.nextFocusUpId = skipBtn!!.id

        skipBtn!!.nextFocusDownId = tabQr!!.id
        skipBtn!!.nextFocusLeftId = tabPhone!!.id

        phoneInput!!.nextFocusUpId = skipBtn!!.id
        phoneInput!!.nextFocusDownId = codeInput!!.id
        phoneInput!!.nextFocusLeftId = tabPhone!!.id

        codeInput!!.nextFocusUpId = phoneInput!!.id
        codeInput!!.nextFocusDownId = loginBtn!!.id
        codeInput!!.nextFocusRightId = sendBtn!!.id
        codeInput!!.nextFocusLeftId = tabPhone!!.id

        sendBtn!!.nextFocusUpId = phoneInput!!.id
        sendBtn!!.nextFocusDownId = loginBtn!!.id
        sendBtn!!.nextFocusLeftId = codeInput!!.id

        loginBtn!!.nextFocusUpId = codeInput!!.id
        loginBtn!!.nextFocusLeftId = tabPhone!!.id
    }

    private fun switchMode(phone: Boolean, moveFocus: Boolean) {
        if (phoneMode == phone && qrSide != null) {
            paintTabs()
            if (phone && moveFocus && phoneInput != null) phoneInput!!.requestFocus()
            return
        }
        phoneMode = phone
        paintTabs()
        if (loginTitle != null) {
            loginTitle!!.text = if (phone) "手机号登录" else if (loginExpired) "请重新扫码登录" else "用红果 App 扫码登录"
        }
        qrSide!!.visibility = if (phone) View.GONE else View.VISIBLE
        fillSteps(if (phone) PHONE_STEPS else QR_STEPS)
        phoneForm!!.visibility = if (phone) View.VISIBLE else View.GONE
        if (phone) {
            generation++
            pollingGen = -1
            ui.removeCallbacks(ticker)
            App.pool().execute { account.warmDevice() }
            if (moveFocus && phoneInput != null) phoneInput!!.requestFocus()
        } else {
            if (login == null || codeExpiresAt == 0L || codeExpiresAt <= System.currentTimeMillis()) newCode()
            else {
                tick()
                poll(generation)
            }
        }
    }

    /** 手机号登录被风控挡住时，提示用户改用扫码：扫码 tab 轻微脉冲一下。 */
    private fun hintQr() {
        val tab = tabQr ?: return
        tab.animate().scaleX(1.12f).scaleY(1.12f).setDuration(180)
            .withEndAction {
                tab.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
            }.start()
    }

    private fun setPhoneStatus(text: String?) {
        if (phoneStatus == null) return
        phoneStatus!!.text = text ?: ""
        phoneStatus!!.visibility = if (text != null && text.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun doSendCode() {
        val phone = phoneInput!!.text.toString()
        if (!PhoneLogin.validCN(phone)) {
            setPhoneStatus("请输入正确的 11 位手机号")
            return
        }
        if (System.currentTimeMillis() - codeSentAt < 60_000) return
        codeSentAt = System.currentTimeMillis()
        sendBtn!!.text = "发送中…"
        setPhoneStatus("")
        App.pool().execute {
            var msg: String
            var ok = false
            try {
                account.sendCode(phone)
                msg = "验证码已发送"
                ok = true
            } catch (t: Throwable) {
                msg = t.message ?: "发送失败"
                codeSentAt = 0
            }
            val fm = msg
            val fok = ok
            ui.post {
                setPhoneStatus(if (fok) fm else "$fm · 可改用「扫码登录」")
                if (!fok) {
                    sendBtn!!.text = "发送验证码"
                    hintQr()
                } else startSendCountdown()
            }
        }
    }

    private fun startSendCountdown() {
        val task = object : Runnable {
            override fun run() {
                val left = 60 - (System.currentTimeMillis() - codeSentAt) / 1000
                if (left <= 0 || !phoneMode) {
                    sendBtn!!.text = "发送验证码"
                    return
                }
                sendBtn!!.text = "${left}s"
                ui.postDelayed(this, 1000L)
            }
        }
        task.run()
    }

    private fun doLogin() {
        val phone = phoneInput!!.text.toString()
        val code = codeInput!!.text.toString()
        if (!PhoneLogin.validCN(phone)) {
            setPhoneStatus("请输入正确的手机号")
            return
        }
        if (code.trim().length < 4) {
            setPhoneStatus("请输入验证码")
            return
        }
        setPhoneStatus("登录中…")
        App.pool().execute {
            try {
                val jar = account.smsLogin(phone, code.trim())
                Session.begin(jar)
                ui.post { finishToApp() }
            } catch (need: PhoneLogin.MfaRequired) {
                ui.post { showMfa(need.mfa) }   // 红果要求本人短信验证：引导用户完成，而不是直接失败
            } catch (t: Throwable) {
                val fm = t.message ?: "登录失败"
                ui.post {
                    setPhoneStatus("$fm · 可改用「扫码登录」")
                    hintQr()
                }
            }
        }
    }

    private fun version(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    /** 页面只要没被销毁就视为存活：后台（跳到红果 App 期间）也保持轮询，确认后能立即自动登录。 */
    private fun alive(): Boolean = !isFinishing && !isDestroyed

    /** 每秒刷新倒计时；到期自动换一张新码（连续自动换 10 次后停下，等用户手动刷新，避免长时间空转）。 */
    private fun tick() {
        ui.removeCallbacks(ticker)
        if (!alive() || codeExpiresAt == 0L) return
        val left = codeExpiresAt - System.currentTimeMillis()
        if (left <= 0) {
            codeExpiresAt = 0
            generation++   // 停止旧码轮询
            if (autoRefreshes++ < 10) {
                newCode()
                return
            }
            hint!!.text = "二维码已过期"
            countdown!!.text = ""
            countdownTrack!!.visibility = View.INVISIBLE
            refreshButton!!.visibility = View.VISIBLE
            refreshButton!!.requestFocus()
            return
        }
        val sec = ((left + 999) / 1000).toInt()
        countdown!!.text = "$sec 秒后刷新"
        val frac = max(0f, min(1f, left.toFloat() / maxOf(1L, codeExpiresAt - codeIssuedAt).toFloat()))
        countdownBar!!.pivotX = 0f
        countdownBar!!.scaleX = frac
        ui.postDelayed(ticker, 1000L)
    }

    override fun onResume() {
        super.onResume()
        Ui.enforceLandscape(this)
        if (RestMode.enforce(this)) return
        if (startupFrameDrawn) StartupGate.drawn()
        active = true
        if (Session.loggedIn()) {
            finishToApp()
            return
        }
        if (!phoneMode) {
            if (login == null || codeExpiresAt == 0L || codeExpiresAt <= System.currentTimeMillis()) newCode()
            else {
                tick()
                poll(generation)
            }   // 暂停期间轮询链已断，码还有效就接着轮询
        }
    }

    override fun onPause() {
        super.onPause()
        active = false
        ui.removeCallbacks(ticker)
    }

    /** 二维码还没就绪时点了「一键跳转」：码一到就自动接着跳。 */
    private var pendingJump = false

    private fun installed(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    /** 状态说明写进标题下方的说明行：二维码那一行是倒计时，写进去会被每秒刷新覆盖。 */
    private fun setNotice(text: String?) {
        if (loginDesc == null) return
        loginDesc!!.text = text ?: ""
        loginDesc!!.visibility = if (text == null || text.isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * 一键跳转红果授权（照搬 lvguo-mobile）：带本次二维码会话 token 的授权页，
     * 优先塞进红果 App 内置 webview 直接确认登录，其次系统浏览器打开网页版。
     * 无论走哪条路，本页的二维码轮询都保持运行，用户确认后自动进入主界面。
     */
    private fun openHongguoForLogin() {
        val qr = login
        if (qr == null || codeExpiresAt == 0L || codeExpiresAt <= System.currentTimeMillis()) {
            pendingJump = true
            setNotice("正在准备红果授权链接…")
            newCode()
            return
        }
        val open = qr.open.trim()
        if (open.isEmpty()) {
            setNotice("授权链接未就绪，请直接扫码登录")
            return
        }
        pendingJump = false
        poll(generation)   // 保证轮询链在跑：用户从红果回来能自动登录
        val has = installed(HONGGUO_PKG)
        if (has) {
            val encoded = Uri.encode(open)
            val candidates = arrayOf(
                "dragon8662://webview?url=$encoded",
                "dragonread://webview?url=$encoded",
                open
            )
            for (url in candidates) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    intent.setPackage(HONGGUO_PKG)
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (packageManager.resolveActivity(intent, 0) != null) {
                        startActivity(intent)
                        setNotice("已跳转红果 App，请在其中确认登录")
                        return
                    }
                } catch (ignored: Exception) {
                }
            }
        }
        // 没装 App 或 scheme 都被挡：用系统浏览器打开同一张授权页（网页版确认）
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(open)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            setNotice(if (has) "已打开系统浏览器，请在页面内确认登录" else "未安装红果 App，已用浏览器打开授权页")
        } catch (error: Exception) {
            setNotice("无法打开授权页面，请用另一台手机扫码")
        }
    }

    private fun newCode() {
        val gen = ++generation
        hint!!.text = "正在获取二维码…"
        refreshButton!!.visibility = View.GONE
        scannedMask!!.visibility = View.GONE
        countdown!!.text = ""
        countdownTrack!!.visibility = View.INVISIBLE
        qrImage!!.alpha = 0.25f
        App.io().execute {
            val session = QrLogin()
            try {
                session.start()
                val bmp = session.image?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                ui.post {
                    if (gen != generation || !alive()) return@post
                    login = session
                    if (bmp != null) {
                        qrImage!!.setImageBitmap(bmp)
                        qrImage!!.alpha = 1f
                    }
                    hint!!.text = "请用手机红果 App 扫码"
                    codeIssuedAt = System.currentTimeMillis()
                    codeExpiresAt = maxOf(codeIssuedAt + 5000, session.expiresAt)
                    countdownTrack!!.visibility = View.VISIBLE
                    tick()
                    poll(gen)
                    if (pendingJump) openHongguoForLogin()   // 用户先点了跳转：码一到立刻接着跳
                }
            } catch (e: Exception) {
                ui.post {
                    if (gen != generation || !alive()) return@post
                    hint!!.text = "二维码获取失败，请检查网络"
                    countdown!!.text = e.message ?: ""
                    refreshButton!!.visibility = View.VISIBLE
                    refreshButton!!.requestFocus()
                }
            }
        }
    }

    private fun poll(gen: Int) {
        if (gen != generation || !alive() || pollingGen == gen) return
        pollingGen = gen
        App.io().execute {
            val result = try {
                login?.poll()
            } catch (e: Exception) {
                null
            }
            ui.post {
                if (pollingGen == gen) pollingGen = -1
                if (gen != generation || !alive()) return@post
                if (result == QrLogin.State.CONFIRMED) {
                    onLoggedIn()
                    return@post
                }
                if (result == QrLogin.State.SCANNED) {
                    hint!!.text = "已扫码，等待手机确认"
                    scannedMask!!.visibility = View.VISIBLE
                } else if (result == QrLogin.State.EXPIRED) {
                    codeExpiresAt = System.currentTimeMillis()
                    tick()
                    return@post
                } else if (result == QrLogin.State.CANCELED) {
                    autoRefreshes = 0
                    hint!!.text = "已取消，二维码已刷新"
                    newCode()
                    return@post
                }
                ui.postDelayed({ poll(gen) }, 1800L)
            }
        }
    }

    private fun onLoggedIn() {
        codeExpiresAt = 0
        ui.removeCallbacks(ticker)
        hint!!.text = "登录成功，正在进入…"
        countdown!!.text = ""
        countdownTrack!!.visibility = View.INVISIBLE
        App.io().execute {
            try {
                Account.profile()
            } catch (ignored: Exception) {
            }
            ui.post { finishToApp() }
        }
    }

    private fun dismissLogin() {
        val cur = RootActivity.current()
        if (cur == null || cur.isFinishing) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        dismissLogin()
    }

    private fun finishToApp() {
        val cur = RootActivity.current()
        if (cur == null || cur.isFinishing) {
            startActivity(Intent(this, MainActivity::class.java))
        }
        finish()
    }
}
