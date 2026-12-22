package com.icy.lyrics.androidauto

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.Artwork
import com.icy.lyrics.ui.DesktopMixedLayout
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.MixedMediaSide
import com.icy.lyrics.ui.OptionalMixedModePresentation
import com.icy.lyrics.ui.PlaybackTimeline
import com.icy.lyrics.ui.rememberIcyTextMeasurer
import com.icy.lyrics.ui.icons.Icons
import com.icy.lyrics.ui.icons.filled.Pause
import com.icy.lyrics.ui.icons.filled.PlayArrow
import com.icy.lyrics.ui.icons.filled.SkipNext
import com.icy.lyrics.ui.icons.filled.SkipPrevious

internal data class AndroidAutoMixedPaneGeometry(
  val mediaStart: Dp,
  val mediaWidth: Dp,
  val timelineStart: Dp,
  val timelineWidth: Dp,
  val timelineBlockHeight: Dp,
  val horizontalContentPadding: Dp,
)

internal fun androidAutoMixedPaneGeometry(
  viewportWidth: Dp,
  viewportHeight: Dp,
  lyricsEdge: Dp,
  mediaSide: MixedMediaSide = MixedMediaSide.LEFT,
): AndroidAutoMixedPaneGeometry {
  val safeWidth = viewportWidth.coerceAtLeast(0.dp)
  val safeHeight = viewportHeight.coerceAtLeast(0.dp)
  val edge = lyricsEdge.coerceIn(0.dp, safeWidth)
  val onLeft = mediaSide == MixedMediaSide.LEFT
  val mediaWidth = if (onLeft) edge else safeWidth - edge
  val outerGap = minOf(12.dp, mediaWidth)
  val horizontalContentPadding = minOf(
    (mediaWidth * 0.06f).coerceIn(16.dp, 44.dp),
    mediaWidth / 4f,
  )
  return AndroidAutoMixedPaneGeometry(
    mediaStart = if (onLeft) 0.dp else edge,
    mediaWidth = mediaWidth,
    timelineStart = if (onLeft) outerGap else edge,
    timelineWidth = mediaWidth - outerGap,
    timelineBlockHeight = minOf(76.dp, safeHeight),
    horizontalContentPadding = horizontalContentPadding,
  )
}

/** GitHub-release renderer for the projected, parked Android Auto display. */
internal class AndroidAutoMixedModePresentation(
  private val side: MixedMediaSide,
) : OptionalMixedModePresentation {
  // Prevent the outside mode switch from eating taps on skip and scrub.
  override val edgeNavigationBottomInset: Dp = 76.dp + 48.dp + 4.dp

  @Composable
  override fun isActive(mediaSide: MixedMediaSide) = true

  @Composable
  override fun Content(
    snapshot: NowPlayingSnapshot,
    playbackPositionMs: Long,
    layout: DesktopMixedLayout,
    lyricsEdge: Dp,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
  ) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
      val geometry = androidAutoMixedPaneGeometry(maxWidth, maxHeight, lyricsEdge, side)
      val mediaStackHeight = (maxHeight - geometry.timelineBlockHeight).coerceAtLeast(0.dp)
      val density = LocalDensity.current
      val titleStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
      val measure = rememberIcyTextMeasurer(cacheSize = 2)
      val contentWidth = geometry.mediaWidth - geometry.horizontalContentPadding * 2
      // Keep natural wrapping until a title would crowd out the artwork or
      // transport. In that case let the full title pass through one row.
      val scrollTitle = remember(snapshot.displayTitle, titleStyle, measure, density, contentWidth, mediaStackHeight) {
        val width = with(density) { contentWidth.roundToPx() }.coerceAtLeast(1)
        val result = measure.measure(
          snapshot.displayTitle, titleStyle, constraints = Constraints(maxWidth = width), maxLines = 3,
        )
        result.hasVisualOverflow || with(density) { result.size.height.toDp() } > mediaStackHeight * 0.28f
      }

      Column(
        modifier = Modifier
          .offset(x = geometry.mediaStart)
          .width(geometry.mediaWidth)
          .height(mediaStackHeight)
          .padding(
            start = geometry.horizontalContentPadding,
            top = 8.dp,
            end = geometry.horizontalContentPadding,
            bottom = 2.dp,
          ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        BoxWithConstraints(
          modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
          contentAlignment = Alignment.Center,
        ) {
          // The phone's size estimate includes a larger title stack. Measure
          // against the actual available space on low-height head units.
          val artworkSize = minOf(maxWidth, maxHeight)
          Artwork(snapshot.artwork, Modifier.size(artworkSize))
        }
        Spacer(Modifier.height(3.dp))
        Column(
          modifier = Modifier.fillMaxWidth(),
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
          IcyText(
            text = snapshot.displayTitle,
            modifier = if (scrollTitle) Modifier.basicMarquee() else Modifier.fillMaxWidth(),
            style = titleStyle,
            textAlign = TextAlign.Center,
            maxLines = if (scrollTitle) 1 else 3,
            softWrap = !scrollTitle,
          )
          IcyText(
            text = snapshot.displayArtist,
            modifier = Modifier.basicMarquee(),
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.68f),
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
          )
        }
        Spacer(Modifier.height(3.dp))
        AndroidAutoPlaybackButtons(
          snapshot = snapshot,
          onPlayPause = onPlayPause,
          onPrevious = onPrevious,
          onNext = onNext,
        )
      }

      PlaybackTimeline(
        snapshot = snapshot,
        positionMs = playbackPositionMs,
        onSeek = onSeek,
        inlineTimeLabels = false,
        alwaysShowPlayhead = true,
        modifier = Modifier
          .align(Alignment.BottomStart)
          .offset(x = geometry.timelineStart)
          .width(geometry.timelineWidth)
          .padding(bottom = 4.dp),
      )
    }
  }
}

@Composable
private fun AndroidAutoPlaybackButtons(
  snapshot: NowPlayingSnapshot,
  onPlayPause: () -> Unit,
  onPrevious: () -> Unit,
  onNext: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
  ) {
    IconButton(onClick = onPrevious) {
      Icon(Icons.Default.SkipPrevious, "Previous track")
    }
    IconButton(
      onClick = onPlayPause,
      modifier = Modifier
        .weight(1f, fill = false)
        .width(96.dp)
        .height(48.dp)
        .border(1.5.dp, Color.White.copy(alpha = 0.72f), CircleShape),
    ) {
      Icon(
        imageVector = if (snapshot.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
        contentDescription = if (snapshot.isPlaying) "Pause" else "Play",
        modifier = Modifier.size(30.dp),
      )
    }
    IconButton(onClick = onNext) {
      Icon(Icons.Default.SkipNext, "Next track")
    }
  }
}
