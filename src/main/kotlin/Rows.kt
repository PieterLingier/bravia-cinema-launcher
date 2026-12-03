package local.cinema.launcher

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import kotlin.math.roundToInt

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

/** Grows a focused tile and lifts it a little, as in the mockup. */
fun animateFocus(view: View, focused: Boolean, scale: Float) {
    view.animate()
        .scaleX(if (focused) scale else 1f)
        .scaleY(if (focused) scale else 1f)
        .translationZ(if (focused) view.resources.displayMetrics.density * 10f else 0f)
        .setDuration(140)
        .start()
}

private fun View.clipToRoundedBackground() {
    outlineProvider = ViewOutlineProvider.BACKGROUND
    clipToOutline = true
}

/** A recycled tile can still carry the zoom of an earlier focus: match it to the current state. */
private fun resetFocusLook(view: View, scale: Float) {
    val focused = view.isFocused
    view.animate().cancel()
    view.scaleX = if (focused) scale else 1f
    view.scaleY = if (focused) scale else 1f
    view.translationZ = if (focused) view.resources.displayMetrics.density * 10f else 0f
}

/** A tile in the Continue watching row: an item (Plex or Netflix), or a single action (link, retry…). */
sealed class CwCard {
    data class Item(val item: CwItem) : CwCard()
    /** [app]: the app the row comes from, for OPEN_SOURCE. */
    data class Action(val kind: Kind, val title: String, val message: String, val app: String? = null) : CwCard()

    /**
     * OPEN_SOURCE opens the app the row comes from; GRANT explains the missing permission; OPEN_GUIDE
     * opens the TV guide (Following: follow a series there). INPUTS, ALL_APPS, SYSTEM_SETTINGS and
     * ROWS_LAYOUT: the row of the band layout's Settings tile.
     */
    enum class Kind { LOADING, LINK, RETRY, OPEN_SOURCE, GRANT, OPEN_GUIDE, INPUTS, ALL_APPS, SYSTEM_SETTINGS, ROWS_LAYOUT }
}

class CwAdapter(
    private val onFocus: (CwCard) -> Unit,
    private val onClick: (CwCard) -> Unit,
    /** Hold OK on a card; true if it did something (then the release doesn't click). */
    private val onLongClick: (CwCard) -> Boolean = { false },
) : RecyclerView.Adapter<CwAdapter.Holder>() {

    init {
        setHasStableIds(true)
    }

    var cards: List<CwCard> = emptyList()
        set(value) {
            if (value == field) return
            field = value
            notifyDataSetChanged()
        }

    /** Smaller tiles (144x81 dp instead of 180x102), for when two Continue watching rows share the screen. */
    var compact = false
        set(value) {
            if (value == field) return
            field = value
            notifyDataSetChanged()
        }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.cwImage)
        val badge: TextView = view.findViewById(R.id.cwBadge)
        val action: TextView = view.findViewById(R.id.cwAction)
        val progress: ProgressBar = view.findViewById(R.id.cwProgress)
    }

    override fun getItemCount() = cards.size

    override fun getItemId(position: Int): Long = when (val card = cards[position]) {
        is CwCard.Item -> card.item.ratingKey.hashCode().toLong()
        is CwCard.Action -> -1L - card.kind.ordinal
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_cw, parent, false)
        view.clipToRoundedBackground()
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val card = cards[position]
        val context = holder.itemView.context
        val width = context.dp(if (compact) 144 else 180)
        val height = context.dp(if (compact) 81 else 102)
        holder.itemView.layoutParams.let { params ->
            if (params.width != width || params.height != height) {
                params.width = width
                params.height = height
                holder.itemView.layoutParams = params
            }
        }
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            animateFocus(v, hasFocus, 1.08f)
            if (hasFocus) onFocus(card)
        }
        resetFocusLook(holder.itemView, 1.08f)
        holder.itemView.setOnClickListener { onClick(card) }
        holder.itemView.setOnLongClickListener { onLongClick(card) }
        when (card) {
            is CwCard.Item -> {
                val item = card.item
                holder.badge.visibility = if (item.badge.isBlank()) View.GONE else View.VISIBLE // Netflix gives none
                holder.badge.text = item.badge
                holder.progress.visibility = if (item.progress > 0f) View.VISIBLE else View.GONE
                holder.progress.progress = (item.progress * 1000).roundToInt()
                val color = item.color
                if (item.thumbUrl == null && color != null) {
                    // No artwork (Following, without a still): the title on a darkened colour (the channel's).
                    holder.image.dispose()
                    holder.image.setImageDrawable(null)
                    holder.image.setBackgroundColor(ColorUtils.blendARGB(color, Color.BLACK, 0.55f))
                    holder.action.visibility = View.VISIBLE
                    holder.action.text = item.title
                } else {
                    holder.image.background = null
                    holder.action.visibility = View.GONE
                    holder.image.load(item.thumbUrl) {
                        crossfade(true)
                        size(400, 225)
                    }
                }
                holder.itemView.contentDescription =
                    listOf(item.title, item.subtitle, item.timeLeft).filter { it.isNotBlank() }.joinToString(", ")
            }
            is CwCard.Action -> {
                holder.image.dispose()
                holder.image.setImageDrawable(null)
                holder.image.background = null
                holder.badge.visibility = View.GONE
                holder.progress.visibility = View.GONE
                holder.action.visibility = View.VISIBLE
                holder.action.text = card.title
                holder.itemView.contentDescription = card.title
            }
        }
    }
}

