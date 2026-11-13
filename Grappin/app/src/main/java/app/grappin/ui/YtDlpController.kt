package app.grappin.ui

import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.engine.media.DiagnosticInfo
import app.grappin.engine.media.Diagnostics
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.UpdateState
import app.grappin.engine.media.YtDlpState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The yt-dlp engine: update with feedback, the one-time initialisation failure message and the diagnostic report of a failed media download. */
internal class YtDlpController(private val env: UiEnv) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    // ---- yt-dlp
    fun updateYtDlp() = c.ytdlp.updateNow()

    /** "Update now" from a failed row: starts the update and reports its outcome in a message. */
    fun updateEngineWithFeedback() {
        if (c.ytdlp.update.value == UpdateState.Running) return
        messages.tryEmit(str(R.string.ytdlp_updating))
        c.ytdlp.updateNow()
        scope.launch {
            val msg = when (val u = c.ytdlp.update.first { it !is UpdateState.Running }) {
                is UpdateState.Done -> if (u.changed) str(R.string.ytdlp_updated, u.version ?: "?") else str(R.string.ytdlp_up_to_date)
                is UpdateState.Error -> str(R.string.ytdlp_update_failed, u.message)
                else -> return@launch
            }
            messages.tryEmit(msg)
        }
    }

    /** Copies the diagnostic report of a (failed) media download to the clipboard. */
    fun copyDiagnostic(d: DownloadEntity) {
        scope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val opts = MediaOptionsCodec.fromJson(d.ytdlpOptions)
                val info = DiagnosticInfo(
                    appVersion = app.grappin.BuildConfig.VERSION_NAME,
                    engineVersion = (c.ytdlp.state.value as? YtDlpState.Ready)?.version,
                    androidVersion = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
                    host = Diagnostics.hostOf(d.url),
                    format = Diagnostics.format(opts.preset, opts.customFormat),
                    error = d.error,
                )
                Diagnostics.report(info, c.engine.diagnostics.read(d.id))
            }
            val cm = application.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Grappin diagnostic", text))
            messages.tryEmit(str(R.string.diag_copied))
        }
    }

    init {
        // Surface an initialisation failure of yt-dlp once, as a message.
        scope.launch {
            val st = c.ytdlp.state.first { it !is YtDlpState.Initializing }
            if (st is YtDlpState.Failed) messages.tryEmit(str(R.string.ytdlp_init_failed, st.message))
        }
    }
}
