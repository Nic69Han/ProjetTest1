package app.grappin.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.phone.FolderStat
import app.grappin.phone.PhoneKind
import app.grappin.phone.PhoneScanResult
import app.grappin.phone.PhoneSources
import app.grappin.player.MediaAccess
import app.grappin.ui.GCard
import app.grappin.ui.LibGlyphs
import app.grappin.ui.MainViewModel
import app.grappin.ui.grappin

/** Settings > Library > Sources: which media of the whole phone join the library. Permissions are asked here, when a source is switched on. */
@Composable
fun SourcesPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val result by vm.phoneResult.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    // The permission check is re-read after every answer: a grant (or a partial photo grant) changes what the scan can read.
    var access by remember { mutableStateOf(MediaAccess.current(ctx)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        access = MediaAccess.current(ctx)
        denied = PhoneKind.entries.any { s.phoneSources.enabled(it) && !access.allows(it) }
        vm.refreshLibrary()
    }
    // Back from the app's system settings (or any other screen): the person may have granted or withdrawn a permission there.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        val now = MediaAccess.current(ctx)
        if (now != access) { access = now; if (PhoneKind.entries.none { s.phoneSources.enabled(it) && !now.allows(it) }) denied = false; vm.refreshLibrary() }
    }
    fun ask(kinds: Collection<PhoneKind>) {
        val perms = MediaAccess.permissionsFor(Build.VERSION.SDK_INT, kinds)
        if (perms.isNotEmpty()) launcher.launch(perms)
    }
    val missing = PhoneKind.entries.filter { s.phoneSources.enabled(it) && !access.allows(it) }
    SourcesContent(
        sources = s.phoneSources, result = result, missing = missing, denied = denied,
        photosPartial = s.phoneSources.photos && access.images && PartialPhotos.current(ctx),
        onToggle = { kind, on ->
            vm.updateSettings { st ->
                st.copy(phoneSources = when (kind) {
                    PhoneKind.AUDIO -> st.phoneSources.copy(music = on)
                    PhoneKind.VIDEO -> st.phoneSources.copy(videos = on)
                    PhoneKind.IMAGE -> st.phoneSources.copy(photos = on)
                })
            }
            if (on && !access.allows(kind)) ask(listOf(kind))
        },
        onFolder = { key, included -> vm.updateSettings { st -> st.copy(phoneSources = st.phoneSources.withFolder(key, included)) } },
        onAllow = { ask(missing) },
        onAppSettings = { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        onAdvanced = { vm.openSettings(SettingsPage.SOURCES_ADVANCED) },
        onBack = onBack,
        onRestoreHidden = { vm.updateSettings { st -> st.copy(phoneSources = st.phoneSources.withoutHidden()) } },
    )
}

/** Android 14's "selected photos only" grant: the photos permission is partial. */
object PartialPhotos {
    fun current(ctx: android.content.Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ctx.checkSelfPermission(MediaAccess.VISUAL_USER_SELECTED) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) != android.content.pm.PackageManager.PERMISSION_GRANTED
}

/** The Sources page drawn from plain data (the screenshot tests draw it too). */
@Composable
fun SourcesContent(
    sources: PhoneSources, result: PhoneScanResult, missing: List<PhoneKind>, denied: Boolean, photosPartial: Boolean,
    onToggle: (PhoneKind, Boolean) -> Unit, onFolder: (String, Boolean) -> Unit, onAllow: () -> Unit, onAppSettings: () -> Unit, onAdvanced: () -> Unit, onBack: () -> Unit,
    onRestoreHidden: () -> Unit = {},
) {
    val g = grappin
    val crumb = stringResource(R.string.tab_settings) + " › " + stringResource(R.string.tab_library)
    androidx.compose.runtime.CompositionLocalProvider(LocalSources provides sources) {
    SettingsPageScaffold(stringResource(R.string.sources_title), onBack, subtitle = crumb) {
        Text(stringResource(R.string.sources_intro), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 4.dp))
        if (missing.isNotEmpty()) NeedAccessCard(denied, onAllow, onAppSettings)
        SettingsGroup {
            row { SourceRow(PhoneKind.AUDIO, sources.music, onToggle, SettingId.SOURCES_MUSIC) }
            row { SourceRow(PhoneKind.VIDEO, sources.videos, onToggle, SettingId.SOURCES_VIDEOS) }
            row { SourceRow(PhoneKind.IMAGE, sources.photos, onToggle, SettingId.SOURCES_PHOTOS) }
        }
        if (photosPartial) NoteCard(stringResource(R.string.sources_photos_partial))
        SettingsGroup(header = stringResource(R.string.sources_folders), footer = if (result.folders.isEmpty()) null else stringResource(R.string.sources_folders_hint)) {
            if (result.folders.isEmpty()) row { NoteRow(stringResource(R.string.sources_folders_empty)) }
            else for (f in result.folders) row { FolderRow(f, onFolder) }
        }
        // The files the person took out of Grappin one by one ("Retirer de Grappin seulement"): they are still on the phone, and one tap puts them back.
        if (sources.hidden.isNotEmpty()) SettingsGroup(header = pluralStringResource(R.plurals.sources_hidden_title, sources.hidden.size, sources.hidden.size), footer = stringResource(R.string.sources_hidden_hint)) {
            row {
                Text(
                    stringResource(R.string.sources_hidden_restore), color = g.accentText(), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onRestoreHidden).padding(horizontal = 14.dp, vertical = 14.dp),
                )
            }
        }
        Text(
            stringResource(R.string.sources_advanced_link), color = g.accentText(), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onAdvanced).padding(horizontal = 4.dp, vertical = 12.dp),
        )
    }
    }
}

