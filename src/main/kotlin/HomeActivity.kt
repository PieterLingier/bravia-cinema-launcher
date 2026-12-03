package local.cinema.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.util.Log
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.updateLayoutParams
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.VerticalGridView
import androidx.palette.graphics.Palette
import coil.drawable.CrossfadeDrawable
import coil.imageLoader
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import coil.size.Scale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The home screen (mockup A "Cinema"): a hero for the focused item, Continue watching, two rows of apps.
 * Or, with [Prefs.LAYOUT_BAND], the apps in a band on the right that turns ([AppBand]), the TV guide
 * first, and below the hero one row for the focused app (see "band layout" further down).
 */
class HomeActivity : Activity() {

    private val scope = MainScope()
    private lateinit var prefs: Prefs
    private lateinit var plex: PlexClient
    private lateinit var apps: AppRepo
    private lateinit var tvArt: TvArt

    private lateinit var backdrop: ImageView
    private lateinit var glow: View
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroProgressRow: View
    private lateinit var heroProgress: ProgressBar
    private lateinit var heroLeft: TextView
    private lateinit var cwHeader: View
    private lateinit var cwLabel: TextView
    private lateinit var cwSourceLabel: TextView
    private lateinit var cwHeader2: View
    private lateinit var cwLabel2: TextView
    private lateinit var cwSourceLabel2: TextView
    private lateinit var appsLabel: TextView
    private lateinit var cwRow: HorizontalGridView
    private lateinit var cwRow2: HorizontalGridView
    private lateinit var appsGrid: VerticalGridView // one Continue watching row: apps in rows of seven
    private lateinit var appsRow: HorizontalGridView // two Continue watching rows: one row of apps

    private lateinit var cwAdapter: CwAdapter
    private lateinit var cw2Adapter: CwAdapter
    private lateinit var appsAdapter: AppsAdapter

    /** Two Continue watching rows on screen (and the apps in one row). */
    private var twoRows = false

    /** Whichever of appsGrid and appsRow is showing the apps. */
    private val appsView: BaseGridView
        get() = if (twoRows) appsRow else appsGrid

    private var cwJob: Job? = null
    private var appsJob: Job? = null
    private var artJob: Job? = null
    private var backdropJob: Job? = null
    private var playbackJob: Job? = null
    private var stopSignal: CompletableDeferred<Unit>? = null
    private var placedInitialFocus = false
    private val accents = HashMap<String, Int>()

    private var appArt: Map<String, List<String>> = emptyMap() // package -> backdrop images, best first
    private var focusedApp: AppEntry? = null
    private var backdropUrl: String? = null // the image the backdrop holds, shown or not
    private var backdropShown = false
    private val notLandscape = HashSet<String>()
    private var moving: String? = null // package of the app being moved
    private var okPressed = false
    private var orderBeforeMove: List<AppEntry> = emptyList()
    private var buttonPrompt: AlertDialog? = null // "press the button for this app", while open
    private val bannerBackdrops = HashMap<String, Drawable>() // 1280x720 each; only apps without artwork use them
    private val shownEpisodes = HashMap<String, NewEpisode>() // Following cards by ratingKey, for hold OK

    // The band layout (Prefs.LAYOUT_BAND); the views above that it hasn't got stay hidden in its layout.
    private var band = false
    private lateinit var bandGrid: VerticalGridView
    private lateinit var bandAdapter: AppsAdapter
    private lateinit var appBand: AppBand
    private var bandApps: List<AppEntry> = emptyList() // the TV guide, then the home row
    private val bandCards = HashMap<String, List<CwCard>>() // each app's row, until Cinema comes back
    private var bandRowFor: String? = null // the app whose row is (being) shown
    private var bandRowJob: Job? = null
    private var bandPlaced = false
    private val noSharper = HashSet<String>() // YouTube videos without a 1280x720 image
    private lateinit var moveBanner: TextView
    private var rowWanted = false // Up/Down in the row: go on in the next app's row once it's there
    private val broadcasters: Set<String> by lazy { Channels.ALL.mapNotNull(Channels::appFor).toSet() }

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            loadApps()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        band = prefs.homeLayout == Prefs.LAYOUT_BAND
        setContentView(if (band) R.layout.activity_home_band else R.layout.activity_home)
        plex = PlexClient(prefs)
        apps = AppRepo(this, prefs)
        tvArt = TvArt(this)

        backdrop = findViewById(R.id.backdrop)
        glow = findViewById(R.id.glow)
        heroTitle = findViewById(R.id.heroTitle)
        heroMeta = findViewById(R.id.heroMeta)
        heroProgressRow = findViewById(R.id.heroProgressRow)
        heroProgress = findViewById(R.id.heroProgress)
        heroLeft = findViewById(R.id.heroLeft)
        cwHeader = findViewById(R.id.cwHeader)
        cwLabel = findViewById(R.id.cwLabel)
        cwSourceLabel = findViewById(R.id.cwSource)
        cwHeader2 = findViewById(R.id.cwHeader2)
        cwLabel2 = findViewById(R.id.cwLabel2)
        cwSourceLabel2 = findViewById(R.id.cwSource2)
        appsLabel = findViewById(R.id.appsLabel)
        cwRow = findViewById(R.id.cwRow)
        cwRow2 = findViewById(R.id.cwRow2)
        appsGrid = findViewById(R.id.appsGrid)
        appsRow = findViewById(R.id.appsRow)

        val grotesk = ResourcesCompat.getFont(this, R.font.space_grotesk)
        heroTitle.typeface = grotesk
        heroTitle.setFontVariationSettings("'wght' 700")
        findViewById<TextClock>(R.id.time).apply {
            typeface = grotesk
            setFontVariationSettings("'wght' 500")
        }

        cwAdapter = CwAdapter(onFocus = { if (band) showBandCard(it) else showCard(it, row = 0) }, onClick = ::openCard, onLongClick = ::holdCard)
        cwRow.adapter = cwAdapter
        cwRow.itemAnimator = null // its add/change animations would cancel the focus zoom
        cwRow.horizontalSpacing = dp(14)
        alignRow(cwRow, dp(48 + 180 + 14))

        cw2Adapter = CwAdapter(onFocus = { showCard(it, row = 1) }, onClick = ::openCard, onLongClick = ::holdCard)
            .apply { compact = true }
        cwRow2.adapter = cw2Adapter
        cwRow2.itemAnimator = null
        cwRow2.horizontalSpacing = dp(14)
        alignRow(cwRow2, dp(48 + 144 + 14))

        appsRow.itemAnimator = null
        appsRow.horizontalSpacing = dp(12)
        alignRow(appsRow, dp(48 + 112 + 12))

        appsAdapter = AppsAdapter(onFocus = ::showApp, onClick = { apps.launch(this, it) }, onLongClick = ::editApp)
        appsGrid.adapter = appsAdapter
        appsGrid.itemAnimator = null
        appsGrid.setNumColumns(APP_COLUMNS)
        appsGrid.horizontalSpacing = dp(12)
        appsGrid.verticalSpacing = dp(10)
        // Two rows fit; moving down past them scrolls one row at a time and keeps the focused row
        // in the lower slot (the top row stays put until then).
        appsGrid.windowAlignment = BaseGridView.WINDOW_ALIGN_BOTH_EDGE
        appsGrid.windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
        appsGrid.windowAlignmentOffset = dp(8 + 63 + 10)
        appsGrid.itemAlignmentOffsetPercent = 0f
        appsGrid.itemAlignmentOffset = 0
        // Left/Right stop at the ends of both rows: see focusOut* in activity_home.xml.

        val inputs = findViewById<ImageButton>(R.id.btnInputs)
        val guide = findViewById<ImageButton>(R.id.btnGuide)
        val allApps = findViewById<ImageButton>(R.id.btnAllApps)
        val settings = findViewById<ImageButton>(R.id.btnSettings)
        listOf(inputs, guide, allApps, settings).forEach { button ->
            button.setOnFocusChangeListener { v, hasFocus -> animateFocus(v, hasFocus, 1.1f) }
            button.nextFocusDownId = R.id.cwRow
        }
        // The top bar ends at Inputs and Settings: don't let Left/Right jump into the rows.
        inputs.nextFocusLeftId = inputs.id
        settings.nextFocusRightId = settings.id
        inputs.setOnClickListener { openInputs() }
        guide.setOnClickListener { openGuide() }
        guide.setOnLongClickListener {
            editButtons(RemoteButtons.GUIDE, getString(R.string.guide))
            true
        }
        allApps.setOnClickListener { startActivity(Intent(this, AllAppsActivity::class.java)) }
        settings.setOnClickListener { startSafely(Intent(Settings.ACTION_SETTINGS)) }
        // Hold OK on Settings: the other layout (the band layout's settings button is a menu).
        settings.setOnLongClickListener {
            layoutMenu()
            true
        }
        if (band) setUpBand()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(this, packageChanges, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        if (!band) showLoading()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // Whatever opens next wasn't opened from the guide (unless an app it just opened is settling).
        if (Channels.cinemaShown()) Log.i(TAG, "home shown: no longer switching channels")
        playbackJob?.cancel() // back on the home screen: stop nudging Plex
        loadApps()
        loadArt()
        refreshContinueWatching()
    }

