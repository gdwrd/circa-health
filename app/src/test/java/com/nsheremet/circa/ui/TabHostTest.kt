package com.nsheremet.circa.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import com.nsheremet.circa.Prefs.vmUrl
import com.nsheremet.circa.SampleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** What a tab keeps while another one or a page is on the screen, and where Back and the links lead. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class TabHostTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var tab by mutableStateOf<TabItem?>(TabItem.Today)
    private var fresh by mutableIntStateOf(0)
    private val shown = mutableMapOf<TabItem, () -> Boolean>()
    private val built = mutableListOf<TabItem>()
    private val composed = mutableListOf<TabItem>()

    /** Each page is a long list; Today has a card that Back closes. */
    private fun host() = rule.setContent {
        AppTheme(dark = false) {
            TabHost(tab, fresh, { tab = TabItem.Today }) { Page(it) }
        }
    }

    @Composable private fun Page(t: TabItem) {
        val on = LocalTabShown.current
        remember { built += t }
        SideEffect { shown[t] = on; composed += t }
        var open by remember { mutableStateOf(t == TabItem.Today) }
        BackHandler(open && on()) { open = false }
        if (open) Text("card")
        LazyColumn(Modifier.fillMaxSize().testTag(t.route)) { items(200) { Text("${t.route} $it") } }
    }

    private fun choose(t: TabItem?) { tab = t; rule.waitForIdle() }
    private fun back() { rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle() }

    @Test fun aHiddenTabKeepsItsPlaceAndIsNotThere() {
        host()
        assertEquals(listOf(TabItem.Today), built)
        choose(TabItem.Sleep)
        rule.onNodeWithTag("sleep").performScrollToIndex(120)
        choose(TabItem.Body)
        rule.onNodeWithTag("sleep").assertDoesNotExist()
        assertFalse(shown.getValue(TabItem.Sleep)())
        assertTrue(shown.getValue(TabItem.Body)())
        choose(null) // a page of the graph
        rule.onNodeWithTag("body").assertDoesNotExist()
        assertFalse(shown.getValue(TabItem.Body)())
        choose(TabItem.Sleep)
        rule.onNodeWithText("sleep 120").assertIsDisplayed()
        assertEquals(listOf(TabItem.Today, TabItem.Sleep, TabItem.Body), built) // each once, and none that was not opened
    }

    @Test fun aPageReadsTheSettingsAgainWhenItIsNextShown() {
        host()
        choose(TabItem.Body)
        choose(TabItem.Sleep)
        choose(null)
        composed.clear()
        fresh++
        rule.waitForIdle()
        assertFalse(TabItem.Sleep in composed)
        choose(TabItem.Sleep)
        assertTrue(TabItem.Sleep in composed)
        assertFalse(TabItem.Body in composed) // still hidden
    }

    @Test fun backClosesTheCardOfTheShownTabOnly() {
        host()
        choose(TabItem.Body)
        back()
        assertEquals(TabItem.Today, tab)
        rule.onNodeWithText("card").assertIsDisplayed()
        back()
        rule.onNodeWithText("card").assertDoesNotExist()
        assertFalse(rule.activity.isFinishing)
        back()
        assertTrue(rule.activity.isFinishing)
    }

    @Test fun aLinkLeavesEveryPageOverTheTabs() {
        // Reports needs a server to lead to Settings.
        val server = TinyServer { _, path ->
            if (path.startsWith("/report?")) """{"date": "${LocalDate.now()}", "cards": [{"kind": "today", "facts": ["Slept 7 h"], "fallback": "A steady day.", "advice": []}]}""" else "{}"
        }
        rule.activity.vmUrl = server.url
        SampleStore::class.java.getDeclaredField("i").run { isAccessible = true; set(null, null) } // Robolectric closed the last test's database
        var link by mutableStateOf<Pair<String, String?>?>(null)
        rule.setContent { App({ true }, {}, link) { link = null } }
        rule.waitForIdle()
        link = "reports" to null
        val row = hasText("Turn on written reports")
        rule.waitUntil(10_000) { runCatching { rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(row) }.isSuccess } // once the cards are there
        rule.onNodeWithContentDescription("Trends").assertDoesNotExist() // no toolbar over Reports
        rule.onNode(row).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(row).fetchSemanticsNodes().isEmpty() }
        link = "sleep" to null
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Trends").assertIsDisplayed()
        rule.onNodeWithContentDescription("Sleep").assertIsSelected()
        back()
        rule.onNodeWithContentDescription("Today").assertIsSelected()
        server.close()
    }

    @Test fun onlyTheDayThatWasTodayFollowsTheClock() {
        val monday = LocalDate.of(2026, 12, 21)
        assertEquals(monday.plusDays(1), dayOnReturn(monday, monday, monday.plusDays(1)))
        assertEquals(monday.minusDays(3), dayOnReturn(monday.minusDays(3), monday, monday.plusDays(1)))
    }
}
