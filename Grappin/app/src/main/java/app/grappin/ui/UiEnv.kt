package app.grappin.ui

import android.app.Application
import app.grappin.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * What the screen controllers ([GrabberController], [LibraryController], [SpaceController], [AccountsController], [BackupController],
 * [YtDlpController]) share with [MainViewModel]: the app container, the view model's scope, the one-shot snackbar messages and the
 * haptic cues. [MainViewModel] owns them and stays the only thing the screens talk to.
 */
internal class UiEnv(
    val app: Application,
    val c: AppContainer,
    val scope: CoroutineScope,
    val messages: MutableSharedFlow<String>,
    val haptics: MutableSharedFlow<Haptic>,
) {
    fun str(id: Int, vararg a: Any): String = app.getString(id, *a)
}
