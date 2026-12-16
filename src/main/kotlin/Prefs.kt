package local.cinema.launcher

import android.content.Context
import java.util.UUID

/** The launcher's private settings: Plex link, last working server, home-row order, remote buttons, followed series. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("cinema", Context.MODE_PRIVATE)

    /** Stable id that identifies this TV to Plex (X-Plex-Client-Identifier). */
    val clientId: String
        get() = sp.getString(KEY_CLIENT_ID, null) ?: UUID.randomUUID().toString().also {
            sp.edit().putString(KEY_CLIENT_ID, it).apply()
        }

    /** Plex account token from the plex.tv/link flow; null until linked. */
    var plexToken: String?
        get() = sp.getString(KEY_TOKEN, null)
        set(value) {
            sp.edit().putString(KEY_TOKEN, value).apply()
        }

    /** The Plex server and connection that worked last time. */
    var server: PlexServer?
        get() {
            val url = sp.getString(KEY_SERVER_URL, null) ?: return null
            val token = sp.getString(KEY_SERVER_TOKEN, null) ?: return null
            return PlexServer(
                name = sp.getString(KEY_SERVER_NAME, null) ?: "Plex",
                machineId = sp.getString(KEY_SERVER_ID, null) ?: "",
                baseUrl = url,
                token = token,
            )
        }
        set(value) {
            val editor = sp.edit()
            if (value == null) {
                editor.remove(KEY_SERVER_URL).remove(KEY_SERVER_NAME).remove(KEY_SERVER_ID).remove(KEY_SERVER_TOKEN)
            } else {
                editor.putString(KEY_SERVER_URL, value.baseUrl)
                    .putString(KEY_SERVER_NAME, value.name)
                    .putString(KEY_SERVER_ID, value.machineId)
                    .putString(KEY_SERVER_TOKEN, value.token)
            }
            editor.apply()
        }

    /** Package names in the home row, in order; null until the user edits the row. */
    var rowOrder: List<String>?
        get() = sp.getString(KEY_ROW, null)?.split('\n')?.filter { it.isNotBlank() }
        set(value) {
            sp.edit().putString(KEY_ROW, value?.joinToString("\n")).apply()
        }

    /** Every launchable package seen so far, so newly installed apps can be spotted. */
    var knownPackages: Set<String>
        get() = sp.getStringSet(KEY_KNOWN, null)?.toSet() ?: emptySet()
        set(value) {
            sp.edit().putStringSet(KEY_KNOWN, value).apply()
        }

    /**
     * The apps the Continue watching rows come from (package names), top row first: Plex unless the
     * user picked another, or two apps for two rows. (1.4 stored a single app under KEY_CW_SOURCE.)
     */
    var cwSources: List<String>
        get() = sp.getString(KEY_CW_SOURCES, null)?.split('\n')?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() }
            ?: listOf(sp.getString(KEY_CW_SOURCE, null) ?: PlexClient.PLEX_PACKAGE)
        set(value) {
            sp.edit().putString(KEY_CW_SOURCES, value.joinToString("\n")).remove(KEY_CW_SOURCE).apply()
        }

    /** The home screen's layout: [LAYOUT_ROWS] (rows of apps under Continue watching) or [LAYOUT_BAND]. */
    var homeLayout: String
        get() = sp.getString(KEY_LAYOUT, null) ?: LAYOUT_ROWS
        set(value) {
            sp.edit().putString(KEY_LAYOUT, value).apply()
        }

    /** Which of SmartTube's home-screen rows the band layout shows for it ([TvArt.ROW_RECOMMENDED]…). */
    var smartTubeRow: String
        get() = sp.getString(KEY_SMARTTUBE_ROW, null) ?: TvArt.ROW_RECOMMENDED
        set(value) {
            sp.edit().putString(KEY_SMARTTUBE_ROW, value).apply()
        }

    /**
     * Remote buttons that open an app ([RemoteButtons.id] → package, or [RemoteButtons.GUIDE]);
     * [RemoteButtons.DEFAULT] until changed. Buttons saved by an older Cinema get Guide → guide
     * added, until the buttons are saved again.
     */
    var buttonApps: Map<Int, String>
        get() {
            val stored = sp.getString(KEY_BUTTONS, null)?.let { stored ->
                stored.split('\n').mapNotNull { line ->
                    val (code, pkg) = line.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                    code.toIntOrNull()?.takeIf { it != 0 }?.let { it to pkg }
                }.toMap()
            } ?: return RemoteButtons.DEFAULT
            val guideKnown = sp.getBoolean(KEY_BUTTONS_GUIDE, false) || RemoteButtons.GUIDE_KEY in stored
            return if (guideKnown) stored else stored + (RemoteButtons.GUIDE_KEY to RemoteButtons.GUIDE)
        }
        set(value) {
            sp.edit().putString(KEY_BUTTONS, value.entries.joinToString("\n") { "${it.key}=${it.value}" })
                .putBoolean(KEY_BUTTONS_GUIDE, true)
                .apply()
        }

    /** Series followed from the TV guide (their titles there), for the Following row ([Episodes]). */
    var followedSeries: Set<String>
        get() = sp.getStringSet(KEY_FOLLOWED, null)?.toSet() ?: emptySet()
        set(value) {
            sp.edit().putStringSet(KEY_FOLLOWED, value).apply()
        }

    /** New episodes found so far, as [Episodes] stores them (JSON); null before the first look. */
    var episodesJson: String?
        get() = sp.getString(KEY_EPISODES, null)
        set(value) {
            sp.edit().putString(KEY_EPISODES, value).apply()
        }

    /** Up to when the guide was searched for new episodes (epoch ms); 0: search the whole week again. */
    var episodesScannedUntil: Long
        get() = sp.getLong(KEY_EPISODES_UNTIL, 0L)
        set(value) {
            sp.edit().putLong(KEY_EPISODES_UNTIL, value).apply()
        }

    /** Where you are in the followed series, per series, as [Episodes] keeps it (JSON). */
    var playbackJson: String?
        get() = sp.getString(KEY_PLAYBACK, null)
        set(value) {
            sp.edit().putString(KEY_PLAYBACK, value).apply()
        }

    /** Series pages found in the broadcaster apps (VTM GO), as "normalised name\tlink". */
    var seriesPages: Set<String>
        get() = sp.getStringSet(KEY_SERIES_PAGES, null)?.toSet() ?: emptySet()
        set(value) {
            sp.edit().putStringSet(KEY_SERIES_PAGES, value).apply()
        }

    /** New episodes taken off the row with "Seen" (their keys). */
    var seenEpisodes: Set<String>
        get() = sp.getStringSet(KEY_EPISODES_SEEN, null)?.toSet() ?: emptySet()
        set(value) {
            sp.edit().putStringSet(KEY_EPISODES_SEEN, value).apply()
        }

    fun forgetPlex() {
        plexToken = null
        server = null
    }

    companion object {
        const val LAYOUT_ROWS = "rows"
        /** The apps in a band on the right that turns (HomeActivity), one row below for the focused app. */
        const val LAYOUT_BAND = "band"

        private const val KEY_LAYOUT = "homeLayout"
        private const val KEY_SMARTTUBE_ROW = "smartTubeRow"
        private const val KEY_CLIENT_ID = "clientId"
        private const val KEY_TOKEN = "plexToken"
        private const val KEY_SERVER_URL = "serverUrl"
        private const val KEY_SERVER_NAME = "serverName"
        private const val KEY_SERVER_ID = "serverId"
        private const val KEY_SERVER_TOKEN = "serverToken"
        private const val KEY_ROW = "rowOrder"
        private const val KEY_KNOWN = "knownPackages"
        private const val KEY_CW_SOURCE = "cwSource"
        private const val KEY_CW_SOURCES = "cwSources"
        private const val KEY_BUTTONS = "buttonApps"
        private const val KEY_BUTTONS_GUIDE = "buttonAppsGuide" // saved since the guide could be assigned
        private const val KEY_FOLLOWED = "followedSeries"
        private const val KEY_EPISODES = "newEpisodes"
        private const val KEY_EPISODES_UNTIL = "newEpisodesUntil"
        private const val KEY_EPISODES_SEEN = "newEpisodesSeen"
        private const val KEY_SERIES_PAGES = "seriesPages"
        private const val KEY_PLAYBACK = "seriesPlayback"
    }
}
