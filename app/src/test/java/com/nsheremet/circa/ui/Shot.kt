package com.nsheremet.circa.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.File

/** The @Config qualifiers for [shot]: a phone 412 dp wide at a density of 2.625, tall enough for any card. */
internal const val SHOT_PHONE = "en-w412dp-h1600dp-420dpi"

/** The texts on the screen with a line that ends inside a word, also those that a row says in its own words. Needs `GraphicsMode.Mode.NATIVE`, which measures text as a phone does. */
internal fun ComposeContentTestRule.brokenWords(): List<String> =
    onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
        val laid = mutableListOf<TextLayoutResult>()
        runOnUiThread { node.config[SemanticsActions.GetTextLayoutResult].action!!(laid) }
        val lines = laid.single()
        val text = lines.layoutInput.text.text
        text.takeIf { (0 until lines.lineCount - 1).map(lines::getLineEnd).any { it in 1 until text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() } }
    }

/**
 * Draws [content] inside a card 380 dp wide and saves it to captures/[folder]/[name]-light.png and -dark.png in the checkout, to be looked
 * at and not compared. The test class needs RobolectricTestRunner, `@Config(sdk = [34], qualifiers = SHOT_PHONE)` and
 * `@GraphicsMode(GraphicsMode.Mode.NATIVE)`; it calls the rule's setContent, so one call per test. [act] runs before each picture.
 */
internal fun ComposeContentTestRule.shot(
    folder: String, name: String, fontScale: Float = 1f, act: ComposeContentTestRule.() -> Unit = {}, content: @androidx.compose.runtime.Composable ColumnScope.() -> Unit,
) {
    lateinit var view: View
    var size = IntSize.Zero
    var dark by mutableStateOf(false)
    setContent {
        view = LocalView.current
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            key(dark) {
                AppTheme(dark) {
                    Box(Modifier.onSizeChanged { size = it }.background(AppTheme.colors.background).padding(AppSpace.l).width(380.dp)) {
                        InsetCard { Column(Modifier.padding(AppSpace.l), content = content) }
                    }
                }
            }
        }
    }
    for (theme in listOf("light", "dark")) {
        dark = theme == "dark"
        waitForIdle()
        act()
        // captureToImage waits for a frame Robolectric never draws; draw the view into a bitmap instead.
        val picture = runOnIdle { Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) } }
        val out = File("../captures/$folder/$name-$theme.png").absoluteFile
        out.parentFile!!.mkdirs()
        out.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
