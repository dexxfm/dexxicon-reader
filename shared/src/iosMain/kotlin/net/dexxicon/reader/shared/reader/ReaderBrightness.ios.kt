package net.dexxicon.reader.shared.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCAction
import kotlinx.cinterop.useContents
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSSelectorFromString
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIGestureRecognizer
import platform.UIKit.UIGestureRecognizerDelegateProtocol
import platform.UIKit.UIGestureRecognizerStateBegan
import platform.UIKit.UIGestureRecognizerStateChanged
import platform.UIKit.UIPanGestureRecognizer
import platform.UIKit.UIScreen
import platform.UIKit.UITouch
import platform.UIKit.UITouchPhase
import platform.UIKit.UIView
import platform.darwin.NSObject

@Composable
internal actual fun rememberReaderBrightness(enabled: Boolean): ReaderBrightness {
    val brightness = remember {
        val screen = UIScreen.mainScreen
        PausableBrightness(read = { screen.brightness.toFloat() }, write = { screen.brightness = it.toDouble() })
    }
    DisposableEffect(brightness, enabled) {
        // iOS keeps an app's brightness after the app is left, until the device is locked.
        val centre = NSNotificationCenter.defaultCenter
        val left = centre.addObserverForName(
            UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue,
        ) { brightness.pause() }
        val back = centre.addObserverForName(
            UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue,
        ) { brightness.resume() }
        onDispose {
            centre.removeObserver(left)
            centre.removeObserver(back)
            brightness.restore()
        }
    }
    return brightness
}

/**
 * The drag on iPhone and iPad. The page is a native view, and Compose stops seeing a touch on it
 * after a moment, which would lose any drag that starts slowly; so this is a native recognizer.
 */
@Composable
internal actual fun Modifier.readerBrightnessGesture(brightness: ReaderBrightness, enabled: Boolean): Modifier {
    val view = LocalUIViewController.current.view
    val density = LocalDensity.current.density
    val drag = remember(view, brightness) { BrightnessDrag(view, brightness) }
    DisposableEffect(drag, enabled) {
        if (enabled) drag.attach()
        onDispose { drag.detach() }
    }
    return this
        .onGloballyPositioned { page ->
            val bounds = page.boundsInRoot()
            drag.page = Rect(bounds.left / density, bounds.top / density, bounds.right / density, bounds.bottom / density)
        }
        .pointerInput(drag) {
            // A finger in the page's margin is Compose's. When the other one is on the native page,
            // Compose stops following both and reports them as lifted, which would look like a tap
            // in the margin and turn the page.
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val notATap = event.type == PointerEventType.Release && drag.fingers > 1
                    if (drag.active || notATap) event.changes.forEach { it.consume() }
                }
            }
        }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private class BrightnessDrag(
    private val view: UIView,
    private val brightness: ReaderBrightness,
) : NSObject(), UIGestureRecognizerDelegateProtocol {
    /** Where the page is, in [view]'s points. */
    var page: Rect = Rect.Zero

    private val pan = UIPanGestureRecognizer(this, NSSelectorFromString("dragged:")).apply {
        minimumNumberOfTouches = 2u
        maximumNumberOfTouches = 2u
        delegate = this@BrightnessDrag
    }
    private var start = 0f

    val active: Boolean get() = pan.isActive()

    /** How many fingers are on the page now. */
    val fingers: Int
        get() {
            forgetLifted()
            return landed.size
        }

    /** Where each finger landed. */
    private val landed = mutableMapOf<UITouch, Offset>()

    /** Scrolling, zooming and page turns that follow the same fingers; stopped once the drag starts. */
    private val others = mutableSetOf<UIGestureRecognizer>()

    fun attach() = view.addGestureRecognizer(pan)
    fun detach() = view.removeGestureRecognizer(pan)

    override fun gestureRecognizer(gestureRecognizer: UIGestureRecognizer, shouldReceiveTouch: UITouch): Boolean {
        forgetLifted()
        if (landed.isEmpty()) others.clear()
        val at = shouldReceiveTouch.locationInView(view).useContents { Offset(x.toFloat(), y.toFloat()) }
        if (at !in page) return false
        landed[shouldReceiveTouch] = at
        return true
    }

    override fun gestureRecognizerShouldBegin(gestureRecognizer: UIGestureRecognizer): Boolean {
        forgetLifted()
        if (pan.numberOfTouches != 2uL || landed.size != 2 || page.height <= 0f) return false
        val (one, two) = landed.values.toList()
        val corner = page.topLeft
        if (!startsOnBrightnessSide(one - corner, two - corner, page.width)) return false
        // UIKit doesn't say which finger is which: take the pairing that moved the least.
        val (first, second) = listOf(touch(0u), touch(1u)).let { (a, b) ->
            val straight = (a - one).getDistance() + (b - two).getDistance()
            val crossed = (b - one).getDistance() + (a - two).getDistance()
            if (straight <= crossed) a to b else b to a
        }
        return twoFingerDrag(one, two, first, second, slop = 0f) == TwoFingerDrag.BRIGHTNESS
    }

    override fun gestureRecognizer(
        gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWithGestureRecognizer: UIGestureRecognizer,
    ): Boolean {
        others += shouldRecognizeSimultaneouslyWithGestureRecognizer
        return true
    }

    @ObjCAction
    fun dragged(recognizer: UIPanGestureRecognizer) {
        when (recognizer.state) {
            UIGestureRecognizerStateBegan -> {
                start = brightness.current()
                stopOthers()
            }
            UIGestureRecognizerStateChanged -> {
                brightness.set(brightnessAfterDrag(start, translation().y, page.height))
                stopOthers()
            }
        }
    }

    /** Switching a recognizer off and on again cancels what it was doing. */
    private fun stopOthers() = others.filter { it.isActive() }.forEach {
        it.enabled = false
        it.enabled = true
    }

    /** A finger that lifted and landed again is a new touch: only the ones still down count. */
    private fun forgetLifted() {
        landed.keys.removeAll {
            it.phase == UITouchPhase.UITouchPhaseEnded || it.phase == UITouchPhase.UITouchPhaseCancelled
        }
    }

    private fun UIGestureRecognizer.isActive() =
        state == UIGestureRecognizerStateBegan || state == UIGestureRecognizerStateChanged

    private fun touch(index: ULong) =
        pan.locationOfTouch(index, view).useContents { Offset(x.toFloat(), y.toFloat()) }

    private fun translation() = pan.translationInView(view).useContents { Offset(x.toFloat(), y.toFloat()) }
}
