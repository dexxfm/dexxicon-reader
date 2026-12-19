import UIKit
import SharedKit

/// issue #805 — Curl for the readers whose page is a native view: Readium's PDF and EPUB
/// navigators. Readium Swift has no hook for its own page transition, so the curl is drawn over
/// the navigator from stills of it:
///
/// 1. A still is taken of the page as it is and laid over the navigator, the same picture, so
///    nothing changes on screen.
/// 2. The navigator moves a page underneath with no animation, and a still is taken of the page
///    it moved to once it has drawn it.
/// 3. The shared Compose renderer and physics (`PageCurlController` in `:shared`, the same curl
///    as the comic reader's) curl the first still away over the second, under the finger.
/// 4. The overlay goes once the navigator shows the page the turn ended on: a turn let go of
///    before the middle moves the navigator back first.
///
/// Only clear sideways pans that start straight away are taken from the navigator, never with
/// text selected or the page zoomed in, so choosing text, highlights and footnotes work as before.
/// Taps, and turns made by Read aloud and Read along, play a short curl.
@MainActor
final class PageCurlTurner: NSObject {
    /// The Kotlin side, which `PageCurlOverlay` draws over the navigator.
    let controller = PageCurlController()

    /// Curl is in effect: chosen, not under the E-ink theme, Reduce Motion off, and the book paginated.
    var isOn: () -> Bool = { false }
    /// The book reads right to left: it turns from the left.
    var isRTL: () -> Bool = { false }
    /// Two pages side by side: the one on the free-edge side turns over the spine.
    var isSpread: () -> Bool = { false }
    /// Text is selected, or the page is zoomed in: the page view keeps its swipes.
    var isSelecting: () -> Bool = { false }
    var isZoomed: () -> Bool = { false }
    /// Moves the navigator a page with no animation; false when there's no page that way.
    var move: (_ readingForward: Bool) async -> Bool = { _ in false }
    /// The view that fills the overlay's box: its stills are what curls.
    var stillView: () -> UIView? = { nil }
    /// The navigator's view: a finger on it can turn the page.
    var pageView: () -> UIView? = { nil }
    /// issue #813 — the page the navigator shows, in the still view, when it's smaller than the view
    /// (a PDF page letterboxed in grey), and the spine between two pages; nil: the whole view turns.
    var pageRect: () -> (rect: CGRect, spine: CGFloat?)? = { nil }
    /// Where in the book the navigator is (0 to 1), and what it shows, for turns made elsewhere.
    var place: () -> (progression: Double?, key: String?) = { (nil, nil) }
    /// A forward turn made by a finger: whether it turned (the EPUB reader's end of the book).
    var onForwardDrag: ((Bool) -> Void)?

    private let pan = UIPanGestureRecognizer()
    private var touchDownAt: TimeInterval = 0
    /// Where the finger came down, in the page view: travel counts from here, not from where the
    /// pan was recognized (UIKit leaves out the first few points), so the page stays under the finger.
    private var touchDownPoint = CGPoint.zero
    /// The finger came down on the page view itself; otherwise on the paper round it (issue #856).
    private var touchDownOnPage = true
    private var dragTurn: DragTurn?
    /// issue #809 — counts the turns `cancel()` has stopped: a turn begun before the last one leaves
    /// the page and the overlay alone from then on.
    private var generation = 0

    /// What happened to a turn played without a finger.
    enum Played {
        /// Curl isn't used for it: turn the page as before.
        case notCurled
        /// It curled; whether there was a page to turn to.
        case curled(turned: Bool)
        /// Another turn is still finishing: this one is dropped.
        case dropped
    }

