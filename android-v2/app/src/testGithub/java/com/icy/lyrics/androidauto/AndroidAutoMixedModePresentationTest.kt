package com.icy.lyrics.androidauto

import androidx.compose.ui.unit.dp
import com.icy.lyrics.ui.MixedMediaSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AndroidAutoMixedModePresentationTest {
  @Test
  fun timelineSpansFromPhysicalLeftEdgeToLyricsWithoutChangingTheirEdge() {
    val layout = androidAutoMixedPaneGeometry(
      viewportWidth = 800.dp,
      viewportHeight = 480.dp,
      lyricsEdge = 384.dp,
    )

    assertEquals(12.dp, layout.timelineStart)
    assertEquals(372.dp, layout.timelineWidth)
    assertEquals(384.dp, layout.timelineStart + layout.timelineWidth)
    assertEquals(384.dp, layout.mediaWidth)
    assertEquals(76.dp, layout.timelineBlockHeight)
  }

  @Test
  fun rightSideMirrorsTheOuterGapAndStopsAtTheLyrics() {
    val layout = androidAutoMixedPaneGeometry(800.dp, 480.dp, 416.dp, MixedMediaSide.RIGHT)
    assertEquals(416.dp, layout.mediaStart)
    assertEquals(384.dp, layout.mediaWidth)
    assertEquals(416.dp, layout.timelineStart)
    assertEquals(788.dp, layout.timelineStart + layout.timelineWidth)
  }

  @Test
  fun evenResizingAndNarrowBoundsKeepTheTransportInsideItsPane() {
    for (width in listOf(0, 8, 80, 500, 800, 1280, 1920)) {
      for (side in MixedMediaSide.entries) {
        for (edge in listOf(-15, 0, width / 2, width, width + 15)) {
          val geometry = androidAutoMixedPaneGeometry(width.dp, 400.dp, edge.dp, side)
          assertTrue(geometry.mediaStart >= 0.dp)
          assertTrue(geometry.mediaStart + geometry.mediaWidth <= width.dp)
          assertTrue(geometry.timelineStart >= geometry.mediaStart)
          assertTrue(geometry.timelineWidth >= 0.dp)
          assertTrue(geometry.timelineStart + geometry.timelineWidth <= geometry.mediaStart + geometry.mediaWidth)
        }
      }
    }
  }

  @Test
  fun lyricEdgeIsClampedToTheViewportForDefensiveLayout() {
    val afterViewport = androidAutoMixedPaneGeometry(800.dp, 480.dp, 900.dp)
    val beforeViewport = androidAutoMixedPaneGeometry(800.dp, 480.dp, (-40).dp)

    assertEquals(800.dp, afterViewport.mediaWidth)
    assertEquals(12.dp, afterViewport.timelineStart)
    assertEquals(788.dp, afterViewport.timelineWidth)
    assertEquals(0.dp, beforeViewport.mediaWidth)
    assertEquals(0.dp, beforeViewport.timelineStart)
    assertEquals(0.dp, beforeViewport.timelineWidth)
  }

  @Test
  fun reservedTimelineBandNeverExceedsTheViewport() {
    val layout = androidAutoMixedPaneGeometry(800.dp, 52.dp, 384.dp)

    assertEquals(52.dp, layout.timelineBlockHeight)
    assertTrue(layout.horizontalContentPadding <= layout.mediaWidth / 4f)
  }
}