class AppsAdapter(
    private val onFocus: (AppEntry) -> Unit,
    private val onClick: (AppEntry) -> Unit,
    private val onLongClick: (AppEntry) -> Unit,
    private val tileWidthDp: Int = 112,
    private val tileHeightDp: Int = 63,
    private val focusScale: Float = 1.1f,
    /**
     * The band layout (see [AppBand]): the apps repeat endlessly ([LOOP_COPIES] times, so the band
     * turns round), and the tiles don't zoom on focus, as the band sizes them by their place.
     */
    private val loop: Boolean = false,
) : RecyclerView.Adapter<AppsAdapter.Holder>() {

    init {
        setHasStableIds(true)
    }

    private var items: List<AppEntry> = emptyList()

    var apps: List<AppEntry>
        get() = items
        set(value) {
            val same = value.map { it.packageName } == items.map { it.packageName }
            items = value
            if (!same) notifyDataSetChanged()
        }

    /** The app being moved (package name): drawn lifted, larger and with an accent ring. */
    var lifted: String? = null
        set(value) {
            val old = field
            field = value
            if (loop) {
                notifyItemRangeChanged(0, itemCount) // the app shows at many positions; only bound tiles redraw
                return
            }
            for (pkg in listOf(old, value)) {
                val index = items.indexOfFirst { it.packageName == pkg }
                if (index >= 0) notifyItemChanged(index)
            }
        }

    /**
     * In All apps: the apps on the home row get a tick. Null (the home screen): no ticks.
     */
    var onRow: Set<String>? = null
        set(value) {
            field = value
            notifyItemRangeChanged(0, items.size)
        }

    /** Moves one tile in place, so the tile (and its focus) travels with it. */
    fun moveItem(from: Int, to: Int) {
        items = items.toMutableList().apply { add(to, removeAt(from)) }
        notifyItemMoved(from, to)
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val banner: ImageView = view.findViewById(R.id.appBanner)
        val fallback: LinearLayout = view.findViewById(R.id.appFallback)
        val icon: ImageView = view.findViewById(R.id.appIcon)
        val name: TextView = view.findViewById(R.id.appName)
        val check: ImageView = view.findViewById(R.id.appCheck)
    }

    override fun getItemCount() = if (loop && apps.size > 1) apps.size * LOOP_COPIES else apps.size

    /** The app at [position]: in a loop, positions go round the apps again and again. */
    fun appAt(position: Int): AppEntry = apps[if (loop) position.mod(apps.size) else position]

    override fun getItemId(position: Int): Long =
        if (loop) position.toLong() else apps[position].packageName.hashCode().toLong()

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_app, parent, false)
        view.layoutParams = view.layoutParams.apply {
            width = parent.context.dp(tileWidthDp)
            height = parent.context.dp(tileHeightDp)
        }
        view.clipToRoundedBackground()
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val app = appAt(position)
        val isLifted = app.packageName == lifted
        val scale = if (isLifted) LIFTED_SCALE else focusScale
        val marked = onRow?.let { app.packageName in it }
        val context = holder.itemView.context
        holder.itemView.contentDescription = when (marked) {
            null -> app.label
            true -> context.getString(R.string.edit_row_on, app.label)
            false -> context.getString(R.string.edit_row_off, app.label)
        }
        holder.check.visibility = if (marked == true) View.VISIBLE else View.GONE
        holder.itemView.foreground = holder.itemView.context.getDrawable(if (isLifted) R.drawable.move_ring else R.drawable.focus_ring)
        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            if (!loop) animateFocus(v, hasFocus, scale)
            if (hasFocus) onFocus(app)
        }
        if (!loop) resetFocusLook(holder.itemView, scale)
        holder.itemView.setOnClickListener { onClick(app) }
        holder.itemView.setOnLongClickListener {
            onLongClick(app)
            true
        }
        if (app.banner != null) {
            holder.banner.visibility = View.VISIBLE
            // A banner that doesn't fill its tile by itself (see TileBackground) gets a plain fill, and a
            // logo-on-grey banner is replaced by the app's icon, centred. Tiles are reused: reset all three.
            val tile = app.tile
            holder.banner.setImageDrawable(tile?.image ?: app.banner)
            holder.banner.setBackgroundColor(tile?.fill ?: Color.TRANSPARENT)
            holder.banner.scaleType = if (tile?.fit == true) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            val pad = if (tile?.fit == true) holder.itemView.context.dp(ICON_PADDING_DP) else 0
            holder.banner.setPadding(pad, pad, pad, pad)
            holder.fallback.visibility = View.GONE
        } else {
            holder.banner.visibility = View.GONE
            holder.fallback.visibility = View.VISIBLE
            holder.icon.setImageDrawable(app.icon)
            holder.name.text = app.label
        }
    }

    companion object {
        /** How often the band repeats the apps: enough that nobody reaches either end. */
        const val LOOP_COPIES = 1000
        private const val LIFTED_SCALE = 1.2f
        private const val ICON_PADDING_DP = 4 // around an app icon drawn in place of its banner
    }
}
