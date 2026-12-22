package com.icy.lyrics

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icy.lyrics.ui.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhoneSettingsDeviceTest {
  @get:Rule val compose = createEmptyComposeRule()

  private fun withSettings(test: ActivityScenario<MainActivity>.() -> Unit) {
    assumeFalse(BuildConfig.FLAVOR == "tv")
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      scenario.onActivity { (it.application as IcyLyricsApplication).container.phoneViewModel.navigate(AppDestination.SETTINGS) }
      compose.onNodeWithText(editionLabel).assertIsDisplayed()
      scenario.test()
    }
  }

  private fun tile(label: String) {
    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
    compose.onNodeWithText(label).performClick()
    compose.onNodeWithText(label).assertIsSelected()
  }

  private fun ActivityScenario<MainActivity>.back() {
    onActivity { it.onBackPressedDispatcher.onBackPressed() }
    compose.waitForIdle()
  }

  @Test fun gridAndTabsExposeAllPhoneControlsAndBackReturnsToTheGrid() = withSettings {
    val sections = listOf(
      "Timing" to "Adjust timing", "Overlay" to "Lyrics overlay", "Display" to "Artwork background",
      "Sources" to "Lyric sources", "Library" to "Open library", "Creator" to "Open Lyric Creator",
      "Diagnostics" to "View diagnostics", "About" to "Open privacy policy",
    )
    for ((tab, control) in sections) {
      tile(tab)
      compose.onNodeWithText(control).performScrollTo().assertIsDisplayed()
      if (tab == "Timing" && BuildConfig.FLAVOR == "github") {
        compose.onNodeWithText("Manage cars").performScrollTo().assertIsDisplayed()
      }
      compose.onNodeWithContentDescription("Back").performClick()
      compose.onNodeWithText(tab).assertIsDisplayed()
    }
    tile("Timing")
    compose.onNodeWithText("Overlay").performClick()
    compose.onNodeWithText("Overlay").assertIsSelected()
    compose.onNodeWithText("Lyrics overlay").assertIsDisplayed()
    compose.onNodeWithText("Adjust timing").assertDoesNotExist()
    back()
    compose.onNodeWithText("Timing").assertIsDisplayed()
    back()
    onActivity {
      assertEquals(AppDestination.PLAYER, (it.application as IcyLyricsApplication).container.phoneViewModel.state.value.destination)
    }
  }

  @Test fun nestedScreensReturnToTheirOwnTab() = withSettings {
    for ((tab, control) in listOf(
      "Library" to "Open library", "Diagnostics" to "View diagnostics", "About" to "Credits and licenses",
    )) {
      tile(tab)
      compose.onNodeWithText(control).performScrollTo().performClick()
      compose.onNodeWithText(control).assertDoesNotExist()
      back()
      compose.onNodeWithText(tab).assertIsSelected()
      compose.onNodeWithText(control).performScrollTo().assertIsDisplayed()
      back()
    }
  }
}
