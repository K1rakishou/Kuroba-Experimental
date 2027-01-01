package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import okio.ByteString.Companion.decodeBase64
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest

/** Verifies the signed JSON fields using the PKC deterministic CBOR encoding. */
internal object FiveChanSignatures {
  private const val BASE58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"

  fun verify(record: JsonObject, communityKey: String, required: Set<String>): Boolean = try {
    val signature = record.getAsJsonObject("signature")
    require(signature.get("type").asString == "ed25519")
    val key = signature.get("publicKey").asString.decodeBase64()!!.toByteArray()
    require(key.size == 32 && peerId(key) == communityKey)
    val names = signature.getAsJsonArray("signedPropertyNames").map { it.asString }
    require(names.distinct().size == names.size && names.containsAll(required))
    val fields = JsonObject()
    for (name in names) {
      val value = record.get(name) ?: continue
      if (!value.isJsonNull) fields.add(name, value)
    }
    val verifier = EdDSAEngine(MessageDigest.getInstance("SHA-512"))
    verifier.initVerify(EdDSAPublicKey(EdDSAPublicKeySpec(key, EdDSANamedCurveTable.getByName("Ed25519"))))
    verifier.update(encode(fields))
    verifier.verify(signature.get("signature").asString.decodeBase64()!!.toByteArray())
  } catch (_: Exception) {
    false
  }

  private fun peerId(key: ByteArray): String {
    val bytes = byteArrayOf(0, 36, 8, 1, 18, 32) + key
    var value = BigInteger(1, bytes)
    val result = StringBuilder()
    val radix = BigInteger.valueOf(58)
    while (value.signum() > 0) {
      val parts = value.divideAndRemainder(radix)
      result.append(BASE58[parts[1].toInt()])
      value = parts[0]
    }
    repeat(bytes.takeWhile { it == 0.toByte() }.size) { result.append('1') }
    return result.reverse().toString()
  }

  // PKC records use JSON values, encoded with RFC 8949 deterministic ordering.
  internal fun encode(value: JsonElement): ByteArray {
    val out = ByteArrayOutputStream()
    fun header(major: Int, n: Long) {
      require(n >= 0)
      when {
        n < 24 -> out.write((major shl 5) or n.toInt())
        else -> {
          val count = when { n <= 0xff -> 1; n <= 0xffff -> 2; n <= 0xffffffffL -> 4; else -> 8 }
          out.write((major shl 5) or when (count) { 1 -> 24; 2 -> 25; 4 -> 26; else -> 27 })
          for (i in count - 1 downTo 0) out.write((n ushr (8 * i)).toInt() and 255)
        }
      }
    }
    fun string(text: String) {
      val bytes = text.toByteArray(Charsets.UTF_8)
      header(3, bytes.size.toLong())
      out.write(bytes)
    }
    fun bits(value: Long, count: Int) {
      for (i in count - 1 downTo 0) out.write((value ushr (8 * i)).toInt() and 255)
    }
    fun half(value: Float): Int? {
      val raw = value.toRawBits()
      val sign = (raw ushr 16) and 0x8000
      val exponent = ((raw ushr 23) and 255) - 127
      val mantissa = raw and 0x7fffff
      if (exponent in -14..15 && mantissa and 0x1fff == 0) {
        return sign or ((exponent + 15) shl 10) or (mantissa ushr 13)
      }
      if (exponent in -24..-15) {
        val shift = -exponent - 1
        val significand = mantissa or 0x800000
        if (significand and ((1 shl shift) - 1) == 0) return sign or (significand ushr shift)
      }
      return null
    }
    fun write(element: JsonElement) {
      when {
        element.isJsonNull -> out.write(0xf6)
        element.isJsonArray -> {
          header(4, element.asJsonArray.size().toLong())
          element.asJsonArray.forEach { write(it) }
        }
        element.isJsonObject -> {
          val entries = element.asJsonObject.entrySet().sortedWith { a, b ->
            val x = a.key.toByteArray(Charsets.UTF_8)
            val y = b.key.toByteArray(Charsets.UTF_8)
            if (x.size != y.size) x.size.compareTo(y.size) else {
              var result = 0
              for (i in x.indices) {
                result = (x[i].toInt() and 255).compareTo(y[i].toInt() and 255)
                if (result != 0) break
              }
              result
            }
          }
          header(5, entries.size.toLong())
          entries.forEach { (key, item) -> string(key); write(item) }
        }
        element.asJsonPrimitive.isString -> string(element.asString)
        element.asJsonPrimitive.isBoolean -> out.write(if (element.asBoolean) 0xf5 else 0xf4)
        else -> {
          val integer = runCatching { element.asBigDecimal.longValueExact() }.getOrNull()
          if (integer != null) {
            require(integer in -9007199254740991L..9007199254740991L)
            if (integer >= 0) header(0, integer) else header(1, -1 - integer)
          } else {
            val value = element.asDouble
            require(value.isFinite())
            val float = value.toFloat()
            val half = if (float.toDouble() == value) half(float) else null
            when {
              half != null -> { out.write(0xf9); bits(half.toLong(), 2) }
              float.toDouble() == value -> { out.write(0xfa); bits(float.toRawBits().toLong(), 4) }
              else -> { out.write(0xfb); bits(value.toRawBits(), 8) }
            }
          }
        }
      }
    }
    write(value)
    return out.toByteArray()
  }
}
