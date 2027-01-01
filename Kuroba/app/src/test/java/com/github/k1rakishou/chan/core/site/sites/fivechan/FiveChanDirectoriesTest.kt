package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FiveChanDirectoriesTest {
  private val key = "12D3KooW" + "a".repeat(44)

  @Test fun `rank by score then developer then age then address`() {
    val json = JsonParser.parseString("""{"boards":[
      {"address":"first.bso","publicKey":"$key","score":2,"addedAt":1},
      {"address":"dev.bso","publicKey":"$key","score":2,"addedAt":9,"owner":"rinse12.bso"},
      {"address":"winner.bso","publicKey":"$key","score":3,"addedAt":20}
    ]}""").asJsonObject
    assertEquals("winner.bso", FiveChanDirectories.winner("biz", json)?.address)
    json.getAsJsonArray("boards").remove(2)
    assertEquals("dev.bso", FiveChanDirectories.winner("biz", json)?.address)
  }

  @Test fun `reject invalid candidates and codes`() {
    val json = JsonParser.parseString("""{"boards":[{"address":"bad/path","publicKey":"$key"}]}""").asJsonObject
    assertNull(FiveChanDirectories.winner("biz", json))
    assertNull(FiveChanDirectories.winner("../biz", json))
  }

  @Test fun `verify git blob hash`() {
    assertEquals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391", FiveChanDirectories.gitBlob(byteArrayOf()))
  }

  @Test fun `fallbacks preserve resource and reject unrelated hosts`() {
    val url = "https://ipfsgateway.xyz/ipfs/example/update?x=1".toHttpUrl()
    val alternates = FiveChanNetwork.fallbacks(url)
    assertEquals(2, alternates.size)
    alternates.forEach {
      assertEquals(url.encodedPath, it.encodedPath)
      assertEquals(url.encodedQuery, it.encodedQuery)
    }
    assertEquals(emptyList<Any>(), FiveChanNetwork.fallbacks("https://example.com/ipfs/example".toHttpUrl()))
  }
}
