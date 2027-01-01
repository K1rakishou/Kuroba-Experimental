package com.github.k1rakishou.chan.core.site.sites.fivechan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FiveChanUrlTest {
  private val cid = "bafybeigdyrzt5sfp7udm7hu76uh7y26nf3efuylqabf3oclgtqy55fbzdi"

  @Test
  fun `parse hash router catalog and thread routes`() {
    assertEquals(FiveChanUrl.Catalog("biz"), FiveChanUrl.parse("https://5chan.app/#/biz"))
    assertEquals(FiveChanUrl.Catalog("music.bso"), FiveChanUrl.parse("https://5chan.app/#/music.bso/catalog"))
    assertEquals(FiveChanUrl.Thread("biz", cid), FiveChanUrl.parse("https://5chan.app/#/biz/thread/$cid?focus=1"))
    assertEquals(FiveChanUrl.Thread(null, cid), FiveChanUrl.parse("https://5chan.app/#/thread/$cid"))
  }

  @Test
  fun `parse path routes and preserve case sensitive identifiers`() {
    val legacyCid = "Qm" + "a".repeat(44)
    assertEquals(FiveChanUrl.Thread("music.bso", legacyCid),
      FiveChanUrl.parse("https://5chan.app/music.bso/thread/$legacyCid#section"))
  }

  @Test
  fun `reject other hosts malformed routes and encoded separators`() {
    listOf(
      "https://5chan.app.example/#/biz",
      "https://user@5chan.app/#/biz",
      "https://5chan.app:8443/#/biz",
      "https://5chan.app/#/biz/thread/not-a-cid",
      "https://5chan.app/#/biz%2Fother",
      "https://5chan.app/#/biz/thread/$cid/extra"
    ).forEach { assertNull(it, FiveChanUrl.parse(it)) }
  }
}
