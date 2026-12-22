package com.icy.lyrics

import androidx.compose.ui.unit.dp
import com.icy.lyrics.ui.MixedMediaSide
import com.icy.lyrics.ui.desktopMixedLayout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** TV keeps its horizontal composition even when the host resizes its window. */
class TvResponsiveLayoutTest {
  @Test
  fun horizontalCompositionFitsWideSquareAndTallHostWindows() {
    val viewports = listOf(
      960 to 540, // Typical 1080p TV density.
      1280 to 720,
      640 to 360, // Compact/windowed host.
      600 to 600,
      600 to 960, // Rotated large-screen host, not a phone portrait layout.
    )
    for ((width, height) in viewports) {
      for (side in MixedMediaSide.entries) {
        val layout = desktopMixedLayout(
          viewportWidth = width.dp,
          viewportHeight = height.dp,
          mediaSide = side,
          fontScale = 1.3f,
          titleBlockHeight = 96.dp,
          forceStackedTimeline = true,
        )
        val description = "$width x $height / $side"
        assertTrue(description, layout.artworkSize > 0.dp)
        assertTrue(description, layout.mediaStart >= 0.dp)
        assertTrue(description, layout.mediaStart + layout.artworkSize <= width.dp)
        assertTrue(description, layout.mediaTop >= 0.dp)
        assertTrue(description, layout.estimatedMediaBottom <= height.dp)
        assertTrue(description, layout.lyricsStart >= 0.dp)
        assertTrue(description, layout.lyricsWidth > 0.dp)
        assertTrue(description, layout.lyricsStart + layout.lyricsWidth <= width.dp)
        assertFalse(description, layout.inlineTimeLabels)
      }
    }
  }
}
