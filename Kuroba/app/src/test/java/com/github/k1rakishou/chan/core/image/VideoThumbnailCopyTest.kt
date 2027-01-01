package com.github.k1rakishou.chan.core.image

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class VideoThumbnailCopyTest {
  @Test
  fun copiesSmallVideosAndLimitsLargeOnes() {
    val small = ByteArray(42) { 7 }
    val smallOutput = ByteArrayOutputStream()
    small.inputStream().use { it.copyVideoThumbnailTo(smallOutput) }
    assertEquals(42, smallOutput.size())

    val limit = 8 * 1024 * 1024
    val largeOutput = ByteArrayOutputStream()
    ByteArray(limit + 100).inputStream().use { it.copyVideoThumbnailTo(largeOutput) }
    assertEquals(limit, largeOutput.size())
  }
}
