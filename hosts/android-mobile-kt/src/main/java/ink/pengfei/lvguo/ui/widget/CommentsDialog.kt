package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.ui.IconView
import ink.pengfei.lvguo.ui.Ui
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** 剧评底部抽屉：全宽、上圆角、拖拽指示条，从屏幕底部滑入（红果式）。 */
class CommentsDialog private constructor(private val activity: Activity, private val id: String) {
    private var episodeId: String? = null
    private var heading: String? = null
    private var onDismiss: Runnable? = null
    private lateinit var dialog: Dialog
    private lateinit var comments: LinearLayout
    private lateinit var status: TextView
    private lateinit var more: TextView
    private var offset = 0
    private var busy = false
    private var hasMore = true
    private val seen = HashSet<String>()

    companion object {
        private val AVATAR_TINTS = intArrayOf(
            0xFF5E8BFF.toInt(), 0xFF34C759.toInt(), 0xFFFF9F0A.toInt(),
            0xFFAF52DE.toInt(), 0xFFFF6482.toInt(), 0xFF30B0C7.toInt()
        )

        @JvmStatic
        fun back(dialog: Dialog) {
            val close: View? = dialog.window?.decorView?.findViewWithTag("comments_close")
            if (close != null && !close.hasFocus()) close.requestFocus() else dialog.dismiss()
        }

        @JvmStatic
        fun show(activity: Activity, id: String) {
            show(activity, id, null, "整部剧的剧评", null)
        }

        @JvmStatic
        fun show(
            activity: Activity,
            id: String,
            episodeId: String?,
            title: String?,
            dismiss: Runnable?
        ): Dialog {
            val d = CommentsDialog(activity, id)
            d.episodeId = episodeId
            d.heading = title
            d.onDismiss = dismiss
            d.open()
            return d.dialog
        }

        /** 圆形真实头像；图片到达前显示按名字着色的首字，加载失败也不会空着。 */
        @JvmStatic
        fun avatar(c: android.content.Context, name: String, url: String?, sizeDp: Int): View {
            val frame = RoundFrame(c, sizeDp / 2f)
            var hash = 0
            for (i in name.indices) hash += name[i].code
            val first = if (name.isEmpty()) "?" else {
                val cp = name.codePointAt(0)
                name.substring(0, Character.charCount(cp))
            }
            val letter = Ui.text(c, first, if (sizeDp * 0.42f > 14f) 16f else 13f, 0xFFFFFFFF.toInt(), true)
            letter.gravity = Gravity.CENTER
            letter.setBackgroundColor(AVATAR_TINTS[abs(hash) % AVATAR_TINTS.size])
            frame.addView(letter, FrameLayout.LayoutParams(-1, -1))
            if (url != null && url.startsWith("http")) {
                val image = ImageView(c)
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                frame.addView(image, FrameLayout.LayoutParams(-1, -1))
                val px = Ui.dp(c, sizeDp.toFloat()) * 2
                ImageLoader.load(url, image, px, px)
            }
            return frame
        }
    }

