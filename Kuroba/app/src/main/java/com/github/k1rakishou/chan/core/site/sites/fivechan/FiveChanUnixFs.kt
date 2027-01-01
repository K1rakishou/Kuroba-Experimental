package com.github.k1rakishou.chan.core.site.sites.fivechan

import java.math.BigInteger
import java.security.MessageDigest

internal object FiveChanUnixFs {
  fun cid(bytes: ByteArray): String {
    fun varint(value: Int): ByteArray {
      var n = value
      val out = java.io.ByteArrayOutputStream()
      while (n >= 128) { out.write((n and 127) or 128); n = n ushr 7 }
      out.write(n)
      return out.toByteArray()
    }
    val data = byteArrayOf(8, 2, 18) + varint(bytes.size) + bytes + byteArrayOf(24) + varint(bytes.size)
    val node = byteArrayOf(10) + varint(data.size) + data
    val hash = byteArrayOf(0x12, 0x20) + MessageDigest.getInstance("SHA-256").digest(node)
    var n = BigInteger(1, hash)
    val result = StringBuilder()
    val alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    while (n.signum() > 0) {
      val parts = n.divideAndRemainder(BigInteger.valueOf(58))
      result.append(alphabet[parts[1].toInt()]); n = parts[0]
    }
    return result.reverse().toString()
  }


}
