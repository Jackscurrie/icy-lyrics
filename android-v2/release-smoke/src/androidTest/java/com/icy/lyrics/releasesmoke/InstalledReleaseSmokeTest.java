package com.icy.lyrics.releasesmoke;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Black-box checks: no app classes, test hooks, app process instrumentation, or R8 rules. */
@RunWith(AndroidJUnit4.class)
public final class InstalledReleaseSmokeTest {
  private static final long UI_TIMEOUT_MS = 20_000;
  private UiDevice device;
  private Bundle arguments;
  private String targetPackage;
  private String listenerComponent;
  private boolean tv;
  private boolean listenerGrantedByTest;

  @Before public void prepare() throws Exception {
    arguments = InstrumentationRegistry.getArguments();
    targetPackage = requiredArgument("icyTargetPackage");
    assertTrue("Only the published Icy package IDs are supported",
        targetPackage.equals("com.icy.lyrics") || targetPackage.equals("com.icy.lyrics.github"));
    tv = Boolean.parseBoolean(arguments.getString("icyTv", "false"));
    assertFalse("GitHub is a phone-only channel", tv && targetPackage.endsWith(".github"));
    device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    listenerComponent = targetPackage + "/com.icy.lyrics.media.IcyNotificationListenerService";
    device.wakeUp();
    coldLaunch();
  }

  @After public void restorePermission() throws Exception {
    if (listenerGrantedByTest) {
      device.executeShellCommand("cmd notification disallow_listener " + listenerComponent);
      awaitListenerEnabled(false, "Test-granted notification access must be restored");
    }
  }

  @Test public void installedArtifactIsExpectedNonDebuggableReleaseAndColdLaunches() throws Exception {
    PackageInfo installed = InstrumentationRegistry.getInstrumentation().getContext()
        .getPackageManager().getPackageInfo(targetPackage, 0);
    assertEquals(requiredArgument("icyExpectedVersion"), installed.versionName);
    assertEquals(Long.parseLong(requiredArgument("icyExpectedVersionCode")), installed.getLongVersionCode());
    assertNotNull(installed.applicationInfo);
    assertEquals("Final APK must remain non-debuggable", 0,
        installed.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE);
    assertAppVisible();
    if (!listenerEnabled()) {
      require(By.text("Allow Notification Access"));
      inScrollablePage(By.text("Open Notification Access"), true);
    } else {
      waitForPlayer();
    }
  }

  @Test public void notificationSetupAndSettingsBackWorkOnInstalledRelease() throws Exception {
    if (!listenerEnabled()) {
      require(By.text("Allow Notification Access"));
      inScrollablePage(By.text("How do I do that?"), true);
      inScrollablePage(By.text("Open Notification Access"), true).click();
      assertTrue("Notification-access action should open Android Settings",
          device.wait(Until.hasObject(By.pkg(tv ? "com.android.tv.settings" : "com.android.settings")), UI_TIMEOUT_MS));
      device.pressBack();
      inScrollablePage(By.text("Allow Notification Access"), false);
      if (!Boolean.parseBoolean(arguments.getString("icyAllowListenerGrant", "false"))) return;
      grantListenerOnOwnedEmulator();
      coldLaunch();
    }
    waitForPlayer();
    if (device.hasObject(By.text("Play something in Spotify"))) {
      if (tv) {
        device.pressDPadDown();
        device.pressDPadCenter();
      } else {
        require(By.text("Settings")).click();
      }
    } else if (tv) {
      openTvControls();
      device.pressDPadRight();
      device.pressDPadRight();
      device.pressDPadCenter();
    } else {
      require(By.desc("Open settings")).click();
    }
    require(By.desc("Back"));
    require(By.text("Settings"));
    if (!tv) {
      boolean github = targetPackage.endsWith(".github");
      BySelector edition = By.text((github ? "GitHub" : "Play Store") + " edition · "
          + requiredArgument("icyExpectedVersion") + " (build " + requiredArgument("icyExpectedVersionCode") + ")");
      inScrollablePage(edition, false);
      inScrollablePage(By.text("Timing"), true).click();
      inScrollablePage(By.text("Adjust timing"), true);
      inScrollablePage(By.text("Remember Bluetooth devices"), true);
      backToSettingsGrid(edition, "Remember Bluetooth devices");

      inScrollablePage(By.text("Overlay"), true).click();
      inScrollablePage(By.text("Lyrics overlay"), true);
      inScrollablePage(By.text("Enable lyrics overlay"), true);
      backToSettingsGrid(edition, "Enable lyrics overlay");

      if (github) {
        inScrollablePage(By.text("Android Auto"), true).click();
        inScrollablePage(By.text("Android Auto included"), true);
        inScrollablePage(By.text("Missing in car?"), true).click();
        inScrollablePage(By.text("Copy car check"), true);
        inScrollablePage(By.text("Hide setup"), false).click();
        inScrollablePage(By.text("Open passenger display"), true);
        inScrollablePage(By.text("Preview car screen"), false).click();
        require(By.textStartsWith("Car preview ·"));
        require(By.desc("Next fullscreen mode"));
        require(By.text("Close")).click();
        inScrollablePage(By.text("Android Auto included"), false);
        backToSettingsGrid(edition, "Android Auto included");
      } else {
        assertFalse(device.hasObject(By.text("Android Auto")));
        inScrollablePage(By.text("About"), true).click();
        String carNotice = "Android Auto is available in the GitHub edition.";
        inScrollablePage(By.text(carNotice), true);
        assertFalse(device.hasObject(By.text("Preview car screen")));
        backToSettingsGrid(edition, carNotice);
      }
    }
    device.pressBack();
    assertTrue("Back should dismiss the settings screen",
        device.wait(Until.gone(By.desc("Back")), UI_TIMEOUT_MS));
    waitForPlayer();
  }

