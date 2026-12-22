package com.nsheremet.circa.widget

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.color.ColorProvider
import androidx.glance.color.colorProviders
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.ui.CircaDark
import com.nsheremet.circa.ui.CircaLight

private fun own(role: (ColorScheme) -> Color) = ColorProvider(day = role(CircaLight), night = role(CircaDark))

private val Own = colorProviders(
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

/** The wallpaper's colours, or Circa's own when Settings says so; dark follows the system, as the home screen does. */
@Composable
internal fun WidgetTheme(content: @Composable () -> Unit) = GlanceTheme(if (LocalContext.current.ownColors) Own else GlanceTheme.colors, content)
