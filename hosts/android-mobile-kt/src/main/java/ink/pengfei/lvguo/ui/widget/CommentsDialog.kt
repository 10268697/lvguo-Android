package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import ink.pengfei.lvguo.App
import ink.pengfei.lvguo.img.ImageLoader
import ink.pengfei.lvguo.net.Browse
import ink.pengfei.lvguo.net.Session
import ink.pengfei.lvguo.ui.Ui
import ink.pengfei.lvguo.ui.compose.T
import ink.pengfei.lvguo.ui.compose.appColors
import org.json.JSONObject
import kotlin.math.abs

/**
 * 剧评 / 分集评论底部抽屉（Compose + miuix 视觉）。
 *
 * 与播放页其它弹层共用同一套 AppTheme 调色板与圆角语言；支持真正的游标翻页、
 * 顶层发表评论、以及对单条评论回复。
 */
class CommentsDialog private constructor(
    private val activity: Activity,
    private val seriesId: String,
    private val episodeId: String?,
    private val heading: String,
    private val dismissed: Runnable?,
) {
    private data class CommentRow(
        val commentId: String,
        val name: String,
        val avatar: String,
        val text: String,
        val likes: Long,
        val mine: Boolean,
        val replyCount: Long,
        val replyToName: String? = null,
    )

    private val main = Handler(Looper.getMainLooper())
    private val rows = mutableStateListOf<CommentRow>()
    private val busy = mutableStateOf(false)
    private val hasMore = mutableStateOf(false)
    private val total = mutableStateOf(0L)
    private val hint = mutableStateOf("正在加载…")
    private val draft = mutableStateOf("")
    private val sending = mutableStateOf(false)
    private val replyTo = mutableStateOf<CommentRow?>(null)
    private val seen = HashSet<String>()
    private var cursor = ""
    private var endReached = false
    private lateinit var dialog: Dialog

    companion object {
        private val AVATAR_TINTS = intArrayOf(
            0xFF5E8BFF.toInt(), 0xFF34C759.toInt(), 0xFFFF9F0A.toInt(),
            0xFFAF52DE.toInt(), 0xFFFF6482.toInt(), 0xFF30B0C7.toInt()
        )

        @JvmStatic
        fun back(dialog: Dialog) {
            dialog.dismiss()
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
            val d = CommentsDialog(activity, id, episodeId, title ?: "剧评", dismiss)
            d.open()
            return d.dialog
        }

        /** 圆形真实头像；图片到达前显示按名字着色的首字，加载失败也不会空着。 */
        @JvmStatic
        fun avatar(c: Context, name: String, url: String?, sizeDp: Int): View {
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
        dialog = showComposeSheet(
            activity,
            onBlankTap = { dialog.dismiss() },
            onDismiss = { dismissed?.run() },
        ) {
            Body()
        }
        dialog.show()
        load()
    }

    // ---------------------------------------------------------------- 数据

    private fun load() {
        if (busy.value || endReached) return
        busy.value = true
        hint.value = "正在加载…"
        val at = cursor
        App.io().execute {
            val data = try {
                Browse.comments(seriesId, episodeId, at)
            } catch (error: Throwable) {
                message("评论加载失败", error)
                main.post {
                    busy.value = false
                    hint.value = error.message ?: "评论加载失败，点这里重试"
                }
                return@execute
            }
            if (data == null) {
                main.post {
                    busy.value = false
                    hint.value = "评论加载失败，点这里重试"
                }
                return@execute
            }
            val next = data.optString("next_cursor").orEmpty()
            val more = data.optBoolean("has_more", false) && next.isNotEmpty() && next != at
            val added = ArrayList<CommentRow>()
            val arr = data.optJSONArray("comment")
            if (arr != null) {
                for (n in 0 until arr.length()) {
                    val it = arr.optJSONObject(n) ?: continue
                    val cid = it.optString("comment_id")
                    if (cid.isEmpty() || !seen.add(cid)) continue
                    added.add(row(it))
                }
            }
            main.post {
                busy.value = false
                rows.addAll(added)
                cursor = next
                hasMore.value = more
                endReached = !more
                total.value = data.optLong("comment_cnt", rows.size.toLong())
                hint.value = when {
                    rows.isEmpty() -> "还没有评论，来说两句"
                    more -> "继续加载"
                    else -> if (total.value > rows.size) "已加载 ${rows.size} / ${total.value} 条" else "已全部加载"
                }
            }
        }
    }

    private fun row(it: JSONObject): CommentRow {
        val user = it.optJSONObject("user_info")
        val name = user?.optString("user_name").orEmpty().ifEmpty { "观众" }
        val avatar = user?.optString("user_avatar").orEmpty()
        return CommentRow(
            commentId = it.optString("comment_id"),
            name = name,
            avatar = avatar,
            text = Browse.commentText(it),
            likes = it.optLong("digg_count"),
            mine = it.optBoolean("is_mine"),
            replyCount = it.optLong("reply_count"),
        )
    }

    private fun send() {
        val text = draft.value.trim()
        if (text.isEmpty() || sending.value) return
        val target = replyTo.value
        sending.value = true
        hint.value = if (target == null) "正在发布…" else "正在回复…"
        App.io().execute {
            val res = try {
                if (target == null) Browse.sendComment(seriesId, episodeId, text)
                else Browse.replyComment(seriesId, episodeId, target.commentId, text)
            } catch (error: Throwable) {
                main.post {
                    sending.value = false
                    hint.value = error.message ?: "发送失败"
                }
                return@execute
            }
            val profile = Session.profile()
            main.post {
                sending.value = false
                if (res == null) {
                    hint.value = "发送失败，请重试"
                    return@post
                }
                val id = res.optString("id").orEmpty()
                if (id.isNotEmpty()) seen.add(id)
                val mine = CommentRow(
                    commentId = id.ifEmpty { "local_${System.currentTimeMillis()}" },
                    name = res.optString("user").orEmpty().ifEmpty { profile.name.ifEmpty { "我" } },
                    avatar = res.optString("avatar").orEmpty().ifEmpty { profile.avatar },
                    text = res.optString("text").orEmpty().ifEmpty { text },
                    likes = 0,
                    mine = true,
                    replyCount = 0,
                    replyToName = target?.name,
                )
                rows.add(0, mine)
                draft.value = ""
                replyTo.value = null
                hint.value = if (target == null) "已发布" else "已回复 @${target.name}"
            }
        }
    }

    private fun message(tag: String, error: Throwable) {
        android.util.Log.w("LvguoComments", "$tag: ${error.message}")
    }

    // ---------------------------------------------------------------- 界面

    @Composable
    private fun Body() {
        val c = appColors()
        val listState = rememberLazyListState()
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        LaunchedEffect(lastVisible, rows.size, hasMore.value) {
            if (rows.isNotEmpty() && hasMore.value && !busy.value && lastVisible >= rows.size - 2) load()
        }
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.separator)
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                T(heading, 20, c.text, true)
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.surface2)
                        .clickable { dialog.dismiss() }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) { T("关闭", 13, c.text2) }
            }
            // 顶部这行既是状态也是入口：看到「继续加载」时用户会想直接点它，
            // 所以未在加载中就允许点击触发下一页。
            T(
                hint.value, 12, c.text3,
                modifier = Modifier
                    .padding(start = 20.dp, top = 2.dp, bottom = 6.dp)
                    .clickable(enabled = !busy.value) {
                        if (endReached && !busy.value) endReached = false
                        load()
                    }
            )

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                items(rows, key = { it.commentId }) { row ->
                    CommentItem(row) { replyTo.value = row }
                    Box(Modifier.fillMaxWidth().padding(start = 62.dp).height(1.dp).background(c.separator.copy(alpha = 0.55f)))
                }
                item {
                    Box(
                        Modifier.fillMaxWidth().padding(vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(c.surface2)
                                .clickable(enabled = !busy.value) {
                                    if (endReached && busy.value.not()) endReached = false
                                    load()
                                }
                                .padding(horizontal = 18.dp, vertical = 8.dp),
                        ) { T(hint.value, 13, c.text2) }
                    }
                }
            }

            InputBar()
        }
    }

    @Composable
    private fun CommentItem(row: CommentRow, onReply: () -> Unit) {
        val c = appColors()
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)) {
            AvatarView(row.name, row.avatar, 34)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T(row.name, 13, c.text2, true, maxLines = 1)
                    if (row.mine) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.tint)
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        ) { T("我", 10, c.accent, true) }
                    }
                    Spacer(Modifier.weight(1f))
                    T(
                        "回复", 12, c.text3,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onReply() }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                if (row.replyToName != null) {
                    T("回复 @${row.replyToName}", 12, c.accent, modifier = Modifier.padding(bottom = 2.dp))
                }
                EmojiText(
                    text = if (row.text.isBlank()) "[图片评论]" else row.text,
                    color = Ui.TEXT,
                )
                if (row.likes > 0 || row.replyCount > 0) {
                    Spacer(Modifier.height(5.dp))
                    val meta = buildString {
                        if (row.likes > 0) append("${row.likes} 赞")
                        if (row.replyCount > 0) {
                            if (isNotEmpty()) append("  ·  ")
                            append("${row.replyCount} 条回复")
                        }
                    }
                    T(meta, 11, c.text3)
                }
            }
        }
    }

    @Composable
    private fun InputBar() {
        val c = appColors()
        Column(
            Modifier
                .fillMaxWidth()
                .background(c.surface)
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
        ) {
            val target = replyTo.value
            if (target != null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    T("回复 @${target.name}", 12, c.accent, modifier = Modifier.weight(1f), maxLines = 1)
                    T(
                        "取消", 12, c.text3,
                        modifier = Modifier.clickable { replyTo.value = null }.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(c.surface2)
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = draft.value,
                    onValueChange = { if (it.length <= 200) draft.value = it },
                    modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                    textStyle = TextStyle(fontSize = 14.sp, color = c.text),
                    cursorBrush = SolidColor(c.accent),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.value.isEmpty()) {
                                T(if (target == null) "说点什么…" else "回复 @${target.name}…", 14, c.text3)
                            }
                            inner()
                        }
                    },
                )
                val enabled = draft.value.isNotBlank() && !sending.value
                Box(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (enabled) c.accent else c.separator)
                        .clickable(enabled = enabled) { send() }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    T(
                        when {
                            sending.value -> "发送中"
                            target != null -> "回复"
                            else -> "发送"
                        },
                        13, if (enabled) Color(Ui.ON_ACCENT) else c.text3, true,
                    )
                }
            }
        }
    }

    @Composable
    private fun AvatarView(name: String, url: String, size: Int) {
        AndroidView(
            factory = { ctx -> avatar(ctx, name, url, size) },
            modifier = Modifier.size(size.dp),
        )
    }

    @Composable
    private fun EmojiText(text: String, color: Int) {
        AndroidView(
            factory = { ctx ->
                TextView(ctx).apply {
                    setTextColor(color)
                    textSize = 14.5f
                    setLineSpacing(Ui.dp(ctx, 4f).toFloat(), 1f)
                    setBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
            },
            update = { view ->
                view.setTextColor(color)
                CommentEmoji.bind(view, text)
            },
        )
    }
}
