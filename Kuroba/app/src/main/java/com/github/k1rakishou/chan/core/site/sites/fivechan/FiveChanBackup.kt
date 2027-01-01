package com.github.k1rakishou.chan.core.site.sites.fivechan

import java.security.SecureRandom
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Password-protected, portable identity envelope. The password is never persisted. */
internal object FiveChanBackup {
  private const val iterations = 600000
  private val random = SecureRandom()

  private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
    val spec = PBEKeySpec(password, salt, iterations, 256)
    return try {
      val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
      try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
    } finally { spec.clearPassword() }
  }

  fun encrypt(data: String, password: CharArray): String {
    require(password.size >= 10) { "Use a password of at least 10 characters" }
    val salt = ByteArray(16).also(random::nextBytes)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, key(password, salt))
    val encrypted = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
    return "5CB1." + (salt + cipher.iv + encrypted).toByteString().base64()
  }

  fun decrypt(value: String, password: CharArray): String {
    require(value.length <= 2_000_000 && value.startsWith("5CB1.")) { "Invalid 5chan backup" }
    val bytes = value.substring(5).decodeBase64()?.toByteArray() ?: error("Invalid 5chan backup")
    require(bytes.size >= 44) { "Invalid 5chan backup" }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, key(password, bytes.copyOfRange(0, 16)),
      GCMParameterSpec(128, bytes.copyOfRange(16, 28)))
    return cipher.doFinal(bytes, 28, bytes.size - 28).toString(Charsets.UTF_8)
  }
}