@Composable
private fun app.grappin.ui.GrappinColors.accentText(): Color = if (dark) amber else accent

@Composable
private fun NoteCard(text: String) {
    val g = grappin
    GCard(Modifier.fillMaxWidth()) { Text(text, color = g.muted, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(14.dp)) }
}

@Composable
private fun NeedAccessCard(denied: Boolean, onAllow: () -> Unit, onAppSettings: () -> Unit) {
    val g = grappin
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sources_need_access), color = g.ink, fontSize = 14.sp, lineHeight = 19.sp)
            if (denied) Text(stringResource(R.string.sources_denied), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onAllow, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sources_allow), color = g.accentText(), fontWeight = FontWeight.ExtraBold) }
                if (denied) TextButton(onClick = onAppSettings, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sources_open_settings), color = g.muted) }
            }
        }
    }
}

private val MusicTint = Color(0xFFFFB547)
private val VideoTint = Color(0xFFA9B8F2)
private val PhotoTint = Color(0xFF6FD99A)

/** Icon tile, title, one line that says the filter, switch: one row per kind of media. */
@Composable
private fun SourceRow(kind: PhoneKind, on: Boolean, onToggle: (PhoneKind, Boolean) -> Unit, id: String) {
    val g = grappin
    val (glyph, tint, title) = when (kind) {
        PhoneKind.AUDIO -> Triple(LibGlyphs.Music, MusicTint, stringResource(R.string.lib_type_music))
        PhoneKind.VIDEO -> Triple(LibGlyphs.Video, VideoTint, stringResource(R.string.lib_type_videos))
        PhoneKind.IMAGE -> Triple(LibGlyphs.Photo, PhotoTint, stringResource(R.string.lib_type_photos))
    }
    val line = SourcesText.filterLine(kind, LocalSources.current)
    Row(
        Modifier.fillMaxWidth().settingTarget(id).heightIn(min = 64.dp).toggleable(value = on, role = Role.Switch, onValueChange = { onToggle(kind, it) }).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { GlyphIcon(glyph, tint, 18.dp) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
            Text(line, color = g.muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(checked = on, onCheckedChange = null, colors = settingsSwitchColors())
    }
}

/** The sources the page draws, so a row can say its own thresholds (composition local: the rows stay free of long parameter lists). */
private val LocalSources = androidx.compose.runtime.compositionLocalOf { PhoneSources() }

/** A folder of the phone: its counts, or "exclu". The whole row switches it. */
@Composable
private fun FolderRow(f: FolderStat, onFolder: (String, Boolean) -> Unit) {
    val g = grappin
    val state = stringResource(if (f.included) R.string.sources_state_included else R.string.sources_state_excluded)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = f.included, role = Role.Switch, onValueChange = { onFolder(f.key, it) })
            .semantics { stateDescription = state }.padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(Glyphs.Folder, g.muted, 18.dp)
        Text(f.key.ifEmpty { "/" }, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        if (f.included) Text(SourcesText.counts(f), color = g.muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.widthIn(max = 180.dp))
        else Text(stringResource(R.string.sources_excluded), color = g.error, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Texts of the page built from the settings and the counts. */
object SourcesText {
    @Composable
    fun duration(seconds: Int): String = if (seconds <= 0) stringResource(R.string.sources_no_limit) else stringResource(R.string.sources_unit_sec, seconds)

    @Composable
    fun size(kb: Int): String = when {
        kb <= 0 -> stringResource(R.string.sources_no_limit)
        kb >= 1000 && kb % 1000 == 0 -> stringResource(R.string.sources_unit_mb, kb / 1000)
        else -> stringResource(R.string.sources_unit_kb, kb)
    }

    @Composable
    fun pixels(px: Int): String = if (px <= 0) stringResource(R.string.sources_no_limit) else stringResource(R.string.sources_unit_px, px)

    /** "≥ 60 s and 500 KB · no ringtones or voice notes" and its two siblings. */
    @Composable
    fun filterLine(kind: PhoneKind, s: PhoneSources): String = when (kind) {
        PhoneKind.AUDIO -> stringResource(R.string.sources_music_line, stringResource(R.string.sources_unit_sec, s.minMusicSeconds), size(s.minMusicKb))
        PhoneKind.VIDEO -> stringResource(if (s.screenRecordings) R.string.sources_video_line_on else R.string.sources_video_line_off, stringResource(R.string.sources_unit_sec, s.minVideoSeconds))
        PhoneKind.IMAGE -> stringResource(if (s.screenshots) R.string.sources_photo_line_on else R.string.sources_photo_line_off, s.minPhotoPx)
    }

    /** "1 240 tracks · 86 videos" for one folder. */
    @Composable
    fun counts(f: FolderStat): String = listOfNotNull(
        f.music.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.lib_tracks, it, it) },
        f.videos.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.lib_videos_count, it, it) },
        f.photos.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.photos_count, it, it) },
    ).joinToString(" · ")
}

