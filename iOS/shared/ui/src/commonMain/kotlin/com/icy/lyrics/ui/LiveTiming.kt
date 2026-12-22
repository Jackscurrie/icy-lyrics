package com.icy.lyrics.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.icy.lyrics.core.platform.settings.SettingsDefaults
import com.icy.lyrics.core.platform.timing.BluetoothRoute
import com.icy.lyrics.core.platform.timing.BluetoothIdentityKind
import com.icy.lyrics.media.NowPlayingSnapshot
import com.icy.lyrics.ui.IcyText as Text
import com.icy.lyrics.ui.icons.Icons
import com.icy.lyrics.ui.icons.automirrored.filled.ArrowBack
import com.icy.lyrics.ui.icons.filled.Bluetooth
import com.icy.lyrics.ui.icons.filled.Pause
import com.icy.lyrics.ui.icons.filled.PlayArrow
import com.icy.lyrics.ui.icons.filled.Refresh
import kotlin.math.roundToInt

private const val STEP_MS = 10
private const val MIN_MS = SettingsDefaults.MIN_TIMING_OFFSET_MS
private const val MAX_MS = SettingsDefaults.MAX_TIMING_OFFSET_MS

/** UI-owned draft keeps drags and fast taps ahead of asynchronous storage echoes. */
internal class LiveTimingAdjustment(
  val route: BluetoothRoute?,
  private val globalMs: Int,
  overrideMs: Int?,
) {
  var value by mutableIntStateOf(overrideMs ?: globalMs)
    private set
  var hasOverride by mutableStateOf(overrideMs != null)
    private set

  fun preview(ms: Float) {
    value = (ms.coerceIn(MIN_MS.toFloat(), MAX_MS.toFloat()) / STEP_MS).roundToInt() * STEP_MS
  }

  fun save(save: (Int?) -> Unit) {
    hasOverride = route != null
    save(value)
  }

  fun step(later: Boolean, save: (Int?) -> Unit) {
    preview(value.toFloat() + if (later) STEP_MS else -STEP_MS)
    save(save)
  }

  fun reset(save: (Int?) -> Unit) {
    hasOverride = false
    value = if (route != null) globalMs else 0
    save(if (route != null) null else 0)
  }
}

internal fun signedTiming(ms: Int): String = when {
  ms > 0 -> "+$ms ms"
  else -> "$ms ms"
}

@Composable
internal fun TimingSettingsActions(
  device: BluetoothRoute?,
  settings: AppSettings,
  onAdjust: (globalOnly: Boolean) -> Unit,
  onReset: () -> Unit,
) {
  val custom = device != null && settings.activeBluetoothTimingOffsetMs != null
  val value = if (custom) settings.effectiveTimingOffsetMs else settings.globalTimingOffsetMs
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    if (device != null && !settings.namedTimingProfile) Icon(Icons.Default.Bluetooth, null, tint = MaterialTheme.colorScheme.primary)
    Text(device?.displayName ?: "Global timing", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
    Text(signedTiming(value), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
  }
  Text(
    if (device == null) "Watch the lyrics while you adjust their timing."
    else if (settings.namedTimingProfile) "This profile has its own timing. Your Bluetooth and global settings stay separate."
    else if (custom) "This delay applies only to this device."
    else "Using global timing. Adjustments will be saved for this device.",
    style = MaterialTheme.typography.bodyMedium,
    color = Color.White.copy(alpha = 0.78f),
  )
  Button(onClick = { onAdjust(false) }, modifier = Modifier.fillMaxWidth()) { Text("Adjust timing") }
  if (device != null) {
    if (custom) TextButton(onClick = onReset) { Text("Use global timing") }
    TextButton(onClick = { onAdjust(true) }) {
      Text("Adjust global timing  ·  ${signedTiming(settings.globalTimingOffsetMs)}")
    }
  } else if (settings.globalTimingOffsetMs != 0) {
    TextButton(onClick = onReset) { Text("Reset global timing") }
  }
}

/** Leave the lyric canvas the full height on short, wide screens. */
@Composable
internal fun LiveTimingLayout(
  snapshot: NowPlayingSnapshot?,
  onPlayPause: () -> Unit,
  panel: @Composable (sideBySide: Boolean) -> Unit,
  lyrics: @Composable () -> Unit,
) {
  BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
    if (maxWidth >= 520.dp && maxWidth > maxHeight) {
      Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(
          Modifier.weight(0.46f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        ) {
          if (snapshot != null) LiveTimingHeader(snapshot, onPlayPause)
          panel(true)
        }
        Box(Modifier.weight(0.54f).fillMaxHeight()) { lyrics() }
      }
    } else {
      val maxHeader = maxHeight * 0.24f
      Column(Modifier.fillMaxSize()) {
        if (snapshot != null) {
          Box(Modifier.heightIn(max = maxHeader).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            LiveTimingHeader(snapshot, onPlayPause)
          }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) { lyrics() }
        panel(false)
      }
    }
  }
}

