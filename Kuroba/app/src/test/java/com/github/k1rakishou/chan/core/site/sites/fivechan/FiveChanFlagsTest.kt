package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveChanFlagsTest {
  private fun json(s: String) = JsonParser.parseString(s).asJsonObject

  @Test
  fun acceptsOnlySignedValidPolicies() {
    val community = json("""{
      "signature":{"signedPropertyNames":["challenges"]},
      "challenges":[{"type":"text/plain"},{"type":"url/iframe",
        "description":"Add verified flag assertions to Bitsocial comments.",
        "publicOptions":{"allowedFlags":"country,pol","requireFlag":"true"}}]
    }""")
    assertEquals(listOf(FiveChanFlags.Policy(1, setOf("country", "pol"), true)), FiveChanFlags.policies(community))
    community.getAsJsonObject("signature").getAsJsonArray("signedPropertyNames").apply { remove(0) }
    assertTrue(FiveChanFlags.policies(community).isEmpty())
  }

  @Test
  fun rejectsUnknownFamilies() {
    assertTrue(FiveChanFlags.policies(json("""{
      "signature":{"signedPropertyNames":["challenges"]},
      "challenges":[{"type":"url/iframe","description":"Add verified flag assertions to Bitsocial comments.",
        "publicOptions":{"allowedFlags":"unknown","requireFlag":"false"}}]
    }""")).isEmpty())
  }
}
