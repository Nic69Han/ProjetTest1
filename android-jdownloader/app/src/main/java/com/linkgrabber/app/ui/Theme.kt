package com.linkgrabber.app.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Light = lightColorScheme(
    primary = Color(0xFF0B6BCB), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E4FF), onPrimaryContainer = Color(0xFF001C3A),
    secondary = Color(0xFF545F71), tertiary = Color(0xFF00796B),
    background = Color(0xFFF8F9FF), surface = Color(0xFFF8F9FF),
)
private val Dark = darkColorScheme(
    primary = Color(0xFFA5C8FF), onPrimary = Color(0xFF00315F),
    primaryContainer = Color(0xFF00478A), onPrimaryContainer = Color(0xFFD3E4FF),
    secondary = Color(0xFFBCC7DB), tertiary = Color(0xFF4DB6AC),
    background = Color(0xFF111418), surface = Color(0xFF111418),
)

@Composable
fun LinkGrabberTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
