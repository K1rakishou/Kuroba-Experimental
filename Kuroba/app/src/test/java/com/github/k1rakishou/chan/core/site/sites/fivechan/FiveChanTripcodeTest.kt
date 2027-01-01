package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FiveChanTripcodeTest {
  private val key = "11qYAYKxCrfVS_7TyWQHOg7hcvPapiMlrwIaaPcHURo"
  private val signature = "MpcrGzXi_8xYIeTgeiDHbRiGtpP5BnF6MycGHAsbHl0mVWnvF4IThqR_qT2ZpEfdi7hZ_E4sNEppdbMLBGUGBg"
  private val name = "Alice#tc1:n$key$signature"
  private fun comment() = JsonParser.parseString(
    """{"author":{"displayName":"$name"},"communityPublicKey":"board-key","timestamp":123,"content":"hello"}"""
  ).asJsonObject

  @Test fun verifiesOfficialFormatAndRejectsChangedFields() {
    val update = JsonParser.parseString("{}").asJsonObject
    val post = comment()
    assertEquals("Alice", FiveChanTripcode.name(name))
    assertEquals("!5yC92wjXoP", FiveChanTripcode.verify(post, update))
    post.addProperty("content", "changed")
    assertNull(FiveChanTripcode.verify(post, update))
    assertNull(FiveChanTripcode.verify(comment(), JsonParser.parseString("""{"edit":{"content":"changed"}}""").asJsonObject))
    assertNull(FiveChanTripcode.verify(comment(), JsonParser.parseString("""{"author":{"displayName":"Bob#tc1:n$key$signature"}}""").asJsonObject))
  }

  @Test fun rejectsSmallOrderKey() {
    val post = comment()
    post.getAsJsonObject("author").addProperty("displayName", "Alice#tc1:nA" + "A".repeat(42) + signature)
    assertNull(FiveChanTripcode.verify(post, JsonParser.parseString("{}").asJsonObject))
  }
}
