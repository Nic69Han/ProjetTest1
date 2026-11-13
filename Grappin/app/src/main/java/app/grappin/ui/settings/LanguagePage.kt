package app.grappin.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.i18n.AppLanguage
import app.grappin.i18n.AppLocale
import app.grappin.ui.grappin

/**
 * Settings › General › Language: "System language" then each language written in its own language with its flag.
 * Picking one applies it at once (the platform recreates the activity) and keeps it across restarts.
 */
@Composable
fun LanguagePage(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var selected by remember { mutableStateOf(AppLocale.current(ctx)) }
    SettingsPageScaffold(stringResource(R.string.settings_language), onBack) {
        SettingsGroup(id = SettingId.LANGUAGE, footer = stringResource(R.string.st_language_footer)) {
            AppLanguage.options.forEach { lang ->
                row {
                    LanguageRow(lang, lang == selected) {
                        selected = lang
                        AppLocale.apply(ctx, lang)
                    }
                }
            }
        }
    }
}

/** 48dp row: flag, name in its own language (or the translated "System language"), check mark on the active one. */
@Composable
private fun LanguageRow(lang: AppLanguage, active: Boolean, onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = active, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(lang.flag, fontSize = 22.sp, modifier = Modifier.width(36.dp))
        Text(lang.endonym.ifEmpty { stringResource(R.string.lang_system) }, color = g.ink, fontSize = 16.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        if (active) Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent)
    }
}