  private void backToSettingsGrid(BySelector edition, String visibleCategoryContent) {
    device.pressBack();
    assertTrue("Back should close the settings category containing " + visibleCategoryContent,
        device.wait(Until.gone(By.text(visibleCategoryContent)), UI_TIMEOUT_MS));
    require(By.desc("Back"));
    require(By.text("Settings"));
    inScrollablePage(edition, false);
  }

  @Test public void onlyGithubResolvesFullPlayerAndNoChannelAdvertisesMediaBrowser() throws Exception {
    var pm = InstrumentationRegistry.getInstrumentation().getContext().getPackageManager();
    Intent car = new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.CAR_LAUNCHER")
        .setPackage(targetPackage);
    assertTrue(pm.queryIntentServices(
        new Intent("android.media.browse.MediaBrowserService").setPackage(targetPackage), 0).isEmpty());
    if (!targetPackage.endsWith(".github")) {
      assertTrue(pm.queryIntentActivities(car, 0).isEmpty());
      return;
    }
    assertEquals(1, pm.queryIntentActivities(car, 0).size());
    assertEquals(new ComponentName(targetPackage, "com.icy.lyrics.androidauto.IcyLyricsCarActivity"),
        car.resolveActivity(pm));
    String result = device.executeShellCommand("am start -W -a android.intent.action.MAIN"
        + " -c android.intent.category.CAR_LAUNCHER -p " + targetPackage);
    assertTrue(result, result.contains("IcyLyricsCarActivity"));
    assertAppVisible();
    if (!listenerEnabled()) {
      require(By.text("Open Icy Lyrics on your phone and allow notification access."));
    }
    assertFalse(device.hasObject(By.textStartsWith("Car preview ·")));
  }

  @Test public void tvDpadMediaControlsAndBackWorkWhenSpotifyIsPlaying() throws Exception {
    assumeTrue("TV-only remote-control smoke", tv);
    if (!listenerEnabled()) {
      assumeTrue("Permission changes require an explicit owned-emulator opt-in",
          Boolean.parseBoolean(arguments.getString("icyAllowListenerGrant", "false")));
      grantListenerOnOwnedEmulator();
      coldLaunch();
    }
    waitForPlayer();
    assumeTrue("Requires a real Spotify MediaSession; no test session is substituted",
        !device.hasObject(By.text("Play something in Spotify")));
    // A delay separates taps so they select views, not the double-tap track command.
    device.pressDPadLeft();
    SystemClock.sleep(500);
    device.pressDPadRight();
    SystemClock.sleep(500);
    openTvControls();
    device.pressDPadUp();
    device.pressDPadDown();
    require(By.desc("Previous track"));
    device.pressBack();
    assertTrue("Back should hide the TV media menu",
        device.wait(Until.gone(By.desc("Previous track")), UI_TIMEOUT_MS));
    assertAppVisible();
    openTvControls();
    device.pressDPadRight();
    device.pressDPadRight();
    device.pressDPadCenter();
    require(By.desc("Back"));
    require(By.text("Settings"));
    device.pressBack();
    assertTrue(device.wait(Until.gone(By.desc("Back")), UI_TIMEOUT_MS));
    assertAppVisible();
  }

