package com.nsheremet.circa

import android.Manifest
import android.app.UiModeManager
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.nsheremet.circa.Prefs.askedBattery
import com.nsheremet.circa.Prefs.ownColors
import com.nsheremet.circa.Prefs.pureBlack
import com.nsheremet.circa.Prefs.themeMode
import com.nsheremet.circa.ui.App
import com.nsheremet.circa.ui.chooseScheme
import com.nsheremet.circa.ui.isDark

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        if (hasPermissions()) {
            SyncWorker.schedule(this)
            askBatteryOnce()
        } else {
            Toast.makeText(this, "Bluetooth permissions required", Toast.LENGTH_LONG).show()
        }
    }

    /** Notification deep link: extras `open` (journal | trends) and `date` (yyyy-MM-dd). Cleared once handled. */
    private var link by mutableStateOf<Pair<String, String?>?>(null)

    private fun readLink(i: Intent) {
        i.getStringExtra("open")?.let { link = it to i.getStringExtra("date") }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readLink(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) readLink(intent) // not again when Android makes the activity anew
        setContent {
            // The clock and battery follow the app's theme, which may differ from the system's.
            val dark = isDark(isSystemInDarkTheme(), themeMode)
            // The window behind the page: the page's colour from the first frame on.
            val page = chooseScheme(isSystemInDarkTheme(), themeMode, ownColors, pureBlack) { if (it) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this) }.surface.toArgb()
            SideEffect { window.setBackgroundDrawable(ColorDrawable(page)) }
            // The system remembers this for the start window of the next start; auto is the system's own theme. uiMode is in configChanges, so no page is lost.
            LaunchedEffect(themeMode) {
                getSystemService(UiModeManager::class.java).setApplicationNightMode(
                    when (themeMode) { "light" -> UiModeManager.MODE_NIGHT_NO; "dark" -> UiModeManager.MODE_NIGHT_YES; else -> UiModeManager.MODE_NIGHT_AUTO },
                )
            }
            LaunchedEffect(dark) { SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }.let { enableEdgeToEdge(it, it) } }
            App(::hasPermissions, ::requestPermissions, link) { link = null }
        }

        if (hasPermissions()) SyncWorker.schedule(this)
        if (!hasPermissions() || !hasNotifications()) requestPermissions() else askBatteryOnce()
    }

    // Without this exemption Doze stretches the 5-minute ring read + push to much longer gaps.
    private fun askBatteryOnce() {
        if (askedBattery || isIgnoringBatteryOptimizations(this)) return
        askedBattery = true
        requestBatteryExemption(this)
    }

    companion object {
        fun isIgnoringBatteryOptimizations(ctx: android.content.Context): Boolean =
            (ctx.getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)

        @android.annotation.SuppressLint("BatteryLife")
        fun requestBatteryExemption(ctx: android.content.Context) {
            ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
        }
    }

    private val blePermissions = listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)

    private fun hasPermissions(): Boolean =
        blePermissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun hasNotifications(): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun requestPermissions() {
        permissionLauncher.launch(
            (blePermissions + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()).toTypedArray()
        )
    }
}
