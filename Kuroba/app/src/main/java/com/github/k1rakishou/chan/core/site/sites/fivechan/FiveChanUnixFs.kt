package com.github.k1rakishou.chan.core.site.sites.fivechan

import java.math.BigInteger
import java.io.ByteArrayOutputStream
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
    fun field(tag: Int, value: ByteArray) = byteArrayOf(tag.toByte()) + varint(value.size) + value
    fun hash(node: ByteArray) = byteArrayOf(0x12, 0x20) + MessageDigest.getInstance("SHA-256").digest(node)
    fun leaf(data: ByteArray): ByteArray {
      val unixFs = byteArrayOf(8, 2) + field(18, data) + byteArrayOf(24) + varint(data.size)
      return field(10, unixFs)
    }
    val chunkSize = 262144
    // CIDv0 uses a balanced UnixFS DAG with non-raw leaves. The supported
    // catalog size fits in one parent node (at most 174 links).
    require(bytes.size <= chunkSize * 174) { "UnixFS file exceeds supported size" }
    val node = if (bytes.size <= chunkSize) {
      leaf(bytes)
    } else {
      val links = ByteArrayOutputStream()
      val unixFs = ByteArrayOutputStream().apply {
        write(byteArrayOf(8, 2, 24))
        write(varint(bytes.size))
      }
      for (offset in bytes.indices step chunkSize) {
        val chunk = bytes.copyOfRange(offset, minOf(offset + chunkSize, bytes.size))
        val child = leaf(chunk)
        val link = field(10, hash(child)) + field(18, byteArrayOf()) + byteArrayOf(24) + varint(child.size)
        links.write(field(18, link))
        unixFs.write(byteArrayOf(32) + varint(chunk.size))
      }
      // DAG-PB encodes links before data.
      links.toByteArray() + field(10, unixFs.toByteArray())
    }
    val hash = hash(node)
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
