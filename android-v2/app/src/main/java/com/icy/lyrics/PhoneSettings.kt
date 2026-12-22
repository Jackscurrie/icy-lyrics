package com.icy.lyrics

import android.provider.Settings
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.icy.lyrics.overlay.OverlayPreferences
import com.icy.lyrics.overlay.OverlaySettingsEntry
import com.icy.lyrics.ui.IcyLyricsUiState
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.ScreenHeader
import com.icy.lyrics.ui.SettingsSection
import com.icy.lyrics.ui.signedTiming

internal const val OVERLAY_PAGE = "overlay"
internal val editionLabel get() = "$editionName edition · ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})"

internal class PhoneTab(
  val id: String,
  val title: String,
  val detail: String,
  val icon: ImageVector,
  val tint: Color,
  val content: LazyListScope.() -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PhoneSettings(
  activity: ComponentActivity,
  state: IcyLyricsUiState,
  selectedId: String?,
  select: (String?) -> Unit,
  exit: () -> Unit,
  entries: LazyListScope.(SettingsSection) -> Unit,
) {
  val settings = state.settings
  val sources = listOf(settings.useLocalTtml, settings.icyDatabaseEnabled, settings.lrclibEnabled, settings.appleMusicEnabled).count { it }
  val device = settings.timingTarget(state.bluetoothPermissionGranted)
  val extra: PhoneTab? = distributionTab()
  val pages = buildList {
    add(PhoneTab("timing", "Timing", signedTiming(settings.effectiveTimingOffsetMs) + " · " +
      (device?.displayName ?: "Global"), Icons.Rounded.Schedule, Color(0xFF88D9FF)) {
      entries(SettingsSection.TIMING)
      if (extra != null) item { DistributionTimingEntry() }
    })
    add(PhoneTab(OVERLAY_PAGE, "Overlay", "Floating lyrics", Icons.Rounded.Layers, Color(0xFFC1A5FF)) {
      item { OverlaySettingsEntry(activity) }
    })
    add(PhoneTab("display", "Display", if (settings.backgroundEnabled) "${settings.backgroundStyle.label} artwork" else "Black background",
      Icons.Rounded.Palette, Color(0xFF80E4CF)) { entries(SettingsSection.DISPLAY) })
    add(PhoneTab("sources", "Sources", "$sources of 4 enabled", Icons.Rounded.GraphicEq, Color(0xFFFFC589)) {
      entries(SettingsSection.SOURCES)
    })
    add(PhoneTab("library", "Library", when (val count = state.library.size) {
      0 -> "Import TTML files"
      1 -> "1 saved song"
      else -> "$count saved songs"
    }, Icons.Rounded.LibraryMusic, Color(0xFF9BB9FF)) { entries(SettingsSection.LIBRARY) })
    if (shouldShowLyricCreatorSettings(activity.display?.displayId ?: Display.DEFAULT_DISPLAY)) {
      add(PhoneTab("creator", "Creator", "Write & sync lyrics", Icons.Rounded.Mic, Color(0xFFFFA9C7)) {
        entries(SettingsSection.CREATOR)
      })
    }
    if (extra != null) add(extra)
    add(PhoneTab("diagnostics", "Diagnostics", if (settings.debugEnabled) "Debug logging on" else "Logs & errors",
      Icons.Rounded.QueryStats, Color(0xFF98E3AD)) { entries(SettingsSection.DIAGNOSTICS) })
    add(PhoneTab("about", "About", "Privacy & licenses", Icons.Rounded.Info, Color(0xFFB7C8DF)) {
      item { DistributionAboutEntry() }
      entries(SettingsSection.ABOUT)
    })
  }
  val selected = pages.indexOfFirst { it.id == selectedId }
  val grid = rememberLazyGridState()
  val pageState = rememberSaveableStateHolder()
  BackHandler(enabled = selected >= 0) { select(null) }
  Column(
    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0B1725), Color(0xFF05080D), Color.Black)))
      .safeDrawingPadding().padding(horizontal = 18.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(Modifier.widthIn(max = 900.dp).fillMaxWidth()) {
      ScreenHeader("Settings", onBack = { if (selected >= 0) select(null) else exit() }) {
        if (selected < 0) {
          Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.fillMaxSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
          }
        }
      }
      if (selected < 0) {
        val overlay = remember(activity) { OverlayPreferences(activity) }
        DisposableEffect(overlay) { onDispose { overlay.close() } }
        val options by overlay.options.collectAsStateWithLifecycle()
        val overlayOn = options.enabled && Settings.canDrawOverlays(activity)
        BoxWithConstraints(Modifier.fillMaxSize()) {
          val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
          val wide = maxWidth > 660.dp && maxWidth > maxHeight
          val columns = when {
            wide && pages.size == 9 && maxWidth >= 720.dp * scale -> 3
            else -> ((maxWidth + 12.dp) / (154.dp * scale)).toInt().coerceIn(1, 4)
          }
          LazyVerticalGrid(
            columns = GridCells.Fixed(columns), state = grid,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
          ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
              IcyText(editionLabel, Modifier.padding(start = 4.dp, bottom = 4.dp),
                color = Color(0xFFB6C7DB), style = MaterialTheme.typography.bodyMedium)
            }
            itemsIndexed(pages, key = { _, tab -> tab.id }, span = { index, _ ->
              GridItemSpan(if (index == pages.lastIndex) maxLineSpan - index % maxLineSpan else 1)
            }) { index, tab ->
              val summary = if (tab.id == OVERLAY_PAGE) {
                if (overlayOn) "Floating lyrics on" else "Floating lyrics off"
              } else tab.detail
              val compact = columns == 1 || (wide && maxWidth / columns >= 210.dp * scale) ||
                (index == pages.lastIndex && index % columns == 0)
              SettingsTile(tab, summary, compact) {
                select(tab.id)
              }
            }
          }
        }
      } else {
        PrimaryScrollableTabRow(
          selectedTabIndex = selected, edgePadding = 0.dp, containerColor = Color.Transparent,
          contentColor = MaterialTheme.colorScheme.primary, divider = {},
        ) {
          pages.forEachIndexed { index, tab ->
            Tab(
              selected = index == selected, onClick = { select(tab.id) },
              selectedContentColor = MaterialTheme.colorScheme.primary,
              unselectedContentColor = Color(0xFFB6C7DB),
              text = { IcyText(tab.title, fontWeight = FontWeight.SemiBold, maxLines = 1) },
            )
          }
        }
        val page = pages[selected]
        pageState.SaveableStateProvider(page.id) {
          LazyColumn(
            Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = page.content,
          )
        }
      }
    }
  }
}