    /// Takes clear sideways pans for the curl, on [view]: the reader's, which holds both the
    /// navigator and the margins round it (Compose's), where a page is grabbed by its corner.
    func install(on view: UIView) {
        pan.addTarget(self, action: #selector(panned(_:)))
        pan.delegate = self
        pan.maximumNumberOfTouches = 1
        view.addGestureRecognizer(pan)
    }

    /// The reader's settings changed: Curl may have been turned on or off.
    func refresh() {
        pan.isEnabled = isOn()
    }

    /// issue #809 — the layout is changing (the device turns, a window resizes): a turn under way
    /// stops where it is, as on Android. Its stills are of the old layout, so the overlay goes at
    /// once, and nothing is undone: the page stays wherever the navigator has it, for the new
    /// layout to place.
    func cancel() {
        guard controller.busy || dragTurn != nil else { return }
        generation += 1
        dragTurn = nil
        // The finger's pan ends too, so the rest of it doesn't slide the page or start a turn.
        if pan.state == .began || pan.state == .changed {
            pan.isEnabled = false
            refresh()
        }
        controller.end()
    }

    /// The turn begun at [generation] hasn't been stopped by `cancel()`.
    private func live(_ generation: Int) -> Bool {
        generation == self.generation
    }

    // MARK: Turns played without a finger

    /// A tap (or a margin swipe) turns the page.
    func playTurn(readingForward: Bool) async -> Played {
        guard isOn() else { return .notCurled }
        if controller.busy { return .dropped }
        guard !isSelecting(), !isZoomed(), let still = takeStill(), cover(with: still) else { return .notCurled }
        let turn = generation
        _ = controller.beginPlayed(readingForward: readingForward, rtl: isRTL(), spread: isSpread())
        await coverShown()
        // Stopped before the page moved: it stays where it is.
        guard live(turn) else { return .dropped }
        guard await move(readingForward) else {
            if live(turn) { controller.end() }
            return .curled(turned: false)
        }
        guard live(turn) else { return .curled(turned: true) }
        await showOther(turn)
        guard live(turn) else { return .curled(turned: true) }
        await play()
        if live(turn) { controller.end() }
        return .curled(turned: true)
    }

    /// Read aloud or Read along moves the navigator with [go]: a page turn it makes curls.
    func follow(_ go: @escaping () async -> Void) async {
        guard isOn(), !controller.busy, !isZoomed(), let still = takeStill(), cover(with: still) else {
            await go()
            return
        }
        let turn = generation
        let before = place()
        await coverShown()
        await go()
        guard live(turn) else { return }
        let after = place()
        let direction = StillCurlKt.pageCurlMoveDirection(
            before: before.progression.map { KotlinDouble(double: $0) },
            after: after.progression.map { KotlinDouble(double: $0) },
            moved: before.key != after.key
        )
        guard direction != 0,
              controller.beginPlayed(readingForward: direction > 0, rtl: isRTL(), spread: isSpread()) else {
            controller.end()
            return
        }
        await showOther(turn)
        guard live(turn) else { return }
        await play()
        if live(turn) { controller.end() }
    }

    // MARK: Turns made by a finger

    @objc private func panned(_ pan: UIPanGestureRecognizer) {
        let state = pan.state
        let over = state == .ended || state == .cancelled || state == .failed
        guard let turn = dragTurn, let space = stillView() else {
            if over { dragTurn = nil }
            return
        }
        if over { dragTurn = nil }
        guard !turn.ignored else { return }
        let travel = travel(in: space)
        switch state {
        case .began:
            turn.readingForward = turn.physicallyForward != isRTL()
            // Where the finger came down: the curl takes the corner nearest to it.
            let grabY = touchDownPoint.y
            guard controller.beginDrag(
                readingForward: turn.readingForward, rtl: isRTL(), spread: isSpread(), grabY: Double(grabY)
            ) else {
                controller.end()
                turn.ignored = true
                return
            }
            controller.drag(dx: Double(travel.x), dy: Double(travel.y))
            let readingForward = turn.readingForward
            let moving = Task { await self.moveAndShowOther(readingForward, turn.generation) }
            turn.moveTask = moving
            Task {
                guard !(await moving.value), self.live(turn.generation) else { return }
                // No page that way (the start or end of the book): the page lies back down.
                turn.blocked = true
                await self.layBack()
                if self.live(turn.generation) { self.controller.end() }
            }
        case .changed:
            if !turn.blocked { controller.drag(dx: Double(travel.x), dy: Double(travel.y)) }
        default:
            let velocity = state == .ended ? pan.velocity(in: space).x : 0
            // A quick flick can end with no move reported since it began: the page catches up first.
            if state == .ended, !turn.blocked { controller.drag(dx: Double(travel.x), dy: Double(travel.y)) }
            let width = space.bounds.width
            Task { await self.letGo(turn, travel: travel.x, velocity: velocity, width: width) }
        }
    }

    private func travel(in space: UIView) -> CGPoint {
        let at = pan.location(in: space)
        return CGPoint(x: at.x - touchDownPoint.x, y: at.y - touchDownPoint.y)
    }

    private func letGo(_ turn: DragTurn, travel: CGFloat, velocity: CGFloat, width: CGFloat) async {
        let turned = turn.blocked ? false : await release(velocityX: Double(velocity))
        let moved = await turn.moveTask?.value ?? false
        // Stopped by a change of layout: the page stays wherever the navigator has it.
        guard live(turn.generation) else { return }
        guard moved else {
            // A forward turn past the last page goes on to the end of the book, as a tap does.
            if turn.readingForward {
                let toward: (CGFloat) -> Double = { Double(turn.physicallyForward ? -$0 : $0) }
                if StillCurlKt.pageCurlWouldTurn(along: toward(travel), velocity: toward(velocity), pageWidth: Double(width)) {
                    onForwardDrag?(false)
                }
            }
            return
        }
        if turned {
            if turn.readingForward { onForwardDrag?(true) }
        } else {
            // Let go before the middle: the navigator goes back to the page that's laid back down.
            _ = await move(!turn.readingForward)
            await settle()
        }
        if live(turn.generation) { controller.end() }
    }

    private func moveAndShowOther(_ readingForward: Bool, _ generation: Int) async -> Bool {
        await coverShown()
        guard live(generation), await move(readingForward) else { return false }
        await showOther(generation)
        return true
    }

    /// The navigator has moved: once it has drawn the page, a still of it goes under (or over) the curl.
    private func showOther(_ generation: Int) async {
        await settle()
        if live(generation) { controller.setOther(still: takeStill()) }
    }

    /// Whether a scroll view in [view] is zoomed in past its smallest scale: a fixed-layout page, say.
    static func zoomedIn(_ view: UIView) -> Bool {
        if let scroll = view as? UIScrollView, scroll.maximumZoomScale > scroll.minimumZoomScale,
           scroll.zoomScale > scroll.minimumZoomScale * 1.01 {
            return true
        }
        return view.subviews.contains { zoomedIn($0) }
    }

    /// Lays [still] over the navigator for a turn, the curl taking the page the navigator shows.
    private func cover(with still: PageCurlStill) -> Bool {
        guard controller.cover(still: still) else { return false }
        if let page = pageRect() {
            controller.usePage(
                left: Double(page.rect.minX),
                top: Double(page.rect.minY),
                right: Double(page.rect.maxX),
                bottom: Double(page.rect.maxY),
                spine: page.spine.map { Double($0) } ?? .nan
            )
        }
        return true
    }

    // MARK: Stills

    /// A still of the page view as it shows now, at the screen's resolution; nil if it can't be taken.
    private func takeStill() -> PageCurlStill? {
        guard let view = stillView() else { return nil }
        return Self.still(of: view)
    }

    private static func still(of view: UIView) -> PageCurlStill? {
        let bounds = view.bounds
        let scale = view.window?.screen.scale ?? view.traitCollection.displayScale
        let width = Int((bounds.width * scale).rounded())
        let height = Int((bounds.height * scale).rounded())
        guard width > 0, height > 0,
              let space = CGColorSpace(name: CGColorSpace.sRGB),
              let context = CGContext(
                  data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4, space: space,
                  bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
              ) else { return nil }
        // UIKit draws top-down.
        context.translateBy(x: 0, y: CGFloat(height))
        context.scaleBy(x: scale, y: -scale)
        UIGraphicsPushContext(context)
        let drawn = view.drawHierarchy(in: bounds, afterScreenUpdates: false)
        UIGraphicsPopContext()
        guard drawn, let pixels = context.data else { return nil }
        // Read in place: Kotlin copies the pixels before this returns.
        let data = Data(bytesNoCopy: pixels, count: context.bytesPerRow * height, deallocator: .none)
        return PageCurlOverlayKt.pageCurlStill(
            pixels: data, width: Int32(width), height: Int32(height), bytesPerRow: Int32(context.bytesPerRow)
        )
    }

    // MARK: Waiting

    /// The still laid over the navigator is on screen: Compose draws it a frame or two later, and
    /// the navigator, moved before then, would show the next page for a frame.
    private func coverShown() async {
        for _ in 0..<2 { await FrameWaiter.next() }
    }

    /// The navigator has moved; the web view (or PDFKit) draws the page a frame or two later.
    private func settle() async {
        for _ in 0..<3 { await FrameWaiter.next() }
    }

    private func release(velocityX: Double) async -> Bool {
        await withCheckedContinuation { continuation in
            controller.release(velocityX: velocityX) { turned in continuation.resume(returning: turned.boolValue) }
        }
    }

    private func play() async {
        await withCheckedContinuation { continuation in controller.play { continuation.resume() } }
    }

    private func layBack() async {
        await withCheckedContinuation { continuation in controller.layBack { continuation.resume() } }
    }
}

extension PageCurlTurner: UIGestureRecognizerDelegate {
    /// A finger on the page, or on the paper round it (its margins), with the reader's controls
    /// showing or hidden. Off the page view, whether it's on the margins or on a control drawn over
    /// them is only known once the reader has had the touch: `gestureRecognizerShouldBegin` asks.
    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard gestureRecognizer === pan else { return true }
        guard let page = pageView(), let space = stillView() else { return false }
        let at = touch.location(in: space)
        let onPage = touch.view?.isDescendant(of: page) == true
        let onPaper = !onPage && controller.onSheet(x: Double(at.x), y: Double(at.y))
        guard onPage || onPaper else { return false }
        // A second finger while one is turning the page doesn't move where the first came down.
        if pan.state == .possible {
            touchDownAt = touch.timestamp
            touchDownPoint = at
            touchDownOnPage = onPage
        }
        return true
    }