    override fun onStart() {
        super.onStart()
        inFront = true
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        inFront = false
        buttonPrompt?.dismiss() // another app in front: stop waiting for a button
        endMove(keep = false) // screen off or another app in front mid-move: put the app back
        stopSignal?.complete(Unit) // another app (Plex) is now on screen
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        endMove(keep = false) // Home while moving an app: cancel the move
        if (band) {
            // Home pressed while already on the home screen: back to the TV guide, first in the band.
            if (hasWindowFocus() && bandApps.isNotEmpty()) {
                appBand.select(0)
                bandGrid.requestFocus()
            }
            return
        }
        // Home pressed while already on the home screen: back to the start of Continue watching.
        if (hasWindowFocus()) {
            cwRow.selectedPosition = 0
            if (twoRows) cwRow2.selectedPosition = 0
            appsView.selectedPosition = 0
            cwRow.requestFocus()
        }
    }

    @Deprecated("A launcher has nothing to go back to; Back returns to the first row.")
    override fun onBackPressed() {
        if (band) {
            bandGrid.requestFocus()
            return
        }
        cwRow.selectedPosition = 0
        cwRow.requestFocus()
    }

    override fun onDestroy() {
        unregisterReceiver(packageChanges)
        scope.cancel()
        super.onDestroy()
    }

    // ---- rows ----

    private fun alignRow(row: HorizontalGridView, focusX: Int) {
        // Keep the focused tile one tile in from the left edge once the row starts scrolling.
        row.windowAlignment = BaseGridView.WINDOW_ALIGN_BOTH_EDGE
        row.windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
        row.windowAlignmentOffset = focusX
        row.itemAlignmentOffsetPercent = 0f
        row.itemAlignmentOffset = 0
    }

    private fun action(kind: CwCard.Kind, title: Int, message: String) = CwCard.Action(kind, getString(title), message)

    /**
     * What the Continue watching rows come from, top row first: the user's pick (Plex, Netflix,
     * Following, or two of them), Plex if those are gone.
     */
    private fun cwSources(): List<String> =
        prefs.cwSources.filter { it in CW_SOURCES && (it == Episodes.SOURCE || isInstalled(it)) }.distinct().take(2)
            .ifEmpty { listOf(PlexClient.PLEX_PACKAGE) }

    private fun isInstalled(pkg: String): Boolean =
        try {
            packageManager.getApplicationInfo(pkg, 0).enabled
        } catch (e: Exception) {
            false
        }

    private fun sourceName(pkg: String): String = getString(
        when (pkg) {
            NETFLIX_PACKAGE -> R.string.netflix
            Episodes.SOURCE -> R.string.new_episodes
            else -> R.string.plex
        },
    )

    /** A row's heading: "Continue watching · from Plex", or "Following · from the TV guide". */
    private fun labelRow(label: TextView, source: TextView, pkg: String) {
        val episodes = pkg == Episodes.SOURCE
        label.setText(if (episodes) R.string.new_episodes else R.string.continue_watching)
        source.text = if (episodes) getString(R.string.from_guide) else getString(R.string.from_app, sourceName(pkg))
    }

    /** Loads every Continue watching row (one per source), each shown as soon as it's in. */
    private fun refreshContinueWatching() {
        if (band) {
            // Every app's row may have changed: reload the focused one now, the others when focused.
            bandCards.clear()
            bandApps.getOrNull(appBand.selectedIndex)?.let { showBandRow(it, reload = true) }
            return
        }
        cwJob?.cancel()
        val sources = cwSources()
        applySections(two = sources.size == 2)
        labelRow(cwLabel, cwSourceLabel, sources[0])
        sources.getOrNull(1)?.let { labelRow(cwLabel2, cwSourceLabel2, it) }
        cwJob = scope.launch {
            sources.forEachIndexed { row, source ->
                launch {
                    showCards(row, cardsFor(source))
                    // Plex's backdrop comes from Continue watching.
                    focusedApp?.takeIf { it.packageName == PlexClient.PLEX_PACKAGE && appsView.hasFocus() }?.let(::showApp)
                }
            }
        }
    }

    private suspend fun cardsFor(source: String): List<CwCard> {
        if (source == Episodes.SOURCE) return episodeCards()
        val name = sourceName(source)
        val nothing = { listOf(CwCard.Action(CwCard.Kind.OPEN_SOURCE, getString(R.string.nothing_title), getString(R.string.nothing_message, name), source)) }
        if (source == PlexClient.PLEX_PACKAGE) {
            return when (val state = withContext(Dispatchers.IO) { plex.continueWatching() }) {
                is CwState.NotLinked -> listOf(action(CwCard.Kind.LINK, R.string.link_title, getString(R.string.link_message)))
                is CwState.Failed -> listOf(action(CwCard.Kind.RETRY, R.string.unreachable_title, state.message))
                is CwState.Loaded -> if (state.items.isEmpty()) nothing() else state.items.map { CwCard.Item(it) }
            }
        }
        // Apps other than Plex: what they publish for the TV home screen (see TvArt).
        val items = withContext(Dispatchers.IO) { tvArt.continueWatching(source, prefs.smartTubeRow) }
        return when {
            items == null -> listOf(CwCard.Action(CwCard.Kind.GRANT, getString(R.string.grant_title, name), getString(R.string.grant_message)))
            items.isEmpty() -> nothing()
            else -> items.map { CwCard.Item(it) }
        }
    }

