package com.icy.lyrics.androidauto

import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.Display
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icy.lyrics.IcyLyricsApplication
import com.icy.lyrics.MainActivity
import com.icy.lyrics.ui.AppDestination
import com.icy.lyrics.ui.IcyUiPlatform
import com.icy.lyrics.ui.LandscapeMode
import com.icy.lyrics.ui.LocalIcyUiPlatform
import com.icy.lyrics.ui.MixedMediaSide
import com.icy.lyrics.androidauto.passenger.PassengerActivity
import com.icy.lyrics.androidauto.passenger.PassengerShareService
import com.icy.lyrics.androidauto.passenger.LinkState
import com.icy.lyrics.ui.icyColors
import com.icy.lyrics.ui.rememberAndroidIcyUiPlatform
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidAutoPresentationDeviceTest {
  @get:Rule val compose = createEmptyComposeRule()
  private val app get() = ApplicationProvider.getApplicationContext<IcyLyricsApplication>()
  private fun launcher(category: String) = Intent(Intent.ACTION_MAIN)
    .addCategory(category).setPackage(app.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

  @Test
  fun theMergedPackageHasSeparatePhoneAndCarLaunchersAndNoMediaBrowser() {
    val pm = app.packageManager
    fun activity(intent: Intent) = pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
      .single().activityInfo
    val phone = activity(launcher(Intent.CATEGORY_LAUNCHER))
    val intent = launcher("android.intent.category.CAR_LAUNCHER")
    val car = activity(intent)
    assertEquals(car.name, intent.resolveActivity(pm)?.className)
    assertEquals(MainActivity::class.java.name, phone.name)
    assertEquals(IcyLyricsCarActivity::class.java.name, car.name)
    assertTrue(car.exported)
    assertFalse(phone.taskAffinity == car.taskAffinity)
    val serviceIntent = Intent("android.media.browse.MediaBrowserService").setPackage(app.packageName)
    assertTrue(pm.queryIntentServices(serviceIntent, PackageManager.ResolveInfoFlags.of(0)).isEmpty())
  }

  @Test
  fun secondaryDisplayRendersTheSameSyncedSongWithoutTakingThePhoneTask() {
    val id = InstrumentationRegistry.getArguments().getString("icyCarTestDisplay")?.toIntOrNull()
    assumeTrue("Opt in with an isolated secondary emulator display", id != null && id > 0)
    val options = ActivityOptions.makeBasic().setLaunchDisplayId(requireNotNull(id)).toBundle()
    val car = launcher("android.intent.category.CAR_LAUNCHER")
    val check = CarLaunchCheck(app)
    check.reset()
    val song = CarPlayerDeviceTest.track()
    // The phone and projected activity have separate recomposers. Pump both
    // explicitly rather than waiting for animations on both displays to idle.
    compose.mainClock.autoAdvance = false
    ActivityScenario.launch(MainActivity::class.java).use { phone ->
      phone.onActivity { app.container.phoneViewModel.navigate(AppDestination.SETTINGS) }
      val model = app.container.phoneViewModel
      ActivityScenario.launch<IcyLyricsCarActivity>(car, options).use { screen ->
        screen.onActivity { activity ->
          assertEquals(id, activity.display?.displayId)
          assertSame(model, app.container.phoneViewModel)
          activity.setContent {
            val native = rememberAndroidIcyUiPlatform()
            val platform = remember(native) {
              object : IcyUiPlatform by native { override val fixedFrameTimeNanos: Long = 0L }
            }
            CompositionLocalProvider(LocalIcyUiPlatform provides platform) {
              MaterialTheme(colorScheme = icyColors()) {
                Surface(Modifier.fillMaxSize().testTag("projected-player"), contentColor = Color.White) {
                  CarScreen(song, CarControls({}, {}, {}, {}, {}))
                }
              }
            }
          }
        }
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithContentDescription(CarPlayerDeviceTest.CURRENT).assertIsDisplayed()
        compose.waitUntil(5_000) { check.last()?.drewFrame == true }
        assertTrue(requireNotNull(check.last()).width > 0)
        assertTrue(requireNotNull(check.last()).height > 0)
        assertNull(check.last()?.stoppedAt)
        compose.onNodeWithText(CarPlayerDeviceTest.TITLE).assertIsDisplayed()
        val bitmap = compose.onNodeWithTag("projected-player").captureToImage().asAndroidBitmap()
        val directory = File(app.getExternalFilesDir(null), "car-validation").apply { mkdirs() }
        File(directory, "second-display.png").outputStream().use {
          bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithContentDescription("Next fullscreen mode").performClick()
        compose.mainClock.advanceTimeBy(900)
        compose.onNodeWithContentDescription("Last fullscreen mode").assertExists()
        compose.onNodeWithContentDescription(CarPlayerDeviceTest.CURRENT).assertIsDisplayed()
        phone.onActivity {
          assertEquals(Display.DEFAULT_DISPLAY, it.display?.displayId)
          assertEquals(AppDestination.SETTINGS, model.state.value.destination)
          assertEquals(LandscapeMode.MIXED, model.state.value.landscapeMode)
        }
      }
    }
    assertTrue(check.last()?.drewFrame == true)
    assertTrue(check.last()?.stoppedAt != null)
    check.reset()
    assertNull(check.last())
  }

  @Test
  fun layoutSurvivesASecondStoreAndHandsetPreviewCannotOverwriteIt() {
    val prefs = CarDisplayPreferences(app)
    val initial = prefs.read()
    try {
      val layout = CarLayout(LandscapeMode.LYRICS, MixedMediaSide.RIGHT, false)
      prefs.write(layout)
      assertEquals(layout, CarDisplayPreferences(app).read())
      val preview = Intent(app, IcyLyricsCarActivity::class.java).setAction(ACTION_PREVIEW_CAR_SCREEN)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      assertFalse(CarDisplayPreferences.projected(preview, 7))
      assertFalse(CarDisplayPreferences.projected(launcher("android.intent.category.CAR_LAUNCHER"), 0))
      ActivityScenario.launch<IcyLyricsCarActivity>(preview).use {
        compose.mainClock.autoAdvance = false
        compose.mainClock.advanceTimeBy(850)
        compose.onNodeWithContentDescription("Previous fullscreen mode").performClick()
        compose.mainClock.advanceTimeBy(850)
        assertEquals(layout, prefs.read())
      }
      prefs.write(CarLayout())
      assertEquals(CarLayout(), CarDisplayPreferences(app).read())
    } finally {
      prefs.write(initial)
    }
  }

  @Test
  fun passengerShortcutAlwaysStartsWithConsentAndCannotStartTheServiceFromExtras() {
    val pm = app.packageManager
    val service = pm.getServiceInfo(android.content.ComponentName(app, PassengerShareService::class.java),
      PackageManager.ComponentInfoFlags.of(0))
    assertFalse(service.exported)
    val shortcut = app.getSystemService(android.content.pm.ShortcutManager::class.java)
      .manifestShortcuts.single { it.id == "car_passenger" }
    val intent = requireNotNull(shortcut.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      .putExtra("device", "sample").putExtra("transport", true)
    assertEquals(PassengerActivity::class.java.name, intent.component?.className)
    ActivityScenario.launch<PassengerActivity>(intent).use {
      // On a landscape phone the last option can be below the fold.
      for (label in listOf("Share from this phone", "Join as passenger", "Share a sample song")) {
        compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
      }
      assertEquals(LinkState.Idle, PassengerShareService.status.value)
    }
  }

  @Test
  fun phonePreviewAndHandsetLaunchDoNotCountAsProjection() {
    val check = CarLaunchCheck(app)
    check.reset()
    val preview = Intent(app, IcyLyricsCarActivity::class.java)
      .setAction(ACTION_PREVIEW_CAR_SCREEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    for (intent in listOf(preview, launcher("android.intent.category.CAR_LAUNCHER"))) {
      ActivityScenario.launch<IcyLyricsCarActivity>(intent).use { scenario ->
        scenario.onActivity { assertEquals(Display.DEFAULT_DISPLAY, it.display?.displayId) }
        assertNull(check.last())
      }
    }
  }

  @Test
  fun carColdStartSharesSessionButNeverNavigatesThePhoneOrOpensSetup() {
    assumeFalse("Run on a clean emulator", app.container.mediaTracker.hasNotificationAccess())
    ActivityScenario.launch(MainActivity::class.java).use { phone ->
      // MainActivity initializes the phone's mode to MIXED on its first
      // landscape composition. Make the selection after that initialization.
      compose.onNodeWithText("Allow Notification Access").assertExists()
      compose.waitForIdle()
      phone.onActivity {
        val model = app.container.phoneViewModel
        model.navigate(AppDestination.SETTINGS)
        model.stepLandscape(1)
        assertEquals(LandscapeMode.LYRICS, model.state.value.landscapeMode)
      }
      val shared = app.container.phoneViewModel
      val car = launcher("android.intent.category.CAR_LAUNCHER")
      ActivityScenario.launch<IcyLyricsCarActivity>(car).use { carScenario ->
        compose.onNodeWithText("Open Icy Lyrics on your phone and allow notification access.").assertIsDisplayed()
        compose.onNodeWithText("Open Notification Access").assertDoesNotExist()
        compose.onNodeWithText("Car preview · Sample").assertDoesNotExist()
        carScenario.onActivity {
          assertSame(shared, app.container.phoneViewModel)
          assertEquals(AppDestination.SETTINGS, shared.state.value.destination)
          assertEquals(LandscapeMode.LYRICS, shared.state.value.landscapeMode)
        }
        carScenario.recreate()
        compose.onNodeWithText("Open Icy Lyrics on your phone and allow notification access.").assertIsDisplayed()
      }
      phone.onActivity {
        assertSame(shared, app.container.phoneViewModel)
        assertEquals(AppDestination.SETTINGS, shared.state.value.destination)
      }
    }
  }
}
