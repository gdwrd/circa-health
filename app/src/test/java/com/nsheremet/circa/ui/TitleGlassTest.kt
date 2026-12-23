package com.nsheremet.circa.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The list starts under the large title and runs under the collapsed one, and what gets the focus comes out from under it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp")
class TitleGlassTest {
    @get:Rule val rule = createComposeRule()
    private val list = LazyListState()

    private fun show(count: Int) = rule.setContent {
        AppTheme(dark = false) {
            LargeTitleScaffold("Page", subtitle = "Under it", listState = list) {
                repeat(count) { i -> item { Box(Modifier.fillMaxWidth().height(100.dp).testTag("card$i")) { BasicTextField("$i", {}, Modifier.testTag("field$i")) } } }
            }
        }
    }

    private fun top(tag: String) = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    @Test fun startsUnderTheLargeTitleAndScrollsUnderTheCollapsedOne() {
        show(12)
        assertTrue(top("card0") > rule.onNodeWithText("Under it").getUnclippedBoundsInRoot().bottom)
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.3f) }
        rule.waitForIdle()
        assertTrue(list.canScrollBackward)
        val title = rule.onNodeWithText("Under it").getUnclippedBoundsInRoot()
        assertTrue((0..11).any { i -> rule.onNodeWithTag("card$i").run { isDisplayed() && getUnclippedBoundsInRoot().let { it.top < title.bottom && it.bottom > title.top } } })
    }

    @Test fun theEndIsReachedWhileTheTitleIsLarge() {
        show(12)
        rule.runOnIdle { runBlocking { list.scrollToItem(11) } }
        rule.waitForIdle()
        // As a screen reader scrolls: without a drag, so the title stays large.
        assertTrue(rule.onNodeWithTag("card11").getUnclippedBoundsInRoot().bottom <= rule.onRoot().getUnclippedBoundsInRoot().bottom - 19.dp)
    }

    @Test fun aFocusedFieldComesOutFromUnderTheTitle() {
        show(12)
        rule.onRoot().performTouchInput { swipeUp(startY = height * 0.9f, endY = height * 0.3f) }
        rule.waitForIdle()
        val hidden = rule.onNodeWithText("Under it").getUnclippedBoundsInRoot().bottom
        val i = list.firstVisibleItemIndex.let { if (top("card$it") < hidden) it else it - 1 }
        rule.onNodeWithTag("field$i").requestFocus()
        rule.waitForIdle()
        assertTrue("${top("field$i")} $hidden", top("field$i") >= hidden)
        rule.onNodeWithTag("field$i").assertIsDisplayed()
    }

    @Test fun aShortPageStandsStill() {
        show(1)
        assertEquals(false, list.canScrollBackward || list.canScrollForward)
    }
}
