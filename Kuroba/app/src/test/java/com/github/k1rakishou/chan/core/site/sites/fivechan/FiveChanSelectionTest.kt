package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveChanSelectionTest {
  private fun json(value: String) = JsonParser.parseString(value).asJsonObject

  @Test fun eligibilityChecksSignedRecordFields() {
    val defaults = json("""{"features":{"pseudonymityMode":"per-post","safeForWork":true},"rules":["Rule"]}""")
    val valid = json("""{"features":{"pseudonymityMode":"per-post","safeForWork":true},"rules":["Rule","Extra"],"challenges":[{"pendingApproval":true}]}""")
    assertTrue(FiveChanSelection.eligible(valid, defaults))
    valid.getAsJsonObject("features").addProperty("maxReplyGalleryItems", 1)
    assertFalse(FiveChanSelection.eligible(valid, defaults))
    assertFalse(FiveChanSelection.eligible(json("{}"), defaults))
  }

  @Test fun crossBoardReferences() {
    val reference = FiveChanExternalQuote.parseText(">>>/biz/123")!!
    assertEquals(reference, FiveChanExternalQuote.parseLink(FiveChanExternalQuote.link(reference)))
    assertEquals(null, FiveChanExternalQuote.parseText(">>>/biz/")!!.target)
    assertNull(FiveChanExternalQuote.parseLink("https://evil.example/?kuroba_quote=biz%2F123"))
  }
}
