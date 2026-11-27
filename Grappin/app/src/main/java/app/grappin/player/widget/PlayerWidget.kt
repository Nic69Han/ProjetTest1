package app.grappin.player.widget

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.color.ColorProvider
import androidx.glance.unit.ColorProvider as FixedColorProvider
import androidx.media3.session.MediaButtonReceiver
import app.grappin.GrappinApp
import app.grappin.R
import app.grappin.i18n.AppLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Home screen player widget. Three pictures (see [PlayerWidgetKind]): the player (4x2: cover, texts, progress and five controls; 4x1:
 * cover, texts and previous / play / next), "Resume listening" with a play button, and "nothing played yet". What it shows is computed
 * by the pure [PlayerWidgetLogic] and published by [PlayerWidgetCoordinator]; the colours come from the cover ([PlayerWidgetColors]).
 *
 * Play is a media button sent to Media3's [MediaButtonReceiver]: it starts [app.grappin.player.PlaybackService] as a foreground service
 * when needed (allowed from a widget tap) and the session resumes the last media if nothing is loaded. Pause, next and previous only
 * make sense with a loaded player and go to it directly ([PlayerWidgetTransportAction]); the receiver drops those keys on Android 8+.
 */
class PlayerWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(COMPACT, TIGHT, ROOMY))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Cold process: nothing was published yet, so the first picture is read from the saved positions.
        val seed = PlayerWidgetCoordinator.seedFrame()
        provideContent {
            val frame by PlayerWidgetFeed.frame.collectAsState()
            PlayerWidgetContent(frame ?: seed)
        }
    }

    companion object {
        /** 4x1 and smaller. */
        val COMPACT = DpSize(180.dp, 40.dp)
        /** 4x2 on a launcher whose cells are short (about 110 dp): no "GRAPPIN" line, smaller cover. */
        val TIGHT = DpSize(180.dp, 112.dp)
        /** 4x2 with room (about 150 dp). */
        val ROOMY = DpSize(180.dp, 148.dp)
    }
}

class PlayerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PlayerWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        PlayerWidgetCoordinator.widgetsChanged(true)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        PlayerWidgetCoordinator.widgetsChanged(false)
    }
}

/** The heart: favourite on / off for the media shown. */
class PlayerWidgetFavoriteAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        PlayerWidgetCoordinator.toggleFavorite()
    }
}

/**
 * Pause / next / previous while a media is loaded: straight to the service's player (same process). Media3's MediaButtonReceiver
 * cannot carry them: on Android 8+ it drops every key but play (it must be able to start the service in the foreground).
 */
class PlayerWidgetTransportAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val command = parameters[COMMAND] ?: return
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.WIDGET)
        withContext(Dispatchers.Main) { PlayerWidgetCoordinator.transport(command) }
    }

    companion object {
        val COMMAND = ActionParameters.Key<String>("app.grappin.player.widget.TRANSPORT")
        const val PAUSE = "pause"
        const val NEXT = "next"
        const val PREVIOUS = "previous"
    }
}

/** Shuffle: the app's own shuffle (the same as in the full player), through the controller. */
class PlayerWidgetShuffleAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val container = (context.applicationContext as GrappinApp).container
        withContext(Dispatchers.Main) { container.player.toggleShuffleFromWidget() }
    }
}

// ---------------------------------------------------------------- actions

/**
 * A media button for Media3's receiver: only KEYCODE_MEDIA_PLAY goes this way (the receiver ignores the other keys on Android 8+, and
 * PLAY, unlike PLAY_PAUSE, has no double-tap handling). It starts the service when needed and resumes the last media if nothing is
 * loaded. The address makes each key a different PendingIntent (extras alone would not).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun mediaKey(context: Context, keyCode: Int): Action {
    val intent = Intent(Intent.ACTION_MEDIA_BUTTON)
        .setComponent(ComponentName(context, MediaButtonReceiver::class.java))
        .setData(Uri.parse("grappin://widget/media/$keyCode"))
        .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
    return actionSendBroadcast(intent)
}

private fun transport(command: String): Action =
    actionRunCallback<PlayerWidgetTransportAction>(actionParametersOf(PlayerWidgetTransportAction.COMMAND to command))

/** Play / pause by what the widget shows: PLAY through Media3's receiver (can start the service), PAUSE straight to the player. */
private fun playPause(context: Context, playing: Boolean): Action =
    if (playing) transport(PlayerWidgetTransportAction.PAUSE) else mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY)

private fun openApp(context: Context, what: String): Action = actionStartActivity(
    PlayerWidgetIntents.open(context, what).setData(Uri.parse("grappin://widget/open/$what")),
)

// ---------------------------------------------------------------- colours