  private void openTvControls() throws Exception {
    device.executeShellCommand("input keyevent --longpress 23");
    require(By.desc("Previous track"));
    require(By.desc("Open settings"));
  }

  private void waitForPlayer() {
    long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline) {
      if (device.hasObject(By.text("Play something in Spotify"))
          || device.hasObject(By.desc("Open settings"))
          || device.hasObject(By.desc("Album artwork"))) {
        assertAppVisible();
        return;
      }
      SystemClock.sleep(100);
    }
    throw new AssertionError("Release player did not settle after its startup animation");
  }

  private void coldLaunch() throws Exception {
    device.executeShellCommand("am force-stop " + targetPackage);
    String activity = tv ? "com.icy.lyrics.TvMainActivity" : "com.icy.lyrics.MainActivity";
    String result = device.executeShellCommand("am start -W -n " + targetPackage + "/" + activity);
    assertFalse("Activity launch failed: " + result, result.contains("Error:"));
    assertAppVisible();
  }

  private void assertAppVisible() {
    assertTrue("Installed release UI must be visible without a crash/ANR dialog",
        device.wait(Until.hasObject(By.pkg(targetPackage)), UI_TIMEOUT_MS));
    assertFalse("Crash dialog shown", device.hasObject(By.textContains("keeps stopping")));
    assertFalse("ANR dialog shown", device.hasObject(By.textContains("isn't responding")));
  }

  private UiObject2 require(BySelector selector) {
    UiObject2 object = device.wait(Until.findObject(selector), UI_TIMEOUT_MS);
    assertNotNull("Expected visible UI: " + selector, object);
    return object;
  }

  // On a short landscape phone the setup button is below the fold. Android
  // Settings can return us to that same scroll position. Keep TV on the D-pad.
  private UiObject2 inScrollablePage(BySelector selector, boolean down) {
    if (tv) return require(selector);
    for (int attempt = 0; attempt < 4; attempt++) {
      UiObject2 item = device.wait(Until.findObject(selector), 600);
      if (item != null && item.getVisibleBounds().height() > 0) {
        // Compose can publish bounds while the item is still moving.
        var bounds = item.getVisibleBounds();
        for (int i = 0; i < 8; i++) {
          SystemClock.sleep(150);
          item = device.findObject(selector);
          if (item == null) break;
          var next = item.getVisibleBounds();
          if (!next.isEmpty() && bounds.equals(next)) return item;
          bounds = next;
        }
      }
      int x = device.getDisplayWidth() / 2;
      int top = device.getDisplayHeight() / 4;
      int bottom = device.getDisplayHeight() * 3 / 4;
      device.swipe(x, down ? bottom : top, x, down ? top : bottom, 65);
      SystemClock.sleep(500);
    }
    return require(selector);
  }

  private boolean listenerEnabled() throws Exception {
    String enabled = device.executeShellCommand("settings get secure enabled_notification_listeners").trim();
    ComponentName expected = ComponentName.unflattenFromString(listenerComponent);
    for (String entry : enabled.split(":")) {
      // Android may store either package/.ShortClass or package/full.Class.
      if (expected.equals(ComponentName.unflattenFromString(entry.trim()))) return true;
    }
    return false;
  }

  private void awaitListenerEnabled(boolean expected, String failureMessage) throws Exception {
    long deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS;
    while (SystemClock.uptimeMillis() < deadline) {
      if (listenerEnabled() == expected) return;
      SystemClock.sleep(100);
    }
    assertEquals(failureMessage, expected, listenerEnabled());
  }

  private void grantListenerOnOwnedEmulator() throws Exception {
    assertTrue("Notification access may only be changed with explicit test opt-in",
        Boolean.parseBoolean(arguments.getString("icyAllowListenerGrant", "false")));
    assertTrue("Use a dedicated test emulator, never a personal phone",
        Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk_gphone")
            || Build.HARDWARE.equals("ranchu") || Build.HARDWARE.equals("goldfish"));
    if (!listenerEnabled()) {
      listenerGrantedByTest = true;
      device.executeShellCommand("cmd notification allow_listener " + listenerComponent);
      awaitListenerEnabled(true, "Notification access grant failed");
    }
  }

  private String requiredArgument(String name) {
    String value = arguments.getString(name);
    assertTrue("Missing instrumentation argument: " + name, value != null && !value.isBlank());
    return value;
  }
}
