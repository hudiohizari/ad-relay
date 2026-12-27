package dev.hizari.adrelay

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.useContents
import platform.Foundation.NSSelectorFromString
import platform.UIKit.UIDevice
import platform.UIKit.UIInterfaceOrientationMask
import platform.UIKit.UIModalPresentationFullScreen
import platform.UIKit.UIStatusBarStyle
import platform.UIKit.UIStatusBarStyleDarkContent
import platform.UIKit.UIStatusBarStyleLightContent
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController
import platform.objc.class_addMethod
import platform.objc.object_getClass

/** The screen of the link cards. Its time stands still while something lies over it or the app is not [active]. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AdPageController(
    private val page: PageSession,
    turns: UIInterfaceOrientationMask,
    private val active: () -> Boolean,
    private val gone: () -> Unit,
) : UIViewController(nibName = null, bundle = null) {
    private val state = PageState()

    init {
        setModalPresentationStyle(UIModalPresentationFullScreen)
        pageTurns = turns
        // A category holds the method that UIKit asks, and Kotlin cannot override those. Adding it twice does nothing.
        val answer = staticCFunction<COpaquePointer?, COpaquePointer?, ULong> { _, _ -> pageTurns }
        class_addMethod(object_getClass(this), NSSelectorFromString("supportedInterfaceOrientations"), answer.reinterpret(), "Q@:")
    }

    override fun viewDidLoad() {
        super.viewDidLoad()
        // Not this controller: Compose keeps what it draws, and the two would hold each other for good.
        val page = page
        val state = state
        val active = active
        // A game not made with Compose may lack the line for fast screens in its Info.plist, and Compose would end the app for that.
        val content = ComposeUIViewController({ enforceStrictPlistSanityCheck = false }) {
            Box(Modifier.consumeWindowInsets(state.outdated())) { LinkPage(page, state.inFront && active()) }
        }
        addChildViewController(content)
        content.view.setFrame(view.bounds)
        content.view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        view.addSubview(content.view)
        content.didMoveToParentViewController(this)
    }

    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        state.safeArea = view.safeAreaInsets.useContents { WindowInsets(left.dp, top.dp, right.dp, bottom.dp) }
    }

    override fun viewDidAppear(animated: Boolean) {
        super.viewDidAppear(animated)
        state.inFront = true
        // Also when something of the phone's own lies over the app just now: the ad is open, and the game has to wait for it.
        page.opened()
    }

    override fun viewWillDisappear(animated: Boolean) {
        state.inFront = false
        super.viewWillDisappear(animated)
    }

    override fun viewDidDisappear(animated: Boolean) {
        super.viewDidDisappear(animated)
        if (isBeingDismissed()) gone()
    }

    override fun preferredStatusBarStyle(): UIStatusBarStyle = if (page.darkStatusIcons) UIStatusBarStyleDarkContent else UIStatusBarStyleLightContent
}

private class PageState {
    var inFront by mutableStateOf(false)
    var safeArea by mutableStateOf<WindowInsets?>(null)

    /**
     * Compose also counts the safe area of the game's screen, which stays as it was while this page covers it and the phone turns.
     * An iPad has the same safe area either way, and there Compose leaves room for the buttons of the window.
     */
    @Composable
    fun outdated(): WindowInsets {
        if (UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad) return WindowInsets(0)
        return WindowInsets.safeDrawing.exclude(safeArea ?: return WindowInsets(0))
    }
}

/** The directions of the page that is open; there is one at a time. */
private var pageTurns: UIInterfaceOrientationMask = 0uL