/** The palette of the day and of the night; the host picks one by itself when the theme changes (Android 12+). */
private class Pal(private val day: PlayerWidgetColors.Palette, private val night: PlayerWidgetColors.Palette) {
    fun of(pick: (PlayerWidgetColors.Palette) -> Int): androidx.glance.unit.ColorProvider = ColorProvider(day = Color(pick(day)), night = Color(pick(night)))
    val background get() = of { it.background }
    val ink get() = of { it.ink }
    val muted get() = of { it.muted }
    val accent get() = of { it.accent }
    val heart get() = of { it.heart }
    val track get() = of { it.track }
    val onAmber: androidx.glance.unit.ColorProvider = FixedColorProvider(Color(PlayerWidgetColors.ON_AMBER))
}

// ---------------------------------------------------------------- drawing

@Composable
private fun PlayerWidgetContent(frame: PlayerWidgetFrame) {
    val context = LocalContext.current
    // Texts follow the in-app language (the system one on Android 13+).
    val res = AppLocale.wrap(context).resources
    val m = frame.model
    val tint = m.coverTint.takeIf { m.kind == PlayerWidgetKind.PLAYING }
    val pal = Pal(PlayerWidgetColors.palette(tint, dark = false), PlayerWidgetColors.palette(tint, dark = true))
    val height = LocalSize.current.height
    val body = GlanceModifier.fillMaxSize().background(pal.background).cornerRadius(26.dp)

    when (m.kind) {
        PlayerWidgetKind.PLAYING -> {
            val root = body.clickable(openApp(context, PlayerWidgetIntents.OPEN_FULL))
            if (height >= PlayerWidget.TIGHT.height) FullPlayer(root, m, frame.cover, pal, roomy = height >= PlayerWidget.ROOMY.height, res = res)
            else CompactPlayer(root, m, frame.cover, pal, res)
        }
        PlayerWidgetKind.RESUME, PlayerWidgetKind.EMPTY -> Resume(body.clickable(openApp(context, PlayerWidgetIntents.OPEN_TAB)), m, pal, res)
    }
}

@Composable
private fun FullPlayer(root: GlanceModifier, m: PlayerWidgetModel, cover: Bitmap?, pal: Pal, roomy: Boolean, res: android.content.res.Resources) {
    val context = LocalContext.current
    val coverSize = if (roomy) 60.dp else 48.dp
    val playSize = if (roomy) 46.dp else 38.dp
    val side = if (roomy) 40.dp else 34.dp
    Column(root.padding(horizontal = 12.dp, vertical = if (roomy) 8.dp else 4.dp), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
            Cover(cover, coverSize, pal)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                if (roomy) Text(res.getString(R.string.app_name).uppercase(), maxLines = 1, style = TextStyle(color = pal.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold))
                Text(m.title.ifEmpty { res.getString(R.string.app_name) }, maxLines = 1, style = TextStyle(color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
                if (m.artist.isNotEmpty()) Text(m.artist, maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 12.sp))
                m.upNext?.let { Text(res.getString(R.string.pw_up_next, it), maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 11.sp)) }
            }
            if (m.canFavorite) IconButton(
                if (m.favorite) R.drawable.ic_pw_heart else R.drawable.ic_pw_heart_outline, res.getString(if (m.favorite) R.string.fav_remove else R.string.fav_add),
                if (m.favorite) pal.heart else pal.muted, 40.dp, 40.dp, 20.dp, actionRunCallback<PlayerWidgetFavoriteAction>(),
            )
        }
        Spacer(GlanceModifier.height(if (roomy) 4.dp else 2.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
            Text(m.elapsedText, maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 10.sp, fontWeight = FontWeight.Medium))
            Spacer(GlanceModifier.width(8.dp))
            LinearProgressIndicator(progress = m.progress, modifier = GlanceModifier.defaultWeight().height(4.dp), color = pal.accent, backgroundColor = pal.track)
            Spacer(GlanceModifier.width(8.dp))
            Text(m.totalText, maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 10.sp, fontWeight = FontWeight.Medium))
        }
        Spacer(GlanceModifier.height(if (roomy) 4.dp else 2.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Vertical.CenterVertically) {
            IconButton(R.drawable.ic_pw_shuffle, res.getString(R.string.player_shuffle), if (m.shuffle) pal.accent else pal.muted, side, side, 20.dp, actionRunCallback<PlayerWidgetShuffleAction>())
            Spacer(GlanceModifier.defaultWeight())
            IconButton(R.drawable.ic_pw_prev, res.getString(R.string.player_previous), pal.ink, side + 4.dp, side, 24.dp, transport(PlayerWidgetTransportAction.PREVIOUS))
            Spacer(GlanceModifier.defaultWeight())
            PlayButton(m.playing, playSize, res, pal, playPause(context, m.playing))
            Spacer(GlanceModifier.defaultWeight())
            IconButton(R.drawable.ic_pw_next, res.getString(R.string.player_next), if (m.hasNext) pal.ink else pal.muted, side + 4.dp, side, 24.dp, transport(PlayerWidgetTransportAction.NEXT))
            Spacer(GlanceModifier.defaultWeight())
            IconButton(R.drawable.ic_pw_queue, res.getString(R.string.queue_open), pal.muted, side, side, 20.dp, openApp(context, PlayerWidgetIntents.OPEN_QUEUE))
        }
    }
}