/** Sources > Advanced: the thresholds and the two options. */
@Composable
fun SourcesAdvancedPage(vm: MainViewModel, onBack: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val p = s.phoneSources
    var sheet by remember { mutableStateOf<String?>(null) }
    fun set(f: (PhoneSources) -> PhoneSources) = vm.updateSettings { it.copy(phoneSources = f(it.phoneSources)) }
    SettingsPageScaffold(stringResource(R.string.st_advanced), onBack, backText = stringResource(R.string.sources_title), subtitle = stringResource(R.string.sources_title)) {
        SettingsGroup(header = stringResource(R.string.lib_type_music)) {
            row { ValueRow(stringResource(R.string.sources_min_music_len), SourcesText.duration(p.minMusicSeconds), { sheet = SettingId.SOURCES_MIN_MUSIC_LEN }, id = SettingId.SOURCES_MIN_MUSIC_LEN) }
            row { ValueRow(stringResource(R.string.sources_min_music_size), SourcesText.size(p.minMusicKb), { sheet = SettingId.SOURCES_MIN_MUSIC_SIZE }, id = SettingId.SOURCES_MIN_MUSIC_SIZE) }
        }
        SettingsGroup(header = stringResource(R.string.lib_type_videos)) {
            row { ValueRow(stringResource(R.string.sources_min_video_len), SourcesText.duration(p.minVideoSeconds), { sheet = SettingId.SOURCES_MIN_VIDEO_LEN }, id = SettingId.SOURCES_MIN_VIDEO_LEN) }
            row { SwitchRow(stringResource(R.string.sources_screen_rec), p.screenRecordings, { c -> set { it.copy(screenRecordings = c) } }, id = SettingId.SOURCES_SCREEN_REC) }
        }
        SettingsGroup(header = stringResource(R.string.lib_type_photos), footer = stringResource(R.string.sources_advanced_footer)) {
            row { ValueRow(stringResource(R.string.sources_min_photo_size), SourcesText.size(p.minPhotoKb), { sheet = SettingId.SOURCES_MIN_PHOTO_SIZE }, id = SettingId.SOURCES_MIN_PHOTO_SIZE) }
            row { ValueRow(stringResource(R.string.sources_min_photo_px), SourcesText.pixels(p.minPhotoPx), { sheet = SettingId.SOURCES_MIN_PHOTO_PX }, id = SettingId.SOURCES_MIN_PHOTO_PX) }
            row { SwitchRow(stringResource(R.string.sources_screenshots), p.screenshots, { c -> set { it.copy(screenshots = c) } }, id = SettingId.SOURCES_SCREENSHOTS) }
        }
        ResetSectionButton({ vm.updateSettings(SettingsReset::sourcesFilters) })
    }
    when (sheet) {
        SettingId.SOURCES_MIN_MUSIC_LEN -> choices(stringResource(R.string.sources_min_music_len), PhoneSources.MUSIC_SECONDS, p.minMusicSeconds, { SourcesText.duration(it) }, { v -> set { it.copy(minMusicSeconds = v) } }) { sheet = null }
        SettingId.SOURCES_MIN_MUSIC_SIZE -> choices(stringResource(R.string.sources_min_music_size), PhoneSources.MUSIC_KB, p.minMusicKb, { SourcesText.size(it) }, { v -> set { it.copy(minMusicKb = v) } }) { sheet = null }
        SettingId.SOURCES_MIN_VIDEO_LEN -> choices(stringResource(R.string.sources_min_video_len), PhoneSources.VIDEO_SECONDS, p.minVideoSeconds, { SourcesText.duration(it) }, { v -> set { it.copy(minVideoSeconds = v) } }) { sheet = null }
        SettingId.SOURCES_MIN_PHOTO_SIZE -> choices(stringResource(R.string.sources_min_photo_size), PhoneSources.PHOTO_KB, p.minPhotoKb, { SourcesText.size(it) }, { v -> set { it.copy(minPhotoKb = v) } }) { sheet = null }
        SettingId.SOURCES_MIN_PHOTO_PX -> choices(stringResource(R.string.sources_min_photo_px), PhoneSources.PHOTO_PX, p.minPhotoPx, { SourcesText.pixels(it) }, { v -> set { it.copy(minPhotoPx = v) } }) { sheet = null }
    }
}

@Composable
private fun choices(title: String, values: List<Int>, current: Int, label: @Composable (Int) -> String, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    // A stored value that is not one of the presets (an older file) is listed too, so the sheet always shows what is applied.
    val all = if (current in values) values else (values + current).sorted()
    val labels = all.map { label(it) }
    ChoiceSheet(title, all.mapIndexed { i, v -> ChoiceOption(labels[i], v == current) { onPick(v); onDismiss() } }, onDismiss = onDismiss)
}
