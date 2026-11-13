package app.grappin.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties

/**
 * Grappin's AlertDialog: the Material 3 one, except that the body scrolls when it does not fit (small screen, font scale up to
 * 200%, landscape, keyboard open on a text field), so the buttons always stay reachable. Do not put a scrolling container
 * (verticalScroll, LazyColumn) inside [text]: it already scrolls.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismissRequest, confirmButton = confirmButton, modifier = modifier, dismissButton = dismissButton,
        icon = icon, title = title,
        text = text?.let { body -> { Box(Modifier.verticalScroll(rememberScrollState())) { body() } } },
        properties = properties,
    )
}
