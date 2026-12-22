package com.icy.lyrics

import java.io.File
import java.util.Properties
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.NodeList

/** Manifest/source-set contracts complement the resolved-dependency Gradle guards. */
class PhoneDistributionContractTest {
  private val appDirectory = sequenceOf(File("."), File("app"), File("android-v2/app"))
    .firstOrNull { File(it, "src/main/AndroidManifest.xml").isFile }
    ?.canonicalFile ?: error("Could not locate the app source directory")

  @Test
  fun sharedPhoneManifestHasNoAndroidAutoEntryPoints() {
    val manifest = manifest(File(appDirectory, "src/main/AndroidManifest.xml"))
    val names = manifest.getElementsByTagName("*").elements()
      .map { it.androidAttribute("name") }
    assertFalse("android.intent.category.CAR_LAUNCHER" in names)
    assertFalse("android.media.browse.MediaBrowserService" in names)
    assertFalse("com.google.android.gms.car.application" in names)
    assertFalse("com.icy.lyrics.OPTIONAL_MIXED_MODE_PRESENTATION" in names)
    assertFalse(names.any { it.startsWith("com.icy.lyrics.androidauto.") })
  }

  @Test
  fun overlayAndCreatorAreSharedPhoneComponentsWithOneAppBrand() {
    val manifest = manifest(File(appDirectory, "src/main/AndroidManifest.xml"))
    val creator = manifest.getElementsByTagName("activity").elements()
      .single { it.androidAttribute("name") == ".creator.LyricCreatorActivity" }
    assertEquals("false", creator.androidAttribute("exported"))
    val overlay = manifest.getElementsByTagName("service").elements()
      .single { it.androidAttribute("name") == ".overlay.LyricsOverlayService" }
    assertEquals("false", overlay.androidAttribute("exported"))
    assertEquals("specialUse", overlay.androidAttribute("foregroundServiceType"))
    val permissions = manifest.getElementsByTagName("uses-permission").elements()
      .map { it.androidAttribute("name") }
    assertTrue("android.permission.SYSTEM_ALERT_WINDOW" in permissions)

    val strings = manifest(File(appDirectory, "src/main/res/values/strings.xml"))
    val appName = strings.getElementsByTagName("string").elements()
      .single { it.getAttribute("name") == "app_name" }
    assertEquals("Icy Lyrics", appName.textContent)

    // Neither channel may quietly remove or replace shared phone components.
    listOf("play", "github").forEach { flavor ->
      val flavorManifest = File(appDirectory, "src/$flavor/AndroidManifest.xml")
      if (flavorManifest.isFile) {
        val overrides = manifest(flavorManifest).getElementsByTagName("*").elements()
        assertFalse(overrides.any {
          it.androidAttribute("name") in setOf(
            ".creator.LyricCreatorActivity",
            "com.icy.lyrics.creator.LyricCreatorActivity",
            ".overlay.LyricsOverlayService",
            "com.icy.lyrics.overlay.LyricsOverlayService",
          )
        })
      }
    }
  }

  @Test
  fun githubOffersOnlyTheDedicatedFullScreenCarActivity() {
    val moduleDirectory = File(appDirectory.parentFile, "android-auto")
    val manifest = manifest(File(moduleDirectory, "src/main/AndroidManifest.xml"))
    val activity = manifest.getElementsByTagName("activity").elements().single()
    assertEquals("com.icy.lyrics.androidauto.IcyLyricsCarActivity", activity.androidAttribute("name"))
    assertEquals("true", activity.androidAttribute("exported"))
    assertEquals("true", activity.androidAttribute("canDisplayOnRemoteDevices"))
    assertEquals("true", activity.androidAttribute("resizeableActivity"))
    assertEquals("\${applicationId}.car", activity.androidAttribute("taskAffinity"))
    assertEquals("android.intent.action.MAIN",
      activity.getElementsByTagName("action").elements().single().androidAttribute("name"))
    assertEquals(setOf("android.intent.category.CAR_LAUNCHER", "android.intent.category.DEFAULT"),
      activity.getElementsByTagName("category").elements().map { it.androidAttribute("name") }.toSet())
    assertEquals(0, manifest.getElementsByTagName("service").length)
    assertFalse(manifest.getElementsByTagName("meta-data").elements().any {
      it.androidAttribute("name") == "com.google.android.gms.car.application"
    })
  }

  @Test
  fun compiledFlavorFlagAndPhoneVersionsMatchTheirDistribution() {
    assertEquals(BuildConfig.FLAVOR == "github", BuildConfig.ANDROID_AUTO_INCLUDED)
    if (BuildConfig.FLAVOR in setOf("play", "github")) {
      val release = Properties().apply {
        File(appDirectory.parentFile, "phone-release.properties").inputStream().use(::load)
      }
      assertEquals(release.getProperty("versionName"), BuildConfig.VERSION_NAME)
      assertEquals(release.getProperty("versionCode").toInt(), BuildConfig.VERSION_CODE)
      assertEquals(
        if (BuildConfig.FLAVOR == "github") "com.icy.lyrics.github" else "com.icy.lyrics",
        BuildConfig.APPLICATION_ID,
      )
    }
    if (BuildConfig.FLAVOR == "tv") {
      val release = Properties().apply {
        File(appDirectory.parentFile, "tv-release.properties").inputStream().use(::load)
      }
      assertEquals(release.getProperty("versionName"), BuildConfig.VERSION_NAME)
      assertEquals(release.getProperty("versionCode").toInt(), BuildConfig.VERSION_CODE)
    }
  }

  @Test
  fun phoneAndTvAllocateDistinctCodesAboveExistingUploads() {
    fun code(name: String) = Properties().apply {
      File(appDirectory.parentFile, name).inputStream().use(::load)
    }.getProperty("versionCode").toInt()
    val phone = code("phone-release.properties")
    val tv = code("tv-release.properties")
    assertTrue(phone > 11)
    assertTrue(tv > 11)
    assertTrue("TV and Play phones share an application ID and cannot reuse codes", phone != tv)
  }

  private fun manifest(file: File): Document = DocumentBuilderFactory.newInstance().apply {
    isNamespaceAware = true
    setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
    setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
    setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
  }.newDocumentBuilder().parse(file)

  private fun NodeList.elements(): List<Element> = (0 until length).map { item(it) as Element }

  private fun Element.androidAttribute(name: String): String =
    getAttributeNS("http://schemas.android.com/apk/res/android", name)
}