    private fun open() {
        dialog = Dialog(activity)
        val panel = Ui.column(activity)
        Ui.padding(panel, 10f, 20f, 24f, 18f)
        val radius = Ui.dp(activity, 18f).toFloat()
        val bg = GradientDrawable()
        bg.setColor(Ui.SURFACE)
        bg.cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        panel.background = bg
        val handle = View(activity)
        val pill = GradientDrawable()
        pill.setColor(Ui.SEPARATOR)
        pill.cornerRadius = Ui.dp(activity, 2f).toFloat()
        handle.background = pill
        val handleRow = Ui.row(activity)
        handleRow.gravity = Gravity.CENTER
        Ui.padding(handleRow, 0f, 0f, 0f, 10f)
        handleRow.addView(handle, Ui.lp(Ui.dp(activity, 36f), Ui.dp(activity, 4f)))
        panel.addView(handleRow, Ui.lp(-1, -2))
        val head = Ui.row(activity)
        head.addView(Ui.text(activity, heading ?: "", 21f, Ui.TEXT, true), Ui.lp(0, -2, 1f))
        val close = Ui.action(activity, "关闭", IconView.CLOSE, false)
        close.setTag("comments_close")
        close.setOnClickListener { dialog.dismiss() }
        head.addView(close, Ui.lp(-2, Ui.dp(activity, 44f)))
        panel.addView(head)
        status = Ui.text(activity, "正在加载…", 12f, Ui.TEXT_3, false)
        Ui.padding(status, 0f, 10f, 0f, 12f)
        panel.addView(status)
        val scroll = FocusScrollView(activity)
        scroll.isVerticalScrollBarEnabled = false
        comments = Ui.column(activity)
        scroll.addView(comments)
        panel.addView(scroll, Ui.lp(-1, 0, 1f))
        val openedAt = SystemClock.uptimeMillis()
        val backPressed = booleanArrayOf(false)
        dialog.setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_BACK && key != KeyEvent.KEYCODE_ESCAPE && key != KeyEvent.KEYCODE_BUTTON_B) {
                return@setOnKeyListener false
            }
            if (event.downTime < openedAt) return@setOnKeyListener true
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) backPressed[0] = true
            if (event.action == KeyEvent.ACTION_UP) {
                val fresh = backPressed[0] && !event.isCanceled
                backPressed[0] = false
                if (fresh) back(dialog)
            }
            true
        }
        more = Ui.action(activity, "继续加载", -1, false)
        more.setOnClickListener { load() }
        panel.addView(more, Ui.lp(-1, Ui.dp(activity, 44f)))
        dialog.setOnDismissListener { onDismiss?.run() }
        dialog.setContentView(panel)
        dialog.show()
        val window: Window? = dialog.window
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent)
            window.setGravity(Gravity.BOTTOM)
            window.setLayout(-1, (activity.resources.displayMetrics.heightPixels * 0.72f).toInt())
        }
        panel.translationY = (1 shl 14).toFloat()
        panel.post {
            panel.translationY = panel.height.toFloat()
            panel.animate().translationY(0f).setDuration(240)
                .setInterpolator(DecelerateInterpolator(1.4f)).start()
        }
        close.requestFocus()
        load()
    }

    private fun load() {
        if (busy || !hasMore) return
        busy = true
        more.text = "正在加载…"
        App.io().execute {
            try {
                val data = Browse.comments(id, episodeId, offset)
                if (data == null) {
                    activity.runOnUiThread {
                        if (!dialog.isShowing) return@runOnUiThread
                        busy = false
                        status.text = "评论请求未完成，请重试"
                        more.text = "重试加载"
                    }
                    return@execute
                }
                activity.runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    busy = false
                    offset = data.optInt("next_offset", offset)
                    hasMore = data.optBoolean("has_more")
                    val rows: JSONArray? = data.optJSONArray("comment")
                    rows?.let { arr ->
                        for (n in 0 until arr.length()) {
                            val row = arr.optJSONObject(n) ?: continue
                            if (!seen.add(row.optString("comment_id"))) continue
                            val card = Ui.column(activity)
                            Ui.padding(card, 10f, 16f, 10f, 16f)
                            card.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                            card.isFocusable = true
                            card.setOnFocusChangeListener { v, focus ->
                                v.background = if (focus) Ui.round(activity, Ui.FILL, 16f) else null
                            }
                            val user = row.optJSONObject("user_info")
                            val name = if (user == null) "观众" else user.optString("user_name", "观众")
                            val score = row.optString("score", "")
                            val avatarUrl = if (user == null) "" else user.optString("user_avatar", user.optString("expand_user_avatar", ""))
                            val head = Ui.row(activity)
                            head.gravity = Gravity.CENTER_VERTICAL
                            head.addView(avatar(activity, name, avatarUrl, 36), Ui.lp(Ui.dp(activity, 36f), Ui.dp(activity, 36f)))
                            val who = Ui.column(activity)
                            who.addView(Ui.text(activity, name, 14f, Ui.TEXT, true))
                            who.addView(
                                Ui.text(
                                    activity,
                                    (if (score.isEmpty()) "" else "$score 分  ·  ") + row.optInt("digg_count") + " 赞",
                                    12f, Ui.TEXT_3, false
                                )
                            )
                            val wl = Ui.lp(0, -2, 1f)
                            wl.leftMargin = Ui.dp(activity, 12f)
                            head.addView(who, wl)
                            card.addView(head)
                            val body = Ui.text(activity, "", 16f, Ui.TEXT, false)
                            val content = Browse.commentText(row)
                            CommentEmoji.bind(
                                body,
                                if (content.trim().isEmpty())
                                    (if (Browse.commentImages(row).length() > 0) "[图片评论]" else "该评论内容暂不可用")
                                else content
                            )
                            body.setLineSpacing(Ui.dp(activity, 4f).toFloat(), 1f)
                            Ui.padding(body, 0f, 8f, 0f, 0f)
                            card.addView(body)
                            val lp = Ui.lp(-1, -2)
                            lp.bottomMargin = Ui.dp(activity, 12f)
                            comments.addView(card, lp)
                            val divider = View(activity)
                            divider.setBackgroundColor(Ui.SEPARATOR)
                            comments.addView(divider, Ui.lp(-1, Ui.dp(activity, 1f)))
                        }
                    }
                    status.text = "共 ${data.optLong("comment_cnt")} 条评论 · 已加载 ${seen.size} 条"
                    more.text = if (hasMore) "继续加载" else "剧评已全部加载"
                }
            } catch (error: Exception) {
                activity.runOnUiThread {
                    if (!dialog.isShowing) return@runOnUiThread
                    busy = false
                    status.text = "评论请求未完成，请重试"
                    more.text = "重试加载"
                }
            }
        }
    }
}
