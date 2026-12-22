package com.icy.lyrics.androidauto

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.IcyLyricsViewModel
import com.icy.lyrics.ui.AppEntryExperiencePhase
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.LiveTimingAdjustment
import com.icy.lyrics.ui.LiveTimingPanel
import com.icy.lyrics.ui.PlayerHost
import com.icy.lyrics.ui.rememberReducedMotionEnabled
import com.icy.lyrics.ui.signedTiming
import java.util.UUID
import kotlinx.coroutines.flow.emptyFlow

private val CarProfile.delayLabel get() = offsetMs?.let(::signedTiming) ?: "Global timing"

private fun CarSelection.status(allowed: Boolean): String {
  val car = active
  return when {
    profiles.isEmpty() -> "Save a separate lyric delay for each car."
    !projected -> "Connect to Android Auto to use a saved car."
    car != null -> "${car.name}  ·  ${car.delayLabel}  ·  " + if (manualId == null) "Automatic" else "This trip"
    matches.size > 1 -> "Multiple cars connected. Choose one for this trip."
    !allowed && profiles.any { it.link != null } -> "Choose a car or allow Nearby devices for automatic selection."
    else -> "No linked car detected. Choose a car for this trip."
  }
}

@Composable
internal fun CarTimingEntry(model: IcyLyricsViewModel) {
  val backend = model.playbackBackend
  val selection by backend.selection.collectAsStateWithLifecycle()
  val allowed by backend.access.collectAsStateWithLifecycle()
  var open by rememberSaveable { mutableStateOf(false) }
  IcyText(selection.status(allowed), style = MaterialTheme.typography.bodyMedium)
  FilledTonalButton(onClick = { open = true }) { IcyText("Manage cars") }
  if (!open) return

  var editing by rememberSaveable { mutableStateOf<String?>(null) }
  var adjusting by rememberSaveable { mutableStateOf<String?>(null) }
  val editable = selection.profiles.find { it.id == editing }
  val target = selection.profiles.find { it.id == adjusting }
  fun back() {
    when {
      adjusting != null -> adjusting = null
      editing != null -> editing = null
      else -> open = false
    }
  }
  Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    Surface(Modifier.fillMaxSize()) {
      if (target != null) {
        val state by model.state.collectAsStateWithLifecycle()
        CarTimingPlayer(state, target, backend, model::playPause, model::seekTo, ::back)
      } else {
        Column(
          Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IcyText(when {
              editing == null -> "Car timing"
              editable == null -> "Add car"
              else -> "Edit car"
            }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton(onClick = ::back) { IcyText(if (editing == null) "Done" else "Cancel") }
          }
          if (editing != null) {
            CarEditor(model, selection, editable, allowed, ::back)
          } else {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
              verticalArrangement = Arrangement.spacedBy(12.dp)) {
              IcyText("Link a car’s Bluetooth device to recognize it during Android Auto, even when music plays over USB or Wi-Fi. Regular Bluetooth timing stays separate.")
              if (selection.projected && selection.profiles.isNotEmpty()) {
                IcyText(selection.status(allowed), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                if (selection.manualId != null) {
                  TextButton(onClick = { backend.select(null) }) { IcyText("Return to automatic") }
                }
              }
              Button(onClick = { editing = "" }) { IcyText("Add car") }
              for (profile in selection.profiles) {
                val active = selection.active?.id == profile.id
                Surface(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
                  color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh) {
                  Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    IcyText(profile.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val mode = if (profile.link == null) "Manual" else "Bluetooth linked"
                    IcyText("${profile.delayLabel}  ·  $mode" + if (active) "  ·  Active" else "")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                      FilledTonalButton(onClick = { adjusting = profile.id }) { IcyText("Adjust timing") }
                      TextButton(onClick = { editing = profile.id }) { IcyText("Edit") }
                      if (selection.projected && selection.manualId != profile.id) {
                        TextButton(onClick = { backend.select(profile.id) }) { IcyText("Use this trip") }
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CarEditor(
  model: IcyLyricsViewModel, selection: CarSelection, car: CarProfile?, allowed: Boolean, close: () -> Unit,
) {
  val backend = model.playbackBackend
  val choices by backend.choices.collectAsStateWithLifecycle()
  val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), model::refreshPermissions)
  DisposableEffect(backend) {
    backend.observePicker(true)
    onDispose { backend.observePicker(false) }
  }
  var name by rememberSaveable(car?.id) { mutableStateOf(car?.name.orEmpty()) }
  var link by rememberSaveable(car?.id) { mutableStateOf(car?.link) }
  var remove by rememberSaveable { mutableStateOf(false) }
  val others = selection.profiles.filterNot { it.id == car?.id }
  val duplicate = others.any { it.name.equals(name.trim(), ignoreCase = true) }
  Row(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    if (car != null) {
      TextButton(onClick = { remove = true }) { IcyText("Delete car", color = MaterialTheme.colorScheme.error) }
    }
    Button(onClick = {
      backend.save(CarProfile(car?.id ?: UUID.randomUUID().toString(), name.trim(), link, car?.offsetMs))
      close()
    }, enabled = name.isNotBlank() && !duplicate && (link == null || others.none { it.link == link }),
      modifier = Modifier.weight(1f)) { IcyText("Save car") }
  }
  Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedTextField(value = name, onValueChange = { name = it.take(48) }, label = { IcyText("Car name") },
      modifier = Modifier.fillMaxWidth(), singleLine = true, isError = duplicate)
    if (duplicate) IcyText("Choose a different name.", color = MaterialTheme.colorScheme.error)
    IcyText("Automatic selection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    IcyText("Choose the paired stereo or hands-free device. You can also choose this car manually each time you connect.",
      style = MaterialTheme.typography.bodyMedium)
    CarChoice("Manual only", link == null) { link = null }
    if (link != null && choices.none { it.key == link }) {
      CarChoice("Saved Bluetooth link · unavailable", true) {}
    }
    if (!allowed) {
      FilledTonalButton(onClick = { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
        IcyText("Allow Nearby devices")
      }
    } else if (choices.isEmpty()) {
      IcyText("No paired devices found. Check that Bluetooth is on and the car is paired.")
    } else {
      choices.forEach { device ->
        val owner = others.find { it.link == device.key }
        val suffix = when {
          owner != null -> " · Linked to ${owner.name}"
          device.connected -> " · Connected"
          else -> ""
        }
        CarChoice(device.label + suffix, link == device.key, enabled = owner == null) {
          link = device.key
          if (name.isBlank()) name = device.label.take(48)
        }
      }
    }
  }
  if (remove && car != null) {
    AlertDialog(onDismissRequest = { remove = false }, title = { IcyText("Delete ${car.name}?") },
      text = { IcyText("This removes the car’s timing and Bluetooth link. It won’t unpair the device.") },
      confirmButton = { TextButton(onClick = { backend.remove(car.id); close() }) { IcyText("Delete") } },
      dismissButton = { TextButton(onClick = { remove = false }) { IcyText("Cancel") } })
  }
}

@Composable
private fun CarChoice(label: String, selected: Boolean, enabled: Boolean = true, choose: () -> Unit) {
  Row(Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = choose),
    verticalAlignment = Alignment.CenterVertically) {
    RadioButton(selected, onClick = null, enabled = enabled, modifier = Modifier.padding(12.dp))
    IcyText(label, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .55f))
  }
}

/** Parked display. All setup and permissions stay on the handset. */
@Composable
internal fun ParkedCarTiming(backend: CarTimingBackend, onAdjust: (String) -> Unit) {
  val selection by backend.selection.collectAsStateWithLifecycle()
  val allowed by backend.access.collectAsStateWithLifecycle()
  if (!selection.projected) return
  if (selection.profiles.isEmpty()) {
    IcyText("To save car timing, open Manage cars in phone settings.")
    return
  }
  IcyText(selection.status(allowed), color = MaterialTheme.colorScheme.primary)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    selection.active?.let { car ->
      Button(onClick = { onAdjust(car.id) }) { IcyText("Adjust car timing") }
    }
    if (selection.manualId != null) {
      TextButton(onClick = { backend.select(null) }) { IcyText("Automatic") }
    }
    for (profile in selection.profiles) {
      if (profile.id != selection.manualId) {
        FilledTonalButton(onClick = { backend.select(profile.id) }) { IcyText("Use ${profile.name} this trip") }
      }
    }
  }
}

@Composable
internal fun CarTimingPlayer(
  state: IcyLyricsUiState, car: CarProfile, backend: CarTimingBackend,
  playPause: () -> Unit, seek: (Long) -> Unit, done: () -> Unit,
) {
  val adjustment = remember(car.id, state.settings.globalTimingOffsetMs) {
    LiveTimingAdjustment(car.route, state.settings.globalTimingOffsetMs, car.offsetMs)
  }
  PlayerHost(
    state = state.copy(lyrics = state.currentCarLyrics()), isLandscape = true,
    onOpenNotificationAccess = {}, onSettings = {}, onPickTtml = {}, onStepLandscape = {},
    onShowArtworkControls = {}, onPlayPause = playPause, onPrevious = {}, onNext = {}, onSeek = seek,
    onReload = {}, entryPhase = AppEntryExperiencePhase.CONTENT, reducedMotion = rememberReducedMotionEnabled(),
    landscapeRemoteCommands = emptyFlow(), onLandscapeRemoteActivateWithoutSelection = null, tvLandscapeChrome = null,
    liveTiming = adjustment, timingPanel = { draft, sideBySide ->
      LiveTimingPanel(draft, sideBySide, false, { backend.adjust(car.id, it) }, done)
    },
  )
}
