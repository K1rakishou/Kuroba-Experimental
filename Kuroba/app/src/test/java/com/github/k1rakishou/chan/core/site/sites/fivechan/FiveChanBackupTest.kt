package com.github.k1rakishou.chan.core.site.sites.fivechan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FiveChanBackupTest {
  @Test fun encryptedRoundTripAndAuthentication() {
    val password = "a long backup password".toCharArray()
    val data = """{"key":"private material","owned":[]}"""
    val backup = FiveChanBackup.encrypt(data, password)
    assertTrue(!backup.contains("private material"))
    assertEquals(data, FiveChanBackup.decrypt(backup, password))
    assertTrue(runCatching { FiveChanBackup.decrypt(backup, "wrong password".toCharArray()) }.isFailure)
    val changed = backup.dropLast(4) + "AAAA"
    assertTrue(runCatching { FiveChanBackup.decrypt(changed, password) }.isFailure)
  }

  @Test fun rejectsShortPasswordAndInvalidEnvelope() {
    assertTrue(runCatching { FiveChanBackup.encrypt("data", "short".toCharArray()) }.isFailure)
    assertTrue(runCatching { FiveChanBackup.decrypt("invalid", "long password".toCharArray()) }.isFailure)
  }
}