    func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        guard gestureRecognizer === pan, isOn(), let space = stillView() else { return false }
        // issue #856 — off the page view, only a finger the margins have: never one on the toolbar,
        // the slider, the settings or anything else drawn over the page, which keep their drags.
        guard CurlGrabKt.curlGrabTakes(
            onPageView: touchDownOnPage,
            onPaper: !touchDownOnPage,
            marginHeld: controller.marginHeld
        ) else { return false }
        let travel = travel(in: space)
        guard StillCurlKt.pageCurlPanBegins(
            dx: Double(travel.x),
            dy: Double(travel.y),
            heldSeconds: ProcessInfo.processInfo.systemUptime - touchDownAt,
            selecting: isSelecting(),
            zoomed: isZoomed()
        ) else { return false }
        // A swipe while a turn is still finishing is swallowed, so the navigator doesn't slide under it.
        if controller.busy {
            dragTurn = DragTurn(ignored: true, physicallyForward: travel.x < 0, generation: generation)
            return true
        }
        // Without a still in time, the swipe is left to the navigator, which slides the page.
        guard let still = takeStill(), cover(with: still) else { return false }
        // Which way the page goes: from the finger's travel so far, before the pan starts.
        dragTurn = DragTurn(ignored: false, physicallyForward: travel.x < 0, generation: generation)
        return true
    }

    /// The navigator's own scrolling and swipes wait for the curl to pass on a pan, and so does the
    /// reader's swipe from the screen's edge that closes it: a page grabbed by its corner curls.
    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        guard gestureRecognizer === pan, let view = pan.view, let other = otherGestureRecognizer.view,
              other.isDescendant(of: view) || view.isDescendant(of: other) else { return false }
        return otherGestureRecognizer is UIPanGestureRecognizer || otherGestureRecognizer is UISwipeGestureRecognizer
    }
}

