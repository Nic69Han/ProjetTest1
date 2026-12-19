package app.grappin.analytics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.ui.GCard
import app.grappin.ui.grappin

/** The consent question as a small card (not a dialog: the app stays usable). Shown only while the person has not answered. */
@Composable
fun ConsentCard(onYes: () -> Unit, onNo: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    GCard(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.an_card_title), color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.an_card_text), color = g.muted, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                TextButton(onClick = onNo, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.an_no), color = g.muted) }
                Button(
                    onClick = onYes, modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = g.accent, contentColor = g.onAccent),
                ) { Text(stringResource(R.string.an_yes), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/** True when the card should be offered: a key is built in and the question has not been answered. */
@Composable
fun rememberConsentPending(): Boolean {
    val c by Analytics.consent.collectAsStateWithLifecycle()
    return Analytics.available && c == Consent.UNDECIDED
}

/** The answer as a boolean for the Settings switch. */
@Composable
fun rememberConsentGranted(): Boolean {
    val c by Analytics.consent.collectAsStateWithLifecycle()
    return c == Consent.GRANTED
}
