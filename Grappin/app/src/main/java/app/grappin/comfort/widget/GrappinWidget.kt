package app.grappin.comfort.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.comfort.ComfortActions
import app.grappin.comfort.ComfortCoordinator
import app.grappin.comfort.WidgetFeed
import app.grappin.comfort.TileKind
import app.grappin.comfort.WidgetButton
import app.grappin.comfort.WidgetLogic
import app.grappin.comfort.WidgetModel
import app.grappin.i18n.AppLocale

/**
 * Small home screen widget: how many downloads are active, the total speed, what is left to download and a Pause / Resume button;
 * a tap anywhere else opens the app. What it shows is computed by the pure [WidgetLogic]; redraws are throttled by the
 * ComfortCoordinator ([app.grappin.comfort.WidgetThrottle]): at most every few seconds while downloading, at once on a state change,
 * never while idle.
 */
class GrappinWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        // Cold process: the feed is still empty, so the first picture is read from the database. After that the composition follows the
        // feed (published, throttled, by the ComfortCoordinator), so a Glance session that is still running redraws by itself.
        val seed = WidgetLogic.model(ComfortActions.snapshot(context))
        provideContent {
            val model by WidgetFeed.displayed.collectAsState()
            WidgetContent(model ?: seed)
        }
    }
}

class GrappinWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GrappinWidget()
}

/** The Pause / Resume button: same decision as the quick settings tile. */
class ToggleAllAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.WIDGET)
        val toggle = ComfortActions.toggleAll(context)
        // The button flips right away (the feed is read by the composition); the real state replaces it a moment later.
        ComfortCoordinator.showToggleResult(toggle)
    }
}

private val Navy = Color(0xFF1D2B6B)
private val Amber = Color(0xFFFFB547)
private val OnAmber = Color(0xFF3A2600)

@Composable
private fun WidgetContent(m: WidgetModel) {
    val ctx = androidx.glance.LocalContext.current
    // Texts follow the in-app language (the system one on Android 13+).
    val res = AppLocale.wrap(ctx).resources
    val headline = when (m.kind) {
        TileKind.ACTIVE -> res.getQuantityString(R.plurals.cf_widget_active, m.count, m.count)
        TileKind.PAUSED -> res.getQuantityString(R.plurals.cf_widget_paused, m.count, m.count)
        TileKind.WAITING -> res.getString(R.string.cf_widget_waiting)
        TileKind.IDLE -> res.getString(R.string.cf_widget_idle)
    }
    val detail = listOfNotNull(
        m.speedText.takeIf { it.isNotEmpty() },
        m.remainingText?.let { res.getString(R.string.cf_widget_remaining, it) },
    ).joinToString(" · ")
    val ink = ColorProvider(R.color.cf_widget_ink)
    val muted = ColorProvider(R.color.cf_widget_muted)

    Column(
        GlanceModifier.fillMaxSize().background(ColorProvider(R.color.cf_widget_bg)).cornerRadius(24.dp).padding(14.dp)
            .clickable(actionStartActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(app.grappin.comfort.ComfortIntents.EXTRA_SHOW_DOWNLOADS, true))),
        verticalAlignment = Alignment.Vertical.CenterVertically,
    ) {
        Text(res.getString(R.string.app_name), style = TextStyle(color = muted, fontSize = 12.sp, fontWeight = FontWeight.Bold))
        Text(headline, style = TextStyle(color = ink, fontSize = 20.sp, fontWeight = FontWeight.Bold), maxLines = 2)
        if (detail.isNotEmpty()) Text(detail, style = TextStyle(color = muted, fontSize = 13.sp), maxLines = 2)
        if (m.button != WidgetButton.NONE) {
            Spacer(GlanceModifier.height(8.dp))
            Button(
                text = res.getString(if (m.button == WidgetButton.PAUSE) R.string.cf_widget_pause else R.string.cf_widget_resume),
                onClick = actionRunCallback<ToggleAllAction>(),
                modifier = GlanceModifier.fillMaxWidth().semantics {
                    contentDescription = res.getString(if (m.button == WidgetButton.PAUSE) R.string.cf_widget_pause_cd else R.string.cf_widget_resume_cd)
                },
                colors = ButtonDefaults.buttonColors(backgroundColor = ColorProvider(Amber), contentColor = ColorProvider(OnAmber)),
            )
        }
    }
}
