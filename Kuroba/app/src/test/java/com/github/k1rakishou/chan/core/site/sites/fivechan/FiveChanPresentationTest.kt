package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveChanPresentationTest {
  private fun json(value: String) = JsonParser.parseString(value).asJsonObject

  @Test
  fun namesAndRoles() {
    val post = json("""{"author":{"displayName":"Alice","address":"alice.bso"}}""")
    val roles = json("""{"alice.bso":{"role":"moderator"}}""")
    assertEquals("Alice", FiveChanPresentation.name(post))
    assertEquals("Board mod", FiveChanPresentation.badge(post, roles))
    assertNull(FiveChanPresentation.badge(post, null))
    assertEquals("5chan Dev", FiveChanPresentation.badge(
      json("""{"author":{"address":"rinse12.bso"}}"""), null))
    assertNull(FiveChanPresentation.name(json("""{"author":null}""")))
  }

  @Test
  fun flairsAndMalformedMetadata() {
    assertEquals(listOf(FiveChanPresentation.Flair("Artist", "🏷️")), FiveChanPresentation.flairs(
      json("""{"5chan":{"flag":{"text":"Artist"}}}""")))
    assertEquals(listOf(FiveChanPresentation.Flair("United States", "🇺🇸")), FiveChanPresentation.flairs(
      json("""{"5chan":{"flag":{"type":"country","code":"us"}}}""")))
    assertEquals(listOf(FiveChanPresentation.Flair("Builder", "🏷️")), FiveChanPresentation.flairs(
      json("""{"author":{"flairs":[{"text":"Old","expiresAt":1},{"text":"Builder"}]}}""")))
    assertTrue(FiveChanPresentation.flairs(json("""{"5chan":null,"author":null}""")).isEmpty())
  }

  @Test
  fun directMediaAndGallery() {
    val media = FiveChanPresentation.media(json("""{
      "link":"https://example.org/movie.webm",
      "linkHtmlTagName":"video",
      "gallery":[{"url":"https://example.org/a?format=png","htmlTagName":"img","width":42},
        {"url":"https://example.org/s.mp3","htmlTagName":"audio"}]
    }"""))
    assertEquals(3, media.size)
    assertTrue(media[0].playable)
    assertTrue(media[0].isVideo)
    assertNull(media[0].thumbnail)
    assertEquals("png", media[1].extension)
    assertEquals(42, media[1].width)
    assertTrue(media[2].playable)
    assertTrue(!media[2].isVideo)
  }

  @Test
  fun optionalMediaMetadata() {
    val media = FiveChanPresentation.media(json("""{"link":"https://example.org/a.png",
      "linkSize":1234,"linkMd5":"AAAAAAAAAAAAAAAAAAAAAA=="}""")).single()
    assertEquals(1234L, media.size)
    assertEquals("AAAAAAAAAAAAAAAAAAAAAA==", media.md5)
  }

  @Test
  fun rejectUnsafeAndMismatchedMedia() {
    val media = FiveChanPresentation.media(json("""{
      "link":"http://example.org/a.jpg",
      "gallery":[{"url":"https://user@example.org/a.jpg","htmlTagName":"img"},
        {"url":"https://example.org/a.jpg","htmlTagName":"video"},
        {"url":"https://example.org/page","htmlTagName":"iframe"}]
    }"""))
    assertTrue(media.isEmpty())
    assertTrue(FiveChanPresentation.media(json("""{"gallery":null}""")).isEmpty())
  }
}
