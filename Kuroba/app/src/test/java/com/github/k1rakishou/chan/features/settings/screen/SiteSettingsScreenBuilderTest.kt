package com.github.k1rakishou.chan.features.settings.screen

import android.content.Context
import com.github.k1rakishou.chan.core.helper.DialogFactory
import com.github.k1rakishou.chan.core.manager.BoardManager
import com.github.k1rakishou.chan.core.manager.CompositeCatalogManager
import com.github.k1rakishou.chan.core.manager.SiteManager
import com.github.k1rakishou.chan.core.site.Site
import com.github.k1rakishou.chan.core.site.SiteConfiguration
import com.github.k1rakishou.chan.core.site.settings.SiteSettingsForUi
import com.github.k1rakishou.chan.features.settings.SettingsScreen
import com.github.k1rakishou.chan.features.settings.SettingsScreenKey
import com.github.k1rakishou.chan.ui.helper.AppResources
import com.github.k1rakishou.model.data.descriptor.SiteDescriptor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito

class SiteSettingsScreenBuilderTest {

  @Test
  fun `site link compose keys are unique across sites`() = runTest {
    val appResources = Mockito.mock(AppResources::class.java)
    Mockito.`when`(appResources.string(Mockito.anyInt())).thenReturn("title")

    val builder = SiteSettingsScreenBuilder(
      appResources = appResources,
      dialogFactory = Mockito.mock(DialogFactory::class.java),
      siteManager = Mockito.mock(SiteManager::class.java),
      boardManager = Mockito.mock(BoardManager::class.java),
      compositeCatalogManager = Mockito.mock(CompositeCatalogManager::class.java)
    )

    val keysBySite = mutableMapOf<String, Set<String>>()

    for (siteName in listOf("4chan", "Lainchan")) {
      val siteDescriptor = SiteDescriptor.create(siteName)
      val site = Mockito.mock(Site::class.java)
      Mockito.`when`(site.descriptor).thenReturn(siteDescriptor)
      Mockito.`when`(site.hasSiteFeature(SiteConfiguration.SiteFeature.Login)).thenReturn(true)
      Mockito.`when`(site.settingsForUi).thenReturn(SiteSettingsForUi())

      val settingsScreen = SettingsScreen(
        key = SettingsScreenKey.Site(siteDescriptor),
        title = siteName
      )

      builder.build(
        context = Mockito.mock(Context::class.java),
        site = site,
        settingActions = SettingActions(),
        settingsScreen = settingsScreen
      )

      keysBySite[siteName] = settingsScreen.groups
        .flatMap { group -> group.settings }
        .map { setting -> setting.rawKey() }
        .toSet()
    }

    assertEquals(
      setOf("setup_boards_4chan", "login_4chan"),
      keysBySite.getValue("4chan")
    )
    assertEquals(
      setOf("setup_boards_Lainchan", "login_Lainchan"),
      keysBySite.getValue("Lainchan")
    )

    val allKeys = keysBySite.values.flatten()
    assertEquals(allKeys.size, allKeys.toSet().size)
  }
}