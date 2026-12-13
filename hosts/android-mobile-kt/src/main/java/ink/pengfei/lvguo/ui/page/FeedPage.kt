package ink.pengfei.lvguo.ui.page

import android.view.View
import android.view.ViewGroup
import ink.pengfei.lvguo.ui.Page

/** The shared player lives inside the main shell; navigating never starts another Activity. */
class FeedPage : Page() {
    override fun build(): View {
        val player = host!!.feedView()
        if (player.parent is ViewGroup) (player.parent as ViewGroup).removeView(player)
        return player
    }

    override fun onShow() {
        host!!.showFeed()
    }

    override fun onHide() {
        host!!.hideFeed()
    }

    override fun focusFirst() {
        host!!.focusFeed()
    }

    override fun returnToTop(): Boolean = false
}
