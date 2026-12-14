package ink.pengfei.lvguo.ui.widget

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import ink.pengfei.lvguo.ui.compose.AppTheme
import ink.pengfei.lvguo.ui.compose.appColors

/**
 * 给「纯 View 的 Activity」里塞 ComposeView 用的最小生命周期宿主。
 *
 * PlaybackHostActivity 继承的是 android.app.Activity，不是 LifecycleOwner，而
 * AbstractComposeView 在 onAttachedToWindow 里强制要求 ViewTreeLifecycleOwner，
 * 直接 setContent 会崩。这里提供一个常驻 RESUMED 的空壳 owner，Compose 只拿它做重组调度。
 */
internal class SheetHostOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val stateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = stateController.savedStateRegistry

    init {
        stateController.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

/**
 * 建一个 miuix 风格的底部弹层 Dialog，内容用 Compose 画。
 *
 * 返回的 Dialog 交给调用方自己 show()/dismiss()，这样调用方原有的
 * settingsDialog / commentsDialog 状态机（isShowing、onDismiss、返回键）完全不用改。
 *
 * @param onBlankTap 点遮罩时的回调；传 null 表示点遮罩不关闭
 * @param onDismiss  弹层真正消失时回调（composition 已销毁）
 */
internal fun showComposeSheet(
    activity: Activity,
    onBlankTap: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    content: @Composable () -> Unit,
): Dialog {
    val dialog = Dialog(activity)
    val owner = SheetHostOwner()
    val scrim = FrameLayout(activity)
    val view = ComposeView(activity)
    // 注意：lifecycle 2.11 的 findViewTreeLifecycleOwner() 是从 parent 开始向上找的，
    // 不会读 View 自己的 tag。只给 ComposeView 设置 owner 是不够的——它在 Dialog 里挂到
    // scrim 上时，查找起点是 scrim，找不到就抛
    // 「ViewTreeLifecycleOwner not found from android.widget.FrameLayout」直接崩。
    // 所以容器（以及下面的 decorView）都必须打上同样一份 owner。
    scrim.setViewTreeLifecycleOwner(owner)
    scrim.setViewTreeSavedStateRegistryOwner(owner)
    view.setViewTreeLifecycleOwner(owner)
    view.setViewTreeSavedStateRegistryOwner(owner)
    view.setContent {
        AppTheme {
            val colors = appColors()
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color(0x73000000))
                        .clickable(enabled = onBlankTap != null) { onBlankTap?.invoke() }
                )
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .wrapContentHeight()
                            // 吃掉落在弹层上的点击，避免穿透到遮罩把弹层关掉
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) {}
                            .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                            .background(colors.surface),
                    ) { content() }
                }
            }
        }
    }
    scrim.addView(view, FrameLayout.LayoutParams(-1, -1))
    dialog.setContentView(scrim)
    dialog.window?.let { window ->
        // decor 挂在另一棵 ViewRootImpl 上，同样要挂 owner，
        // 否则从 decor 起始的查找链路仍然会断。
        window.decorView.setViewTreeLifecycleOwner(owner)
        window.decorView.setViewTreeSavedStateRegistryOwner(owner)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.setGravity(Gravity.BOTTOM)
        // 让 Compose 自己吃 ime / navigationBars inset，弹层才能被输入法顶上去
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setLayout(-1, -1)
    }
    dialog.setOnDismissListener {
        owner.destroy()
        onDismiss?.invoke()
    }
    return dialog
}
