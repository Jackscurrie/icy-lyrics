package com.icy.lyrics

import android.app.Application
import com.icy.lyrics.controller.AndroidMobileBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

import androidx.compose.runtime.Composable

// The TV manifest removes MainActivity and TV has its own settings screen.
internal const val editionName = "TV"
internal fun distributionTab(): PhoneTab? = null
@Composable internal fun DistributionTimingEntry() = Unit
@Composable internal fun DistributionAboutEntry() = Unit

@Suppress("UNUSED_PARAMETER")
internal fun AndroidMobileBackend.forPlayback(
  app: Application, scope: CoroutineScope, bluetoothAccess: StateFlow<Boolean>,
) = this