    /**
     * The Following row: one card per followed series, its latest episode ([Episodes]), on Telenet's
     * still of it. OK opens the series' page in its app, which knows how far you are.
     */
    private suspend fun episodeCards(): List<CwCard> {
        if (prefs.followedSeries.isEmpty()) {
            return listOf(action(CwCard.Kind.OPEN_GUIDE, R.string.episodes_follow_title, getString(R.string.episodes_follow_message)))
        }
        val cards = Episodes.cards(prefs) // its own thread for the guide; reads prefs here
            ?: return listOf(action(CwCard.Kind.RETRY, R.string.guide_failed, getString(R.string.episodes_failed_message)))
        val episodes = cards.map { it.latest }
        if (episodes.isEmpty()) {
            return listOf(action(CwCard.Kind.OPEN_GUIDE, R.string.episodes_none_title, getString(R.string.episodes_none_message)))
        }
        val day = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault())
        val clock = SimpleDateFormat("HH:mm", Locale.getDefault())
        val channels = episodes.associate { e -> e.key to Channels.ALL.firstOrNull { it.guideId == e.channelId } }
        val pages = withContext(Dispatchers.IO) {
            episodes.associate { e -> e.key to Episodes.seriesPage(this@HomeActivity, prefs, e.series, channels[e.key]?.let(Channels::appFor)) }
        }
        return cards.map { card ->
            val episode = card.latest
            val playing = card.playing
            val channel = channels[episode.key]
            val aired = if (DateUtils.isToday(episode.start)) clock.format(episode.start) else day.format(episode.start)
            // Partway through the latest episode, or an older one (then only its name is known).
            val current = playing == null || Episodes.isOf(playing, episode)
            val numbered = when {
                !current -> null
                episode.season != null && episode.number != null -> "S${episode.season} · E${episode.number}"
                episode.number != null -> "E${episode.number}"
                else -> null
            }
            // "Aflevering 6" says no more than E6: only a real name is worth showing.
            val name = (if (current) episode.episode else playing!!.episode).takeUnless { it.isBlank() || EPISODE_NUMBER.matches(it) }
            val meta = if (playing != null) {
                listOf(numbered, name, channel?.name).filter { !it.isNullOrBlank() }.joinToString(" · ")
            } else {
                listOf(numbered ?: episode.episode, name.takeIf { numbered != null }, channel?.name, aired)
                    .filter { !it.isNullOrBlank() }.joinToString(" · ")
            }
            val key = EPISODE_KEY + episode.key
            shownEpisodes[key] = episode
            CwCard.Item(
                CwItem(
                    ratingKey = key,
                    title = episode.series,
                    badge = numbered ?: (if (playing != null) "" else episode.episode),
                    subtitle = meta,
                    progress = playing?.takeIf { it.duration > 0 }?.let { (it.position.toFloat() / it.duration).coerceIn(0f, 1f) } ?: 0f,
                    timeLeft = playing?.let { timeLeftText(it.duration, it.position) }.orEmpty(),
                    thumbUrl = episode.id?.let { TvGuide.image(it, 480, 270) },
                    artUrl = episode.id?.let { TvGuide.image(it, 1280, 720) },
                    deepLink = pages[episode.key].orEmpty(), // the series' page in its app (openSeries)
                    resumeSeconds = 0,
                    app = channel?.let(Channels::appFor).orEmpty(),
                    color = channel?.color ?: getColor(R.color.accent),
                ),
            )
        }
    }

    /** A Following card: the series' page in its app; without one, the app; without an app, the guide. */
    private fun openSeries(item: CwItem) {
        if (item.app.isBlank()) return openGuide()
        if (item.deepLink.isNotBlank() && Channels.openPage(this, item.deepLink, item.app, item.title)) return
        launchPackage(item.app)
    }

    /** Hold OK on a card: for a Following card, "Seen" or stop following its series. */
    private fun holdCard(card: CwCard): Boolean {
        val episode = (card as? CwCard.Item)?.item?.ratingKey?.let { shownEpisodes[it] } ?: return false
        val choices: List<Pair<String, () -> Unit>> = listOf(
            getString(R.string.episode_seen) to { Episodes.markSeen(prefs, episode) },
            getString(R.string.episode_unfollow, episode.series) to { Episodes.unfollow(prefs, episode.series) },
        )
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(episode.series)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which ->
                choices[which].second()
                refreshContinueWatching()
            }
            .show()
        return true
    }

    /** Hold OK on the guide button: put the Following row on the home screen, move it or take it off. */
    private fun episodesRowChoices(): List<Pair<String, () -> Unit>> {
        val sources = cwSources()
        val episodes = Episodes.SOURCE
        return when {
            episodes !in sources && sources.size < 2 ->
                listOf(getString(R.string.episodes_add_row) to { setCwSources(sources + episodes, "") })
            episodes !in sources ->
                listOf(getString(R.string.episodes_instead, sourceName(sources[1])) to { setCwSources(listOf(sources[0], episodes), "") })
            sources.size == 2 -> listOfNotNull(
                (getString(R.string.episodes_on_top) to { setCwSources(listOf(episodes) + (sources - episodes), "") })
                    .takeIf { sources[1] == episodes },
                getString(R.string.episodes_remove_row) to { setCwSources(sources - episodes, "") },
            )
            else -> listOf(getString(R.string.episodes_remove_row) to { setCwSources(listOf(PlexClient.PLEX_PACKAGE), "") })
        }
    }

    private fun showCards(row: Int, cards: List<CwCard>) {
        val view = if (row == 0) cwRow else cwRow2
        val adapter = if (row == 0) cwAdapter else cw2Adapter
        val rowHadFocus = view.hasFocus()
        adapter.cards = cards
        if (row == 0 && !placedInitialFocus) {
            placedInitialFocus = true
            cwRow.selectedPosition = 0
            cwRow.requestFocus()
            cwRow.post { if (!cwRow.hasFocus()) cwRow.requestFocus() }
        }
        if (rowHadFocus || view.hasFocus()) {
            cards.getOrNull(view.selectedPosition.coerceIn(0, cards.lastIndex))?.let { showCard(it, row) }
        }
    }

    /** Loading placeholders in every Continue watching row, while they reload. */
    private fun showLoading() {
        val loading = listOf(action(CwCard.Kind.LOADING, R.string.loading, getString(R.string.loading_message)))
        showCards(0, loading)
        if (twoRows) showCards(1, loading)
    }

    /**
     * One Continue watching row: tiles of 180x102 dp, apps in rows of seven (the positions in
     * activity_home.xml). Two rows: both with 144x81 dp tiles, and the apps in one row that
     * scrolls sideways, in the space of the second app row.
     */
    private fun applySections(two: Boolean) {
        if (two == twoRows) return
        twoRows = two
        fun View.place(topDp: Int, heightDp: Int? = null) = updateLayoutParams<ViewGroup.MarginLayoutParams> {
            topMargin = dp(topDp)
            if (heightDp != null) height = dp(heightDp)
        }
        if (two) {
            cwHeader.place(188)
            cwRow.place(208, 81 + 16)
            cwHeader2.place(303)
            cwRow2.place(323, 81 + 16)
            appsLabel.place(418)
            appsRow.place(438, 63 + 16)
            appsGrid.adapter = null // an adapter can only serve one view
            appsRow.adapter = appsAdapter
        } else {
            cwHeader.place(192)
            cwRow.place(214, 102 + 16)
            appsLabel.place(340)
            appsGrid.place(362, 152)
            appsRow.adapter = null
            appsGrid.adapter = appsAdapter
            cw2Adapter.cards = emptyList()
        }
        cwAdapter.compact = two
        alignRow(cwRow, dp(48 + (if (two) 144 else 180) + 14))
        val second = if (two) View.VISIBLE else View.GONE
        cwHeader2.visibility = second
        cwRow2.visibility = second
        appsRow.visibility = second
        appsGrid.visibility = if (two) View.GONE else View.VISIBLE
    }

    private fun loadApps(focus: String? = null) {
        if (moving != null) return // reloaded when the move ends
        if (band) return loadBandApps(focus)
        appsJob?.cancel()
        appsJob = scope.launch {
            val row = withContext(Dispatchers.IO) { apps.homeRow() }
            appsAdapter.apps = row
            if (focus != null) {
                val index = row.indexOfFirst { it.packageName == focus }
                if (index >= 0) {
                    appsView.selectedPosition = index
                    appsView.requestFocus()
                }
            }
        }
    }

    /** The artwork apps publish for the TV home screen, refreshed each time Cinema comes back. */
    private fun loadArt() {
        artJob?.cancel()
        artJob = scope.launch {
            appArt = withContext(Dispatchers.IO) { tvArt.load() }
            if (band) {
                focusedApp?.takeIf { bandGrid.hasFocus() }?.let(::showBandApp)
            } else {
                focusedApp?.takeIf { appsView.hasFocus() }?.let(::showApp)
            }
        }
    }

    /** Brightens the label of the focused section: 0 and 1 the Continue watching rows, 2 the apps. */
    private fun highlight(section: Int) {
        cwLabel.setTextColor(getColor(if (section == 0) R.color.text else R.color.text_muted))
        cwLabel2.setTextColor(getColor(if (section == 1) R.color.text else R.color.text_muted))
        appsLabel.setTextColor(getColor(if (section == 2) R.color.text else R.color.text_muted))
    }

    // ---- hero ----

    private fun showCard(card: CwCard, row: Int) {
        focusedApp = null
        when (card) {
            is CwCard.Item -> {
                val item = card.item
                setHero(item.title, item.subtitle, item.progress, item.timeLeft)
                showBackdrop(listOfNotNull(item.artUrl), glowColor = null)
            }
            is CwCard.Action -> {
                setHero(card.title, card.message, null, null)
                showBackdrop(emptyList(), glowColor = null)
            }
        }
        highlight(row)
    }

    private fun showApp(app: AppEntry) {
        focusedApp = app
        setHero(app.label, if (app.packageName == moving) getString(R.string.move_hint) else null, null, null)
        showBackdrop(artFor(app), glowColor = accentOf(app))
        highlight(2)
    }

    /**
     * Plex: the artwork of what you'd resume. Other apps: what they publish for the TV home screen.
     * Then, for all of them, a backdrop made from the app's banner.
     */
    private fun artFor(app: AppEntry): List<String> {
        // Band layout: the artwork of the first item in the app's own row (the TV guide's: only that).
        val fromRow = if (band && bandRowFor == app.packageName) {
            cwAdapter.cards.mapNotNull { (it as? CwCard.Item)?.item?.artUrl }.take(1)
        } else {
            emptyList()
        }
        if (app.packageName == GUIDE_ENTRY || app.packageName == SETTINGS_ENTRY) return fromRow
        val art = if (app.packageName == PlexClient.PLEX_PACKAGE) {
            (cwAdapter.cards + cw2Adapter.cards)
                .mapNotNull { (it as? CwCard.Item)?.item?.takeIf { i -> i.app == app.packageName }?.artUrl }.take(1)
        } else {
            fromRow + appArt[app.packageName].orEmpty()
        }
        return art + BannerArt.keyFor(app)
    }

    private fun setHero(title: String, meta: String?, progress: Float?, left: String?) {
        heroTitle.text = title
        heroMeta.text = meta.orEmpty()
        heroMeta.visibility = if (meta.isNullOrBlank()) View.GONE else View.VISIBLE
        if (!left.isNullOrBlank()) {
            // Not started yet: show only the running time, without an empty bar.
            val started = (progress ?: 0f) > 0f
            heroProgressRow.visibility = View.VISIBLE
            heroProgress.visibility = if (started) View.VISIBLE else View.GONE
            heroProgress.progress = ((progress ?: 0f) * 1000).roundToInt()
            // setLayoutParams (not just mutating them) so the start margin is resolved again.
            heroLeft.updateLayoutParams<ViewGroup.MarginLayoutParams> { marginStart = if (started) dp(10) else 0 }
            heroLeft.text = left
        } else {
            heroProgressRow.visibility = View.GONE
        }
    }

    /**
     * The full-screen image behind the hero: the first of [urls] that loads as a landscape image,
     * cross-faded in once loaded. With none, the backdrop fades out and [glowColor] (an app's own
     * colour), if given, lights the screen instead. An app's glow also shows while its image
     * loads, unless another backdrop is still on screen.
     */
    private fun showBackdrop(urls: List<String>, glowColor: Int?) {
        backdropJob?.cancel()
        val candidates = urls.filterNot { it in notLandscape }
        if (candidates.isEmpty()) {
            hideBackdrop()
            if (glowColor != null) showGlow(glowColor) else hideGlow()
            return
        }
        if (candidates.first() == backdropUrl) {
            revealBackdrop()
            return
        }
        if (glowColor != null && !backdropShown) showGlow(glowColor) else hideGlow()
        backdropJob = scope.launch {
            delay(150) // don't fetch every backdrop while the user scrolls past
            for (url in candidates) {
                val image = loadBackdrop(url) ?: continue
                val previous = backdrop.drawable
                if (backdropShown && previous != null) {
                    val fade: Drawable = CrossfadeDrawable(previous, image, Scale.FILL, durationMillis = 300)
                    backdrop.setImageDrawable(fade)
                    (fade as Animatable).start()
                } else {
                    backdrop.setImageDrawable(image)
                }
                backdropUrl = url
                revealBackdrop()
                return@launch
            }
            hideBackdrop()
            if (glowColor != null) showGlow(glowColor)
        }
    }

    /** Loads [url] for the backdrop: null if it fails, or isn't landscape (a portrait poster would crop badly). */
    private suspend fun loadBackdrop(url: String): Drawable? {
        if (url.startsWith(BannerArt.PREFIX)) {
            bannerBackdrops[url]?.let { return it }
            val made = withContext(Dispatchers.Default) { BannerArt.render(this@HomeActivity, url) }
            if (made != null) bannerBackdrops[url] = made
            return made
        }
        // YouTube publishes 640x480 (4:3, with black bars); the same video has a 1280x720 image too.
        sharperYouTube(url)?.takeIf { it !in noSharper }?.let { big ->
            val image = fetchBackdrop(big)?.takeIf { it.intrinsicWidth >= SHARP_WIDTH }
            if (image != null) {
                Log.i(TAG, "backdrop ${image.intrinsicWidth}x${image.intrinsicHeight} from ${TvArt.hostOf(big)} (larger image)")
                return image
            }
            noSharper += big
        }
        val result = fetchBackdropResult(url)
        val image = (result as? SuccessResult)?.drawable
        // Log only scheme and host: image URLs can carry account tokens.
        if (image == null) {
            Log.i(TAG, "backdrop from ${TvArt.hostOf(url)} failed: ${(result as? ErrorResult)?.throwable?.javaClass?.simpleName}")
            return null
        }
        if (image.intrinsicWidth < image.intrinsicHeight * 1.2f) {
            notLandscape += url
            Log.i(TAG, "backdrop from ${TvArt.hostOf(url)} is ${image.intrinsicWidth}x${image.intrinsicHeight}: not landscape")
            return null
        }
        Log.i(TAG, "backdrop ${image.intrinsicWidth}x${image.intrinsicHeight} from ${TvArt.hostOf(url)}")
        return image
    }

    private suspend fun fetchBackdropResult(url: String) = imageLoader.execute(
        ImageRequest.Builder(this)
            .data(url)
            .size(1920, 1080) // the TV's own resolution
            .precision(Precision.INEXACT)
            .build(),
    )

    private suspend fun fetchBackdrop(url: String): Drawable? = (fetchBackdropResult(url) as? SuccessResult)?.drawable

    /** The 1280x720 image of a YouTube thumbnail URL (i.ytimg.com/vi/<id>/hqdefault.jpg…); null for other URLs. */
    private fun sharperYouTube(url: String): String? {
        val uri = Uri.parse(url)
        if (uri.host?.endsWith("ytimg.com") != true) return null
        val match = YOUTUBE_THUMB.matchEntire(uri.path.orEmpty()) ?: return null
        if (match.groupValues[2] == "maxresdefault") return null
        return "https://i.ytimg.com/vi/${match.groupValues[1]}/maxresdefault.jpg"
    }

    private fun revealBackdrop() {
        backdropShown = true
        backdrop.animate().alpha(1f).setDuration(250).start()
        hideGlow()
    }

    private fun hideBackdrop() {
        backdropShown = false
        backdrop.animate().alpha(0f).setDuration(250).start()
    }

    private fun showGlow(color: Int) {
        glow.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            colors = intArrayOf(ColorUtils.setAlphaComponent(color, 150), Color.TRANSPARENT)
            gradientRadius = resources.displayMetrics.widthPixels * 0.55f
            setGradientCenter(0.78f, 0.32f)
        }
        glow.animate().alpha(1f).setDuration(250).start()
    }

    private fun hideGlow() {
        glow.animate().alpha(0f).setDuration(250).start()
    }

    /** The app's own colour, taken from its banner, for the glow behind the hero. */
    private fun accentOf(app: AppEntry): Int = accents.getOrPut(app.packageName) {
        val art = app.banner ?: app.icon
        if (art == null) {
            getColor(R.color.accent)
        } else {
            try {
                val palette = Palette.from(art.toBitmap(96, 54)).generate()
                palette.getVibrantColor(palette.getDominantColor(getColor(R.color.accent)))
            } catch (e: Exception) {
                getColor(R.color.accent)
            }
        }
    }

    // ---- actions ----

    private fun openCard(card: CwCard) {
        when (card) {
            is CwCard.Item -> when {
                card.item.ratingKey.startsWith(EPISODE_KEY) -> openSeries(card.item)
                card.item.app == PlexClient.PLEX_PACKAGE -> openInPlex(card.item)
                else -> openInApp(card.item)
            }
            is CwCard.Action -> when (card.kind) {
                CwCard.Kind.LINK -> startActivity(Intent(this, PlexLinkActivity::class.java))
                CwCard.Kind.RETRY -> {
                    showLoading()
                    refreshContinueWatching()
                }
                CwCard.Kind.OPEN_SOURCE -> launchPackage(card.app ?: cwSources().first())
                CwCard.Kind.OPEN_GUIDE -> openGuide()
                CwCard.Kind.INPUTS -> openInputs()
                CwCard.Kind.ALL_APPS -> startActivity(Intent(this, AllAppsActivity::class.java))
                CwCard.Kind.SYSTEM_SETTINGS -> startSafely(Intent(Settings.ACTION_SETTINGS))
                CwCard.Kind.ROWS_LAYOUT -> switchLayout(Prefs.LAYOUT_ROWS)
                CwCard.Kind.GRANT, CwCard.Kind.LOADING -> Unit
            }
        }
    }

    /**
     * A Watch Next item (Netflix…): its own link, as the app published it for the TV home screen,
     * which resumes it there. The link may only open that same app; if it fails, the app opens.
     */
    private fun openInApp(item: CwItem) {
        val intent = try {
            Intent.parseUri(item.deepLink, Intent.URI_INTENT_SCHEME)
        } catch (e: Exception) {
            null
        }
        if (intent != null) {
            if (intent.component?.packageName.let { it != null && it != item.app }) intent.component = null
            intent.selector = null
            intent.setPackage(item.app)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                startActivity(intent)
                return
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "${item.app} has no screen for its Watch Next link")
            } catch (e: Exception) {
                Log.w(TAG, "Watch Next link failed: ${e.javaClass.simpleName}")
            }
        }
        launchPackage(item.app)
    }

    /**
     * Plex quirks, measured on this TV: a Plex *started* by a link ignores that link and every later
     * one for minutes. A cold-started Plex shows "Can't reach server" for a link at 6 s, and plays it
     * cleanly at 9 s; it then takes 5-17 s until playback starts, and a new link in that time
     * restarts it with an "Item not known" error. So: open Plex normally, send the link (with the
     * resume offset) once Plex says it's ready (PlexWatch, via the accessibility service; without
     * it, at 9 s), and only retry if the server reports nothing playing 25 s later.
     * Coming back to the home screen stops this (onResume). Sending links while Plex is in front
     * needs "display over other apps" (README).
     */
    private fun openInPlex(item: CwItem) {
        val launch = packageManager.getLeanbackLaunchIntentForPackage(PlexClient.PLEX_PACKAGE)
            ?: packageManager.getLaunchIntentForPackage(PlexClient.PLEX_PACKAGE)
        if (launch == null) {
            Toast.makeText(this, getString(R.string.cant_open, getString(R.string.plex)), Toast.LENGTH_SHORT).show()
            return
        }
        val link = Intent(Intent.ACTION_VIEW, Uri.parse(item.deepLink))
            .setPackage(PlexClient.PLEX_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val plexOnScreen = CompletableDeferred<Unit>().also { stopSignal = it }
        val launched = SystemClock.elapsedRealtime()
        val launchedUptime = SystemClock.uptimeMillis() // PlexWatch's clock
        startSafely(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

        playbackJob?.cancel()
        playbackJob = scope.launch {
            val toScreen = withTimeoutOrNull(6_000) {
                plexOnScreen.await()
                SystemClock.elapsedRealtime() - launched
            } ?: 6_000L
            // Wait for Plex to say it's ready (see PlexWatch), never longer than READY_MAX_MS. If
            // none of its events arrive at all (service off), fall back to the fixed wait.
            var ready: Long? = null
            if (PlexWatch.connected) {
                ready = withTimeoutOrNull((READY_MAX_MS - (SystemClock.elapsedRealtime() - launched)).coerceAtLeast(0)) {
                    while (PlexWatch.readyAt <= launchedUptime) {
                        val silent = PlexWatch.lastEventAt <= launchedUptime
                        if (silent && SystemClock.uptimeMillis() - launchedUptime > NO_EVENTS_MS) return@withTimeoutOrNull -1L
                        delay(100)
                    }
                    PlexWatch.readyAt - launchedUptime
                }
            }
            if (ready != null && ready >= 0) {
                Log.i(TAG, "Plex on screen after $toScreen ms, ready after $ready ms")
                delay(READY_MARGIN_MS)
            } else if (ready == null && PlexWatch.connected) {
                Log.i(TAG, "Plex on screen after $toScreen ms, no ready signal in $READY_MAX_MS ms")
            } else {
                // No accessibility service: a fixed wait, enough for a cold start.
                Log.i(TAG, "Plex on screen after $toScreen ms; first link at $FIRST_LINK_MS ms")
                delay((FIRST_LINK_MS - (SystemClock.elapsedRealtime() - launched)).coerceAtLeast(0))
            }
            val start = SystemClock.elapsedRealtime()
            var nextLink = 0L
            var nextCheck = 1500L
            var links = 0
            var canCheck = true
            // One link, then wait: Plex can take 5-17 s to start playing, and a new link in that
            // time restarts it ("Item not known…" errors). Retry once if nothing plays by then.
            while (true) {
                val elapsed = SystemClock.elapsedRealtime() - start
                if (elapsed > GIVE_UP_MS || links >= MAX_LINKS && elapsed >= nextLink || !canCheck && links >= 1) {
                    Log.i(TAG, "stopped sending ${item.ratingKey} after $links link(s), ${elapsed} ms")
                    return@launch
                }
                if (elapsed >= nextLink) {
                    try {
                        startActivity(link)
                    } catch (e: Exception) {
                        Log.w(TAG, "link failed: $e")
                        return@launch
                    }
                    links++
                    nextLink = elapsed + RETRY_AFTER_MS
                }
                if (canCheck && elapsed >= nextCheck) {
                    val at = withContext(Dispatchers.IO) { plex.playingAt(item.ratingKey) }
                    if (at == null) {
                        canCheck = false // e.g. a shared server: no way to confirm, keep the one link
                    } else if (at >= 0) {
                        Log.i(TAG, "playback of ${item.ratingKey} confirmed at ${at / 1000} s (asked for ${item.resumeSeconds} s) " +
                            "after ${SystemClock.elapsedRealtime() - start} ms, $links link(s)")
                        return@launch
                    }
                    nextCheck = SystemClock.elapsedRealtime() - start + 1_500
                }
                delay(200)
            }
        }
    }

    private fun openInputs() {
        val intent = Intent(ACTION_VIEW_INPUTS)
        val handlers = packageManager.queryIntentActivities(intent, 0)
            .map { it.activityInfo }
            .filter { it.packageName != packageName }
        // Prefer Sony's own input picker over the stock launcher's.
        val pick = handlers.firstOrNull { it.packageName == "com.android.systemui" } ?: handlers.firstOrNull()
        if (pick != null) {
            startSafely(intent.setClassName(pick.packageName, pick.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            launchPackage(LIVE_TV_PACKAGE)
        }
    }

    private fun launchPackage(pkg: String) {
        val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) {
            Toast.makeText(this, getString(R.string.cant_open, pkg), Toast.LENGTH_SHORT).show()
            return
        }
        startSafely(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun openGuide() = startActivity(Intent(this, GuideActivity::class.java))

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            val what = intent.component?.packageName ?: intent.action.orEmpty()
            Toast.makeText(this, getString(R.string.cant_open, what), Toast.LENGTH_SHORT).show()
        }
    }

    private fun editApp(app: AppEntry) {
        val pkg = app.packageName
        val sources = cwSources()
        // Plex and Netflix can each feed a Continue watching row, alone or one row each.
        val rowChoices: List<Pair<String, () -> Unit>> = when {
            pkg !in CW_SOURCES -> emptyList()
            pkg !in sources -> listOf(
                getString(R.string.use_for_cw) to { setCwSources(listOf(pkg), pkg) },
                if (sources.size < 2) {
                    getString(R.string.add_cw_row) to { setCwSources(sources + pkg, pkg) }
                } else {
                    getString(R.string.cw_replace_second, sourceName(sources[1])) to { setCwSources(listOf(sources[0], pkg), pkg) }
                },
            )
            sources.size == 2 -> listOfNotNull(
                (getString(R.string.cw_row_first) to { setCwSources(listOf(pkg) + (sources - pkg), pkg) }).takeIf { sources[1] == pkg },
                getString(R.string.remove_cw_row) to { setCwSources(sources - pkg, pkg) },
            )
            else -> emptyList() // the only row: switch from the other app
        }
        val choices: List<Pair<String, () -> Unit>> = rowChoices + listOf(
            getString(R.string.move) to { startMove(app) },
            getString(R.string.remove_from_row) to {
                apps.remove(pkg)
                loadApps()
            },
        ) + buttonChoices(pkg, app.label)
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(app.label)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which -> choices[which].second() }
            .show()
    }

    /** Sets the Continue watching rows (one or two apps, top first), keeping focus on [focus]'s tile. */
    private fun setCwSources(sources: List<String>, focus: String) {
        val before = cwSources()
        prefs.cwSources = sources
        val message = if (sources.size == 2) {
            getString(R.string.cw_two_rows, sourceName(sources[0]), sourceName(sources[1]))
        } else {
            getString(R.string.cw_switched, sourceName(sources[0]))
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        refreshContinueWatching() // lays the screen out for one or two rows
        // A placeholder in the rows whose app changed; the others keep their tiles while they reload.
        val loading = listOf(action(CwCard.Kind.LOADING, R.string.loading, getString(R.string.loading_message)))
        sources.forEachIndexed { row, source -> if (before.getOrNull(row) != source) showCards(row, loading) }
        loadApps(focus = focus) // the apps may have moved between the grid and the single row
    }

    // ---- remote buttons ----

    /** Menu items for the buttons that open [target] (a package, or the guide): assign one, or take one back. */
    private fun buttonChoices(target: String, label: String): List<Pair<String, () -> Unit>> =
        listOf(getString(R.string.assign_button) to { askForButton(target, label) }) +
            prefs.buttonApps.filterValues { it == target }.keys.sorted().map { key ->
                getString(R.string.remove_button, RemoteButtons.name(this, key)) to { removeButton(key, label) }
            }

    /** Hold OK on the top bar's guide button: the remote buttons that open the guide. */
    private fun editButtons(target: String, label: String) {
        val rows = target == RemoteButtons.GUIDE && !band // the band layout has no rows to choose
        val choices = (if (rows) episodesRowChoices() else emptyList()) + buttonChoices(target, label)
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(label)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which -> choices[which].second() }
            .show()
    }

    /** Waits for the remote button that should open [target] ([label]); Cancel or Back stops waiting. */
    private fun askForButton(target: String, label: String) {
        if (!PlexWatch.connected) {
            // Only Cinema's accessibility service sees buttons before the TV's own software does.
            AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
                .setTitle(R.string.service_off_title)
                .setMessage(R.string.service_off_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val prompt = AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(getString(R.string.assign_title, label))
            .setMessage(R.string.assign_message)
            .setNegativeButton(R.string.cancel, null)
            .create()
        prompt.setOnDismissListener {
            RemoteButtons.learner = null
            if (buttonPrompt === prompt) buttonPrompt = null
        }
        RemoteButtons.learner = { key ->
            prompt.dismiss()
            assignButton(key, target, label)
        }
        buttonPrompt = prompt
        prompt.show()
    }

    private fun assignButton(key: Int, target: String, label: String) {
        val buttons = prefs.buttonApps
        val before = buttons[key]
        prefs.buttonApps = buttons + (key to target)
        val name = RemoteButtons.name(this, key)
        val message = if (before != null && before != target) {
            getString(R.string.button_moved, name, label, labelOf(before))
        } else {
            getString(R.string.button_assigned, name, label)
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun removeButton(key: Int, label: String) {
        prefs.buttonApps = prefs.buttonApps - key
        Toast.makeText(this, getString(R.string.button_removed, RemoteButtons.name(this, key), label), Toast.LENGTH_SHORT).show()
    }

    private fun labelOf(pkg: String): String = if (pkg == RemoteButtons.GUIDE) getString(R.string.guide) else try {
        packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    // ---- moving an app ----

    /** Lifts [app]: the arrows carry it through the grid, OK puts it down there, Back cancels. */
    private fun startMove(app: AppEntry) {
        appsJob?.cancel() // a reload mustn't reorder the row under the user
        moving = app.packageName
        okPressed = false
        orderBeforeMove = appsAdapter.apps
        appsAdapter.lifted = app.packageName
        focusLifted(appsAdapter.apps.indexOfFirst { it.packageName == app.packageName })
        showApp(app)
    }

    /** Keeps focus on the lifted tile (after the menu closes, focus could land elsewhere). */
    private fun focusLifted(index: Int) {
        if (index < 0) return
        appsView.selectedPosition = index
        if (!appsView.hasFocus()) appsView.requestFocus()
    }

    private fun endMove(keep: Boolean) {
        if (band) return endBandMove(keep)
        val pkg = moving ?: return
        moving = null
        appsAdapter.lifted = null
        if (keep) {
            apps.setRow(appsAdapter.apps.map { it.packageName })
        } else {
            appsAdapter.apps = orderBeforeMove
        }
        appsAdapter.apps.firstOrNull { it.packageName == pkg }?.let(::showApp) // drops the hint
        loadApps(focus = pkg)
    }

    /**
     * One step of the lifted app: Left/Right one place (wrapping across rows), Up/Down one row.
     * In the single row of apps (two Continue watching rows), only Left/Right.
     */
    private fun stepMove(pkg: String, keyCode: Int) {
        val from = appsAdapter.apps.indexOfFirst { it.packageName == pkg }
        if (from < 0) return
        val last = appsAdapter.itemCount - 1
        val to = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> from - 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> from + 1
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (twoRows) from else stepRow(from, last, keyCode)
            else -> from
        }
        if (to !in 0..last || to == from) {
            focusLifted(from)
            return
        }
        appsAdapter.moveItem(from, to)
        focusLifted(to)
    }

    private fun stepRow(from: Int, last: Int, keyCode: Int): Int =
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> from - APP_COLUMNS
            // Down from a row above a shorter last row: to the end of the row.
            KeyEvent.KEYCODE_DPAD_DOWN ->
                if (from + APP_COLUMNS <= last) from + APP_COLUMNS
                else if (from / APP_COLUMNS < last / APP_COLUMNS) last
                else from
            else -> from
        }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val pkg = moving ?: return if (event.keyCode == KeyEvent.KEYCODE_GUIDE) {
            // The remote's Guide button, if the TV passes it on: Cinema's own guide.
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) openGuide()
            true
        } else if (band && event.action == KeyEvent.ACTION_DOWN && bandKey(event.keyCode)) {
            true
        } else {
            super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (band) stepBandMove(pkg, event.keyCode) else stepMove(pkg, event.keyCode)
                }
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                // Place on release, and only for a press that started in move mode (not the
                // release of the OK that picked "Move" in the menu).
                if (event.action == KeyEvent.ACTION_DOWN) okPressed = true
                else if (event.action == KeyEvent.ACTION_UP && okPressed) endMove(keep = true)
            }
            KeyEvent.KEYCODE_BACK -> if (event.action == KeyEvent.ACTION_UP) endMove(keep = false)
            else -> return super.dispatchKeyEvent(event) // volume, media keys…
        }
        return true
    }

    // ---- band layout ----

    private fun setUpBand() {
        bandGrid = findViewById(R.id.bandGrid)
        bandAdapter = AppsAdapter(
            onFocus = ::focusBandApp,
            onClick = ::openBandApp,
            onLongClick = ::holdBandApp,
            tileWidthDp = BAND_TILE_WIDTH,
            tileHeightDp = BAND_TILE_HEIGHT,
            focusScale = 1f,
            loop = true,
        )
        appBand = AppBand(bandGrid, bandAdapter, dp(BAND_TILE_HEIGHT), dp(BAND_GAP))
        moveBanner = findViewById(R.id.moveBanner)
    }

    /** The TV guide as the band's first "app". */
    private fun guideEntry() = AppEntry(
        packageName = GUIDE_ENTRY,
        component = ComponentName(this, GuideActivity::class.java),
        label = getString(R.string.guide),
        banner = null,
        icon = getDrawable(R.drawable.ic_guide),
    )

    /** Settings as the band's last "app": its row holds Inputs, All apps, the TV's settings and the other layout. */
    private fun settingsEntry() = AppEntry(
        packageName = SETTINGS_ENTRY,
        component = ComponentName(this, HomeActivity::class.java),
        label = getString(R.string.settings),
        banner = null,
        icon = getDrawable(R.drawable.ic_settings),
    )

    /**
     * The band: the TV guide, the home row, then Settings; [focus] (a package) or the app in the
     * middle stays there.
     */
    private fun loadBandApps(focus: String? = null) {
        appsJob?.cancel()
        appsJob = scope.launch {
            val list = listOf(guideEntry()) + withContext(Dispatchers.IO) { apps.homeRow() } + settingsEntry()
            val keep = focus ?: bandApps.getOrNull(appBand.selectedIndex)?.packageName
            val changed = list.map { it.packageName } != bandApps.map { it.packageName }
            bandApps = list
            bandAdapter.apps = list
            when {
                !bandPlaced -> {
                    bandPlaced = true
                    appBand.select(0)
                    bandGrid.requestFocus()
                    bandGrid.post { if (!bandGrid.hasFocus()) bandGrid.requestFocus() }
                }
                changed || focus != null -> {
                    appBand.select(list.indexOfFirst { it.packageName == keep }.coerceAtLeast(0))
                    if (focus != null) bandGrid.requestFocus()
                }
            }
        }
    }

    /** The app in the middle of the band: its name and artwork, and its own row below. */
    private fun focusBandApp(app: AppEntry) {
        showBandRow(app)
        showBandApp(app)
    }

    /** The hero for [app]: its name, what's first in its row, and artwork. */
    private fun showBandApp(app: AppEntry) {
        focusedApp = app
        val first = if (bandRowFor == app.packageName) (cwAdapter.cards.firstOrNull() as? CwCard.Item)?.item else null
        val meta = when (app.packageName) {
            SETTINGS_ENTRY -> getString(R.string.band_menu)
            else -> first?.let { listOf(it.title, it.subtitle).filter { s -> s.isNotBlank() }.distinct().joinToString(" · ") }
        }
        val playing = first?.takeIf { app.packageName != moving }
        setHero(app.label, meta, playing?.progress, playing?.timeLeft)
        val own = app.packageName == GUIDE_ENTRY || app.packageName == SETTINGS_ENTRY
        val glow = if (own) getColor(R.color.accent) else accentOf(app)
        showBackdrop(artFor(app), glowColor = glow)
        highlight(2)
    }

    /**
     * The row below the hero for [app] (hidden when it has nothing): shown at once if loaded since
     * Cinema came back, else loaded once the band rests on the app for a moment.
     */
    private fun showBandRow(app: AppEntry, reload: Boolean = false) {
        val pkg = app.packageName
        if (!reload && pkg == bandRowFor && bandCards.containsKey(pkg)) return
        bandRowJob?.cancel()
        val otherApp = pkg != bandRowFor
        bandRowFor = pkg
        labelBandRow(app)
        val cached = bandCards[pkg]
        // Turning the band from the row: a loading card keeps the focus in the row meanwhile.
        val waiting = if (cached == null && rowWanted) listOf(action(CwCard.Kind.LOADING, R.string.loading, "")) else emptyList()
        showBandCards(cached ?: waiting, first = otherApp)
        if (cached != null && !reload) return
        bandRowJob = scope.launch {
            if (cached == null) delay(BAND_ROW_DELAY_MS) // not for every app the band turns past
            val cards = bandCardsFor(app)
            bandCards[pkg] = cards
            if (bandRowFor != pkg) return@launch
            showBandCards(cards, first = cached == null)
            // Plex, the TV guide and the broadcasters take their backdrop from the row.
            if (bandGrid.hasFocus()) focusedApp?.takeIf { it.packageName == pkg }?.let(::showBandApp)
        }
    }

    /**
     * What the row shows for [app]: the TV guide, the episodes of every followed series; Plex, its
     * Continue watching; VRT MAX, VTM GO and Play, the followed series on their channels; and every
     * app (those three too), what it publishes for the TV home screen as Continue watching (TvArt).
     */
    private suspend fun bandCardsFor(app: AppEntry): List<CwCard> {
        val pkg = app.packageName
        if (pkg == GUIDE_ENTRY) return episodeCards()
        if (pkg == SETTINGS_ENTRY) return settingsCards()
        if (pkg == PlexClient.PLEX_PACKAGE) {
            // Linking and retrying stay; "nothing to resume" doesn't need a row.
            return cardsFor(pkg).filterNot { it is CwCard.Action && it.kind == CwCard.Kind.OPEN_SOURCE }
        }
        val following = if (pkg in broadcasters) {
            episodeCards().filter { it is CwCard.Item && it.item.app == pkg }
        } else {
            emptyList()
        }
        val own = withContext(Dispatchers.IO) { tvArt.continueWatching(pkg, prefs.smartTubeRow) }.orEmpty().map { CwCard.Item(it) }
        return following + own
    }

    /** The Settings tile's row: what the settings button and its menu held in the classic layout. */
    private fun settingsCards() = listOf(
        action(CwCard.Kind.INPUTS, R.string.inputs, getString(R.string.inputs_message)),
        action(CwCard.Kind.ALL_APPS, R.string.all_apps, getString(R.string.all_apps_message)),
        action(CwCard.Kind.SYSTEM_SETTINGS, R.string.settings, getString(R.string.settings_message)),
        action(CwCard.Kind.ROWS_LAYOUT, R.string.rows_layout_title, getString(R.string.layout_rows)),
    )

    /** "Following · from the TV guide", "Following · in VTM GO", or "Continue watching · from Plex". */
    private fun labelBandRow(app: AppEntry) {
        val pkg = app.packageName
        when {
            pkg == SETTINGS_ENTRY -> {
                cwLabel.setText(R.string.settings)
                cwSourceLabel.text = ""
            }
            pkg in SmartTube.PACKAGES -> {
                cwLabel.text = smartTubeRowLabel(prefs.smartTubeRow)
                cwSourceLabel.text = getString(R.string.from_app, app.label)
            }
            pkg == GUIDE_ENTRY -> {
                cwLabel.setText(R.string.new_episodes)
                cwSourceLabel.text = getString(R.string.from_guide)
            }
            pkg in broadcasters -> {
                cwLabel.setText(R.string.new_episodes)
                cwSourceLabel.text = getString(R.string.in_app, app.label)
            }
            else -> {
                cwLabel.setText(R.string.continue_watching)
                cwSourceLabel.text = getString(R.string.from_app, app.label)
            }
        }
    }

    /**
     * Puts [cards] in the row (hidden when empty). [first]: another app's row, so it starts at its
     * first card. After Up/Down in the row the focus goes on in the new row, or to the band without one.
     */
    private fun showBandCards(cards: List<CwCard>, first: Boolean = false) {
        val visible = cards.isNotEmpty()
        val hadFocus = cwRow.hasFocus()
        cwAdapter.cards = cards
        cwRow.visibility = if (visible) View.VISIBLE else View.GONE
        cwHeader.visibility = cwRow.visibility
        if (visible && first) cwRow.selectedPosition = 0
        when {
            !visible -> {
                if (hadFocus) bandGrid.requestFocus()
                rowWanted = false
            }
            hadFocus || rowWanted -> {
                if (!hadFocus) cwRow.requestFocus()
                if (cards.none { it is CwCard.Action && it.kind == CwCard.Kind.LOADING }) rowWanted = false
                showBandCard(cards[cwRow.selectedPosition.coerceIn(0, cards.lastIndex)])
            }
        }
    }

    /** The hero for a card in the band's row; while the row loads, the app's. */
    private fun showBandCard(card: CwCard) {
        if (card is CwCard.Action && card.kind == CwCard.Kind.LOADING) {
            bandApps.getOrNull(appBand.selectedIndex)?.let(::showBandApp)
        } else {
            showCard(card, 0)
        }
    }

    /** OK in the band: the TV guide, or the app; on Settings, into its row (Inputs, All apps…). */
    private fun openBandApp(app: AppEntry) {
        when (app.packageName) {
            GUIDE_ENTRY -> openGuide()
            SETTINGS_ENTRY -> {
                bandRowJob?.cancel()
                bandCards[SETTINGS_ENTRY] = settingsCards()
                bandRowFor = SETTINGS_ENTRY
                labelBandRow(app)
                showBandCards(settingsCards(), first = true)
                cwRow.requestFocus()
            }
            else -> apps.launch(this, app)
        }
    }

    /**
     * Hold OK in the band: the TV guide's remote buttons; for an app, move it (or straight to the
     * top), take it off, its buttons. Settings has nothing to hold: it can't go.
     */
    private fun holdBandApp(app: AppEntry) {
        val pkg = app.packageName
        if (pkg == GUIDE_ENTRY) return editButtons(RemoteButtons.GUIDE, app.label)
        if (pkg == SETTINGS_ENTRY) return
        val choices: List<Pair<String, () -> Unit>> = listOf(
            getString(R.string.move) to { startBandMove(app) },
            getString(R.string.move_to_top) to { moveToTop(pkg) },
            getString(R.string.remove_from_row) to {
                apps.remove(pkg)
                loadApps()
            },
        ) + smartTubeChoices(app) + buttonChoices(pkg, app.label)
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(app.label)
            .setItems(choices.map { it.first }.toTypedArray()) { _, which -> choices[which].second() }
            .show()
    }

    private fun smartTubeRowLabel(row: String) = getString(
        when (row) {
            TvArt.ROW_SUBSCRIPTIONS -> R.string.row_subscriptions
            TvArt.ROW_HISTORY -> R.string.row_history
            else -> R.string.row_recommended
        },
    )

    /** For SmartTube: which of its home-screen rows the band shows (Recommended, Subscriptions, History). */
    private fun smartTubeChoices(app: AppEntry): List<Pair<String, () -> Unit>> {
        if (app.packageName !in SmartTube.PACKAGES) return emptyList()
        return listOf(getString(R.string.smarttube_row, smartTubeRowLabel(prefs.smartTubeRow)) to {
            val rows = listOf(TvArt.ROW_RECOMMENDED, TvArt.ROW_SUBSCRIPTIONS, TvArt.ROW_HISTORY)
            AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
                .setTitle(R.string.smarttube_row_title)
                .setSingleChoiceItems(rows.map(::smartTubeRowLabel).toTypedArray(), rows.indexOf(prefs.smartTubeRow)) { dialog, which ->
                    prefs.smartTubeRow = rows[which]
                    dialog.dismiss()
                    bandCards.remove(app.packageName)
                    labelBandRow(app)
                    showBandRow(app, reload = true)
                }
                .show()
            Unit
        })
    }

    /** The home row as saved: the band without the TV guide and Settings. */
    private fun bandRow(list: List<AppEntry> = bandApps) =
        list.filter { it.packageName != GUIDE_ENTRY && it.packageName != SETTINGS_ENTRY }.map { it.packageName }

    /** Puts [pkg] first in the home row, right after the TV guide; the band stays on it. */
    private fun moveToTop(pkg: String) {
        val row = bandRow().toMutableList()
        if (!row.remove(pkg)) return
        row.add(0, pkg)
        apps.setRow(row)
        loadBandApps(focus = pkg)
    }

    /** Lifts [app] in the middle of the band: Up/Down carry it through the band, OK puts it down, Back cancels. */
    private fun startBandMove(app: AppEntry) {
        appsJob?.cancel() // a reload mustn't reorder the band under the user
        moving = app.packageName
        okPressed = false
        orderBeforeMove = bandApps
        bandAdapter.lifted = app.packageName
        moveBanner.text = getString(R.string.move_banner, app.label)
        moveBanner.visibility = View.VISIBLE
        if (!bandGrid.hasFocus()) bandGrid.requestFocus()
        showBandApp(app)
    }

    /**
     * One step of the lifted app, up or down past its neighbour. The lifted app stays in the middle:
     * the band turns one place with it, so the neighbour ends up on its other side. The TV guide
     * stays first and Settings last.
     */
    private fun stepBandMove(pkg: String, keyCode: Int) {
        val step = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> -1
            KeyEvent.KEYCODE_DPAD_DOWN -> +1
            else -> return
        }
        val list = bandApps.toMutableList()
        val from = list.indexOfFirst { it.packageName == pkg }
        val to = from + step
        if (from < 0 || to !in 1 until list.lastIndex) return
        list.add(to, list.removeAt(from))
        bandApps = list
        bandAdapter.apps = list
        bandGrid.selectedPosition = bandGrid.selectedPosition + step
        if (!bandGrid.hasFocus()) bandGrid.requestFocus()
    }

    private fun endBandMove(keep: Boolean) {
        val pkg = moving ?: return
        moving = null
        bandAdapter.lifted = null
        moveBanner.visibility = View.GONE
        if (keep) {
            apps.setRow(bandRow())
        } else {
            bandApps = orderBeforeMove
            bandAdapter.apps = orderBeforeMove
            appBand.select(orderBeforeMove.indexOfFirst { it.packageName == pkg }.coerceAtLeast(0))
        }
        bandApps.firstOrNull { it.packageName == pkg }?.let(::showBandApp) // drops the hint
        loadBandApps(focus = pkg)
    }

    /** Hold OK on Settings (rows layout): the band layout (which has its own card to come back). */
    private fun layoutMenu() {
        AlertDialog.Builder(this, R.style.Theme_Cinema_Dialog)
            .setTitle(R.string.layout_title)
            .setItems(arrayOf(getString(R.string.layout_band))) { _, _ -> switchLayout(Prefs.LAYOUT_BAND) }
            .show()
    }

    private fun switchLayout(layout: String) {
        prefs.homeLayout = layout
        recreate()
    }

    /**
     * The arrows in the band layout. Up and Down always turn the band, also from the row: the row
     * then shows the next app's and keeps the focus (or, without one, the band takes it). Left and
     * Right go through the row: from the band into its first card, and Left on the first card back
     * to the band. True if handled.
     */
    private fun bandKey(keyCode: Int): Boolean {
        val rowShown = cwRow.visibility == View.VISIBLE && cwAdapter.itemCount > 0
        return when {
            bandGrid.hasFocus() -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (rowShown) {
                        cwRow.selectedPosition = 0
                        cwRow.requestFocus()
                        click(keyCode)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    rowWanted = false // turning the band itself: stay in the band
                    false
                }
                else -> false
            }
            cwRow.hasFocus() -> when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (cwRow.selectedPosition <= 0) {
                    rowWanted = false
                    bandGrid.requestFocus()
                    click(keyCode)
                    true
                } else {
                    false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> cwRow.selectedPosition >= cwAdapter.itemCount - 1 // the end: stay
                KeyEvent.KEYCODE_DPAD_UP -> turnBand(-1).also { click(keyCode) }
                KeyEvent.KEYCODE_DPAD_DOWN -> turnBand(+1).also { click(keyCode) }
                else -> false
            }
            else -> false
        }
    }

    /** The TV's navigation sound, which Android only plays when it moves the focus itself. */
    private fun click(keyCode: Int) {
        val effect = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> SoundEffectConstants.NAVIGATION_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> SoundEffectConstants.NAVIGATION_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> SoundEffectConstants.NAVIGATION_LEFT
            else -> SoundEffectConstants.NAVIGATION_RIGHT
        }
        window.decorView.playSoundEffect(effect)
    }

    /** Up/Down in the row: the band turns one app on and the row follows it. */
    private fun turnBand(step: Int): Boolean {
        if (bandApps.isEmpty()) return true
        rowWanted = true
        val position = bandGrid.selectedPosition + step
        bandGrid.setSelectedPositionSmooth(position)
        // Its row (or a loading card) takes over the hero; without one, the band takes the focus.
        showBandRow(bandAdapter.appAt(position))
        return true
    }

    companion object {
        /** Whether Cinema's home screen is on screen (between onStart and onStop). */
        @Volatile var inFront = false
            private set

        /**
         * Whether the home screen is the screen in front (between onResume and onPause). Stricter than
         * [inFront]: after fast app switches Android can leave Cinema paused without stopping it.
         */
        @Volatile var resumed = false
            private set

        private const val TAG = "Cinema"
        private const val APP_COLUMNS = 7 // 7 x 112 dp tiles + 6 x 12 dp gaps fit the 864 dp between the margins
        private const val FIRST_LINK_MS = 9_000L // without the ready signal; cold start: a link at 6 s errors, at 9 s it plays
        private const val READY_MAX_MS = 15_000L // longest wait for Plex's ready signal (cold: 7-11 s)
        private const val NO_EVENTS_MS = 4_000L // no Plex events by then: they aren't coming, use FIRST_LINK_MS
        private const val READY_MARGIN_MS = 500L // after the signal (warm: a link 1 s after the window plays)
        private const val RETRY_AFTER_MS = 25_000L // playback can take up to ~17 s to start; don't interrupt it
        private const val MAX_LINKS = 2
        private const val GIVE_UP_MS = 60_000L
        private const val ACTION_VIEW_INPUTS = "com.android.tv.action.VIEW_INPUTS"
        private const val LIVE_TV_PACKAGE = "com.sony.dtv.tvx"
        private const val NETFLIX_PACKAGE = "com.netflix.ninja"
        private val CW_SOURCES = setOf(PlexClient.PLEX_PACKAGE, NETFLIX_PACKAGE, Episodes.SOURCE) // what can feed a row
        private const val EPISODE_KEY = "episode:" // ratingKey prefix of Following cards
        private val EPISODE_NUMBER = Regex("(?i)(aflevering|episode)\\s*\\d+") // an episode "name" that's only its number
        private const val GUIDE_ENTRY = "cinema:guide" // the TV guide's place in the band (not a package)
        private const val SETTINGS_ENTRY = "cinema:settings" // Settings, last in the band
        private const val BAND_TILE_WIDTH = 126 // dp: 168x94 px of the mockup at 1280 px wide
        private const val BAND_TILE_HEIGHT = 71
        private const val BAND_GAP = 9
        private const val BAND_ROW_DELAY_MS = 250L // the band rests on an app this long before its row loads
        private const val SHARP_WIDTH = 1000 // px: YouTube's stand-in for a missing large image is 120x90
        private val YOUTUBE_THUMB = Regex("/(?:vi|vi_webp)/([^/]+)/(default|mqdefault|hqdefault|sddefault|hq720|maxresdefault)\\.(?:jpg|webp)")
    }
}