@Composable
private fun SettingsTile(tab: PhoneTab, detail: String, compact: Boolean, open: () -> Unit) {
  Surface(
    onClick = open, shape = RoundedCornerShape(22.dp), color = Color(0xFF10161E),
    border = BorderStroke(1.dp, tab.tint.copy(alpha = .14f)),
  ) {
    val tile = Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(tab.tint.copy(alpha = .09f), Color.Transparent))).padding(16.dp)
    if (compact) {
      Row(tile, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        TileIcon(tab)
        Column(Modifier.weight(1f)) { TileLabel(tab, detail) }
        TileArrow()
      }
    } else {
      Column(tile) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
          TileIcon(tab)
          TileArrow()
        }
        Spacer(Modifier.height(14.dp))
        TileLabel(tab, detail)
      }
    }
  }
}

@Composable
private fun TileIcon(tab: PhoneTab) {
  Box(Modifier.size(40.dp).background(tab.tint.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
    Icon(tab.icon, null, Modifier.size(24.dp), tint = tab.tint)
  }
}

@Composable
private fun TileLabel(tab: PhoneTab, detail: String) {
  IcyText(tab.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
  IcyText(detail, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodySmall, color = Color(0xFFC0CDD9))
}

@Composable
private fun TileArrow() {
  Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(20.dp), tint = Color(0xFF97A9BA))
}