@Composable
private fun CompactPlayer(root: GlanceModifier, m: PlayerWidgetModel, cover: Bitmap?, pal: Pal, res: android.content.res.Resources) {
    val context = LocalContext.current
    Row(root.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Cover(cover, 44.dp, pal)
        Spacer(GlanceModifier.width(8.dp))
        // The text column takes what the buttons leave, so a long title is cut with an ellipsis and never runs under them.
        Column(GlanceModifier.defaultWeight()) {
            Text(m.title.ifEmpty { res.getString(R.string.app_name) }, maxLines = 1, style = TextStyle(color = pal.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold))
            if (m.artist.isNotEmpty()) Text(m.artist, maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 12.sp))
        }
        IconButton(R.drawable.ic_pw_prev, res.getString(R.string.player_previous), pal.ink, 34.dp, 40.dp, 22.dp, transport(PlayerWidgetTransportAction.PREVIOUS))
        PlayButton(m.playing, 44.dp, res, pal, playPause(context, m.playing))
        IconButton(R.drawable.ic_pw_next, res.getString(R.string.player_next), if (m.hasNext) pal.ink else pal.muted, 34.dp, 40.dp, 22.dp, transport(PlayerWidgetTransportAction.NEXT))
    }
}

/** "Resume listening" (with the last title and where it stopped) or, with no history at all, "Grappin - Nothing played yet". */
@Composable
private fun Resume(root: GlanceModifier, m: PlayerWidgetModel, pal: Pal, res: android.content.res.Resources) {
    val context = LocalContext.current
    val resume = m.kind == PlayerWidgetKind.RESUME
    val headline = if (resume) res.getString(R.string.pw_resume_title) else res.getString(R.string.app_name)
    val detail = when {
        !resume -> res.getString(R.string.pw_empty_line)
        m.title.isEmpty() -> m.stoppedAtText.orEmpty()
        m.stoppedAtText == null -> m.title
        else -> res.getString(R.string.pw_resume_line, m.title, m.stoppedAtText)
    }
    Row(root.padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Vertical.CenterVertically) {
        Box(GlanceModifier.size(48.dp).background(ImageProvider(R.drawable.pw_tile_amber)), contentAlignment = Alignment.Center) {
            Text("G", style = TextStyle(color = pal.onAmber, fontSize = 26.sp, fontWeight = FontWeight.Bold))
        }
        Spacer(GlanceModifier.width(12.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(headline, maxLines = 1, style = TextStyle(color = pal.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold))
            if (detail.isNotEmpty()) Text(detail, maxLines = 1, style = TextStyle(color = pal.muted, fontSize = 13.sp))
        }
        if (resume) {
            // PLAY, not PLAY_PAUSE: whatever the state of the player, this only ever starts playback.
            PlayButton(
                playing = false, size = 48.dp, res = res, pal = pal, action = mediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY),
                description = res.getString(R.string.pw_cd_resume, m.title.ifEmpty { res.getString(R.string.pw_resume_title) }),
            )
        }
    }
}

@Composable
private fun Cover(bitmap: Bitmap?, size: Dp, pal: Pal) {
    if (bitmap != null) {
        Image(ImageProvider(bitmap), contentDescription = null, contentScale = ContentScale.Fit, modifier = GlanceModifier.size(size))
    } else {
        // No cover: the amber tile with the initial, like the app's icon.
        Box(GlanceModifier.size(size).background(ImageProvider(R.drawable.pw_tile_amber)), contentAlignment = Alignment.Center) {
            Text("G", style = TextStyle(color = pal.onAmber, fontSize = (size.value * 0.5f).sp, fontWeight = FontWeight.Bold))
        }
    }
}

@Composable
private fun IconButton(icon: Int, description: String, tint: androidx.glance.unit.ColorProvider, width: Dp, height: Dp, iconSize: Dp, action: Action) {
    Box(
        GlanceModifier.width(width).height(height).clickable(action).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Image(ImageProvider(icon), contentDescription = null, colorFilter = ColorFilter.tint(tint), modifier = GlanceModifier.size(iconSize))
    }
}

@Composable
private fun PlayButton(
    playing: Boolean, size: Dp, res: android.content.res.Resources, pal: Pal, action: Action,
    description: String = res.getString(if (playing) R.string.player_pause else R.string.player_play),
) {
    Box(
        GlanceModifier.size(size).background(ImageProvider(R.drawable.pw_btn_amber)).clickable(action).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(if (playing) R.drawable.ic_pw_pause else R.drawable.ic_pw_play), contentDescription = null,
            colorFilter = ColorFilter.tint(pal.onAmber), modifier = GlanceModifier.size(size * 0.5f),
        )
    }
}
