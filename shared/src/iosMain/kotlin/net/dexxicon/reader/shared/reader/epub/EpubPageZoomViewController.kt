package net.dexxicon.reader.shared.reader.epub

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGAffineTransformMakeScale
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIViewController
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController

/**
 * issue #699 — holds Readium's [page] at its full size and draws it at [zoom]. Compose sets the
 * frame of the view it embeds, which a scaled view doesn't allow, so the page is one view further in.
 */
@OptIn(ExperimentalForeignApi::class)
internal class EpubPageZoomViewController(private val page: UIViewController) :
    UIViewController(nibName = null, bundle = null) {

    var zoom: EpubPageZoom = EpubPageZoom.None
        set(value) {
            if (field == value) return
            field = value
            if (isViewLoaded()) view.setNeedsLayout()
        }

    override fun viewDidLoad() {
        super.viewDidLoad()
        addChildViewController(page)
        view.addSubview(page.view)
        page.didMoveToParentViewController(this)
    }

    override fun viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        // issue #864 — whole points, or Readium can't turn past a chapter's last page.
        val (width, height) = view.bounds.useContents { epubNativePageSize(size.width, size.height) }
        val scale = zoom.scale.toDouble()
        page.view.setBounds(CGRectMake(0.0, 0.0, width, height))
        page.view.setTransform(CGAffineTransformMakeScale(scale, scale))
        page.view.setCenter(CGPointMake(zoom.left + width * scale / 2, zoom.top + height * scale / 2))
    }
}
