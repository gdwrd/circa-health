package com.nsheremet.circa.widget

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.color.ColorProvider
import androidx.glance.color.ColorProviders
import androidx.glance.color.colorProviders
import androidx.glance.currentState
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.themeMode
import com.nsheremet.circa.ui.CircaDark
import com.nsheremet.circa.ui.CircaLight

private fun providers(day: ColorScheme, night: ColorScheme): ColorProviders {
    fun own(role: (ColorScheme) -> Color) = ColorProvider(day = role(day), night = role(night))
    return colorProviders(
        primary = own { it.primary }, onPrimary = own { it.onPrimary }, primaryContainer = own { it.primaryContainer },
        onPrimaryContainer = own { it.onPrimaryContainer }, secondary = own { it.secondary }, onSecondary = own { it.onSecondary },
        secondaryContainer = own { it.secondaryContainer }, onSecondaryContainer = own { it.onSecondaryContainer }, tertiary = own { it.tertiary },
        onTertiary = own { it.onTertiary }, tertiaryContainer = own { it.tertiaryContainer }, onTertiaryContainer = own { it.onTertiaryContainer },
        error = own { it.error }, errorContainer = own { it.errorContainer }, onError = own { it.onError },
        onErrorContainer = own { it.onErrorContainer }, background = own { it.background }, onBackground = own { it.onBackground },
        surface = own { it.surface }, onSurface = own { it.onSurface }, surfaceVariant = own { it.surfaceVariant },
        onSurfaceVariant = own { it.onSurfaceVariant }, outline = own { it.outline }, inverseOnSurface = own { it.inverseOnSurface },
        inverseSurface = own { it.inverseSurface }, inversePrimary = own { it.inversePrimary },
        widgetBackground = own { it.surfaceContainer },
    )
}

/** The wallpaper's colours, or Circa's own when Settings says so; light or dark as the app's own theme setting says, which by default follows the system. */
@Composable
internal fun WidgetTheme(content: @Composable () -> Unit) {
    currentState(STAMP) // read only so that [recolourWidgets] draws a live widget again
    val ctx = LocalContext.current
    val mode = ctx.themeMode
    GlanceTheme(
        if (!ctx.ownColors && mode == "system") GlanceTheme.colors else {
            val light = if (ctx.ownColors) CircaLight else dynamicLightColorScheme(ctx)
            val dark = if (ctx.ownColors) CircaDark else dynamicDarkColorScheme(ctx)
            providers(if (mode == "dark") dark else light, if (mode == "light") light else dark)
        },
        content,
    )
}

/** Changes with every redraw: a live Glance session composes again, and reads Prefs again, only when its own state changes. */
internal val STAMP = longPreferencesKey("stamp")

/** Draws every widget again from what Prefs hold now: the day's snapshot, the names to mark, the theme. */
suspend fun recolourWidgets(context: Context) = listOf(RingWidget(), MarkWidget()).forEach { w ->
    GlanceAppWidgetManager(context).getGlanceIds(w.javaClass).forEach { id ->
        updateAppWidgetState(context, id) { it[STAMP] = System.nanoTime() }
        w.update(context, id)
    }
}