@Composable
private fun LiveTimingHeader(snapshot: NowPlayingSnapshot, onPlayPause: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(Modifier.weight(1f)) {
      Text(snapshot.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      Text(snapshot.displayArtist, style = MaterialTheme.typography.bodyMedium,
        color = Color.White.copy(alpha = 0.76f))
    }
    IconButton(onClick = onPlayPause, modifier = Modifier.background(Color.Black.copy(alpha = .3f), CircleShape)) {
      if (snapshot.isPlaying) Icon(Icons.Default.Pause, "Pause")
      else Icon(Icons.Default.PlayArrow, "Play")
    }
  }
}

@Composable
internal fun LiveTimingPanel(
  adjustment: LiveTimingAdjustment,
  sideBySide: Boolean,
  previewingDefault: Boolean,
  onSave: (Int?) -> Unit,
  onDone: () -> Unit,
) = key(adjustment) {
  val route = adjustment.route
  val value = adjustment.value
  val label = signedTiming(value)
  val tint = MaterialTheme.colorScheme.primary
  Surface(
    color = Color(0xFF111A22),
    shape = if (sideBySide) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
  ) {
    BoxWithConstraints(
      Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
      contentAlignment = Alignment.Center,
    ) {
      val fontScale = LocalDensity.current.fontScale
      val compact = maxWidth < 250.dp + 60.dp * fontScale
      val showSteps = maxWidth >= 195.dp + 58.dp * fontScale
      Column(Modifier.widthIn(max = 660.dp).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          if (!compact && route != null && route.identityKind != BluetoothIdentityKind.NAMED_PROFILE) {
            Icon(Icons.Default.Bluetooth, null, tint = tint)
            Spacer(Modifier.width(8.dp))
          }
          Column(Modifier.weight(1f)) {
            Text(
              route?.displayName ?: if (previewingDefault) "Global preview" else "Global timing",
              style = MaterialTheme.typography.labelLarge,
              color = Color.White.copy(alpha = 0.84f),
              maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            Text(label, style = MaterialTheme.typography.titleLarge, color = tint, fontWeight = FontWeight.Bold)
          }
          val reset = if (route == null) "Reset global timing" else "Use global timing"
          IconButton(
            onClick = { adjustment.reset(onSave) },
            enabled = if (route == null) value != 0 else adjustment.hasOverride,
          ) {
            Icon(Icons.Default.Refresh, reset)
          }
          Button(onClick = onDone, contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 24.dp)) {
            Text("Done")
          }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          TimingArrow(false, value > MIN_MS, showSteps) { adjustment.step(false, onSave) }
          Slider(
            value = value.toFloat(),
            onValueChange = adjustment::preview,
            onValueChangeFinished = { adjustment.save(onSave) },
            valueRange = MIN_MS.toFloat()..MAX_MS.toFloat(),
            modifier = Modifier.weight(1f).semantics {
              contentDescription = "Lyric timing"
              stateDescription = label
            },
          )
          TimingArrow(true, value < MAX_MS, showSteps) { adjustment.step(true, onSave) }
        }
      }
    }
  }
}

@Composable
private fun TimingArrow(later: Boolean, enabled: Boolean, showSteps: Boolean, onClick: () -> Unit) {
  val label = if (later) "Lyrics 10 ms later" else "Lyrics 10 ms earlier"
  val tint = MaterialTheme.colorScheme.primary
  Surface(
    onClick = onClick, enabled = enabled, shape = CircleShape,
    color = tint.copy(alpha = .13f), contentColor = tint.copy(alpha = if (enabled) 1f else .35f),
    modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = label },
  ) {
    Row(
      Modifier.padding(horizontal = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
      if (!later) Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp))
      if (showSteps) Text(if (later) "+10" else "−10", style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 3.dp))
      if (later) Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.size(20.dp).rotate(180f))
    }
  }
}
