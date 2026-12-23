package com.nsheremet.circa.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.nsheremet.circa.Prefs.markNames
import com.nsheremet.circa.ui.MethodServer
import com.nsheremet.circa.ui.stored
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE) // the store's upsert is too new for the legacy one
@Config(sdk = [34])
class MarkWidgetTest {
    @Test fun aSecondTapWhileTheFirstIsOnItsWayMarksNothing() = MethodServer { _, _ -> Thread.sleep(2_500); "{}" }.use {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        WorkManager.initialize(ctx, Configuration.Builder().build()) // Glance draws through it
        ctx.markNames = listOf("Headache", "", "")
        shadowOf(AppWidgetManager.getInstance(ctx)).addBoundWidget(1, AppWidgetProviderInfo().apply { provider = ComponentName(ctx, MarkWidgetReceiver::class.java) })
        val id = GlanceAppWidgetManager(ctx).getGlanceIdBy(1)
        runBlocking(Dispatchers.Default) {
            repeat(2) { launch { runCatching { MarkAction().onAction(ctx, id, actionParametersOf()) } }; delay(1_200) } // another second, so another mark
        }
        assertEquals(1, stored("mark_1").size)
    }
}
