package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveChanSignaturesTest {
  // Signed with a deterministic test key using cborg and Node's Ed25519.
  private val key = "12D3KooWK99VoVxNE7XzyBwXEzW7xhK7Gpv85r9F3V3fyKSUKPH5"
  private val fixture = """
    {"posts":{"pages":{"active":{"comments":[{"comment":{"content":"Hello 🌍","timestamp":1700000000},
    "commentUpdate":{"number":42,"cid":"example","score":2.5,"ratio":0.123456789}}]}}},
    "updatedAt":1700000001,"postUpdates":{"3153600000":"folder"},"signature":{"type":"ed25519",
    "publicKey":"iojj3XQJ8ZX9UtstPLpdcspnCb8dlBIb83SIAbQPb1w=",
    "signature":"74CHHIIaearsT5jai4+W8xIveaojLkCfIIGF7yE6/iPoh4SE6ucSHApqcvhhJs5+N4Sssj0YsnsSV44PfY5PCQ==",
    "signedPropertyNames":["posts","updatedAt","postUpdates"]}}
  """.trimIndent()

  @Test
  fun `verify upstream CBOR encoding and pinned key`() {
    val record = JsonParser.parseString(fixture).asJsonObject
    val required = setOf("posts", "updatedAt", "postUpdates")
    assertTrue(FiveChanSignatures.verify(record, key, required))
    assertFalse(FiveChanSignatures.verify(record, key + "x", required))
    record.addProperty("updatedAt", 1700000002)
    assertFalse(FiveChanSignatures.verify(record, key, required))
  }

  @Test
  fun `reject unsigned required fields`() {
    val record = JsonParser.parseString(fixture).asJsonObject
    assertFalse(FiveChanSignatures.verify(record, key, setOf("missing")))
  }
}
