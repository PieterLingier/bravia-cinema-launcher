package local.cinema.launcher

import android.view.View
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sign

/**
 * The band layout's column of apps on the right: the focused app always in the middle, at full size
 * with the focus ring; the ones above and below it smaller and fainter the further they are (100 %,
 * 90 %, 80 %, 70 %). Up and Down turn the band; the ring stays where it is.
 *
 * The band turns round: [AppsAdapter] with `loop` repeats the apps, and the band starts in the
 * middle of the copies. It shows as many apps above the middle as below it, never one twice: with
 * fewer than seven apps, fewer of them (with an even number, one stays out of sight).
 *
 * The grid lays the tiles out evenly; each tile is then scaled and moved towards the middle by how
 * far it is from it, also partway through a turn, so the band moves smoothly.
 */
class AppBand(private val grid: VerticalGridView, private val adapter: AppsAdapter, tileHeightPx: Int, gapPx: Int) {

    private val height = tileHeightPx.toFloat()
    private val pitch = (tileHeightPx + gapPx).toFloat() // from one tile's middle to the next, as laid out
    private val gap = gapPx.toFloat()

    /** Where the tile [steps] away from the middle should have its middle (scaled tiles packed closer). */
    private val packed = FloatArray(SCALES.size).also { at ->
        for (d in 1 until SCALES.size) at[d] = at[d - 1] + height * SCALES[d - 1] / 2 + gap + height * SCALES[d] / 2
    }

    init {
        grid.adapter = adapter
        grid.itemAnimator = null
        grid.verticalSpacing = gapPx
        // The focused tile stays in the middle of the band, whatever its position.
        grid.windowAlignment = BaseGridView.WINDOW_ALIGN_NO_EDGE
        grid.windowAlignmentOffset = 0
        grid.windowAlignmentOffsetPercent = 50f
        grid.itemAlignmentOffset = 0
        grid.itemAlignmentOffsetPercent = 50f
        grid.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = arrange()
        })
        grid.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> arrange() }
        grid.viewTreeObserver.addOnGlobalLayoutListener { arrange() }
    }

    /** How many apps show on each side of the middle: up to three, and never one twice. */
    private val reach: Int
        get() = min(SCALES.size - 1, (adapter.apps.size - 1) / 2)

    /** Puts the band on the app at [index] in the app list, in the middle of the loop. */
    fun select(index: Int) {
        val count = adapter.apps.size
        if (count == 0) return
        val position = if (adapter.itemCount > count) count * (AppsAdapter.LOOP_COPIES / 2) + index.mod(count) else index
        grid.selectedPosition = position
        grid.post { arrange() }
    }

    /** The app list index of the focused app. */
    val selectedIndex: Int
        get() = adapter.apps.size.takeIf { it > 0 }?.let { grid.selectedPosition.mod(it) } ?: 0

    /** Scales, fades and moves every tile on screen by its distance from the middle. */
    fun arrange() {
        val middle = grid.height / 2f
        if (middle <= 0f) return
        val reach = reach
        for (i in 0 until grid.childCount) {
            val child = grid.getChildAt(i)
            val laidMiddle = child.top + child.height / 2f // layout position, without our translation
            val offset = (laidMiddle - middle) / pitch // in tiles, fractional while the band turns
            val d = abs(offset)
            child.scaleX = interpolate(SCALES, d)
            child.scaleY = child.scaleX
            child.translationY = sign(offset) * (interpolateOffset(d) - d * pitch)
            child.alpha = if (d > reach + 0.5f) 0f else interpolate(ALPHAS, d) * fadeOut(d, reach)
            child.translationZ = if (d < 0.5f) child.resources.displayMetrics.density * 6f else 0f
            child.importantForAccessibility =
                if (d > reach + 0.5f) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    /** Past the last app shown on a side: gone over half a tile, so no app shows twice. */
    private fun fadeOut(d: Float, reach: Int): Float = when {
        d <= reach -> 1f
        else -> (1f - (d - reach) * 2f).coerceIn(0f, 1f)
    }

    private fun interpolate(values: FloatArray, d: Float): Float {
        if (d >= values.size - 1) return values.last()
        val i = floor(d).toInt()
        val t = d - i
        return values[i] + (values[i + 1] - values[i]) * t
    }

    private fun interpolateOffset(d: Float): Float {
        val last = packed.size - 1
        if (d >= last) return packed[last] + (d - last) * (height * SCALES[last] + gap)
        val i = floor(d).toInt()
        val t = d - i
        return packed[i] + (packed[i + 1] - packed[i]) * t
    }

    private companion object {
        /** Size by distance from the middle: the middle app, then each step out. */
        val SCALES = floatArrayOf(1f, 0.9f, 0.8f, 0.7f)
        val ALPHAS = floatArrayOf(1f, 0.85f, 0.62f, 0.4f)
    }
}
