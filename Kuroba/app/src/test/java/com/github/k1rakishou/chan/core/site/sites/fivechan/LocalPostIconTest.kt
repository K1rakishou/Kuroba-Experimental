package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.github.k1rakishou.model.data.post.LocalPostIcon
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LocalPostIconTest {
  @Test
  fun localEmojiReferencesRemainDistinctAndNeverMatchRemoteHosts() {
    val country = LocalPostIcon.emoji("🇺🇸", "United States")
    val artist = LocalPostIcon.emoji("🏷️", "Artist")
    val builder = LocalPostIcon.emoji("🏷️", "Builder")
    assertEquals("🇺🇸", LocalPostIcon.symbol(country.iconUrl))
    assertEquals(false, artist.iconUrl == builder.iconUrl)
    assertFalse(LocalPostIcon.isLocal("https://example.org/emoji/tag".toHttpUrl()))
    assertNull(LocalPostIcon.symbol("https://post-icons.invalid/unknown".toHttpUrl()))
  }
}
