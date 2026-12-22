package com.icy.lyrics

import android.app.Application
import com.icy.lyrics.controller.AndroidMobileBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.icy.lyrics.ui.IcyText
import com.icy.lyrics.ui.SettingsCard

internal const val editionName = "Play Store"
internal fun distributionTab(): PhoneTab? = null
@Composable internal fun DistributionTimingEntry() = Unit

@Composable
internal fun DistributionAboutEntry() {
  SettingsCard(editionLabel) {
    IcyText("Android Auto is available in the GitHub edition.", style = MaterialTheme.typography.bodyMedium)
  }
}

@Suppress("UNUSED_PARAMETER")
internal fun AndroidMobileBackend.forPlayback(
  app: Application, scope: CoroutineScope, bluetoothAccess: StateFlow<Boolean>,
) = this
