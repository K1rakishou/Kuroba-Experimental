package com.github.k1rakishou.chan.core.site.sites.fivechan

import org.junit.Assert.assertEquals
import org.junit.Test

class FiveChanUnixFsTest {
  @Test
  fun verifiesMultiBlockCatalogPages() {
    val bytes = ByteArray(266580) { (it % 251).toByte() }
    assertEquals("QmP6HjFmkLYMYMKJ34Z5mK586GBmsUSF5rwUk8FcRBMFdy", FiveChanUnixFs.cid(bytes))
  }
}