/// One finger's turn.
@MainActor
private final class DragTurn {
    /// Swallowed: a turn was still finishing when it started.
    var ignored: Bool
    /// Towards the left: the way the page goes, settled before the pan starts.
    let physicallyForward: Bool
    var readingForward = true
    /// Moves the navigator and takes the other still; false when there was no page that way.
    var moveTask: Task<Bool, Never>?
    /// There was no page that way: the page has been laid back down.
    var blocked = false
    /// issue #809 — `PageCurlTurner`'s count of stopped turns when this one began.
    let generation: Int

    init(ignored: Bool, physicallyForward: Bool, generation: Int) {
        self.ignored = ignored
        self.physicallyForward = physicallyForward
        self.generation = generation
    }
}

/// Waits for the screen's next frame.
@MainActor
private final class FrameWaiter: NSObject {
    private var link: CADisplayLink?
    private var done: (() -> Void)?

    static func next() async {
        await withCheckedContinuation { continuation in
            let waiter = FrameWaiter()
            waiter.done = { continuation.resume() }
            let link = CADisplayLink(target: waiter, selector: #selector(tick))
            waiter.link = link
            link.add(to: .main, forMode: .common)
        }
    }

    @objc private func tick() {
        link?.invalidate()
        link = nil
        done?()
        done = nil
    }
}
