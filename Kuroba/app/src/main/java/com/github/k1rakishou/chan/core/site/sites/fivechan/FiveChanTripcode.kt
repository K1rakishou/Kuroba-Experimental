package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonObject
import net.i2p.crypto.eddsa.EdDSAEngine
import net.i2p.crypto.eddsa.EdDSAPublicKey
import net.i2p.crypto.eddsa.spec.EdDSANamedCurveTable
import net.i2p.crypto.eddsa.spec.EdDSAPublicKeySpec
import java.math.BigInteger
import java.security.MessageDigest
import okio.ByteString.Companion.decodeBase64

/** Verifies the 5chan tc1 display-name proof against the displayed post fields. */
internal object FiveChanTripcode {
  private val proof = Regex("#tc1(?:\\.([1-9][0-9]?))?((?::[ns][A-Za-z0-9_-]{129}){1,2})$")
  private val entry = Regex(":([ns])([A-Za-z0-9_-]{43})([A-Za-z0-9_-]{86})")
  private val alphabet = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
  private val curve = EdDSANamedCurveTable.getByName("Ed25519")
  private val order = BigInteger("1000000000000000000000000000000014def9dea2f79cd65812631a5cf5d3ed", 16)

  fun name(raw: String): String = proof.find(raw)?.let { raw.substring(0, it.range.first) } ?: raw

  fun verify(comment: JsonObject, update: JsonObject): String? = runCatching {
    fun JsonObject.text(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
    val rawName = update.getAsJsonObject("author")?.text("displayName")
      ?: comment.getAsJsonObject("author")?.text("displayName") ?: return null
    val match = proof.find(rawName) ?: return null
    val entries = entry.findAll(match.groupValues[2]).toList()
    if (entries.size == 2 && (entries[0].groupValues[1] != "n" || entries[1].groupValues[1] != "s")) return null
    val name = rawName.substring(0, match.range.first)
    val nonce = match.groupValues[1].toIntOrNull() ?: 0
    val board = comment.text("communityPublicKey") ?: return null
    val timestamp = comment.get("timestamp")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong ?: return null
    val edit = update.getAsJsonObject("edit")
    val parent = comment.text("parentCid").orEmpty()
    val title = comment.text("title").orEmpty()
    val content = edit?.text("content") ?: comment.text("content").orEmpty()
    val link = comment.text("link").orEmpty()
    val gallery = comment.getAsJsonArray("gallery")?.map { item ->
      if (item.isJsonObject) item.asJsonObject.text("url").orEmpty() else ""
    }.orEmpty().filter { it.isNotEmpty() }
    val trips = StringBuilder()
    for (part in entries) {
      val kind = if (part.groupValues[1] == "n") "normal" else "secure"
      val key = part.groupValues[2].decodeBase64()?.toByteArray() ?: return null
      val sig = part.groupValues[3].decodeBase64()?.toByteArray() ?: return null
      if (key.size != 32 || sig.size != 64 || !validPoint(key) || !validPoint(sig.copyOfRange(0, 32))) return null
      if (BigInteger(1, sig.copyOfRange(32, 64).reversedArray()) >= order) return null
      val message = "[\"5chan-tripcode-v1\",${quote(kind)},$nonce,${quote(name)},${quote(board)}," +
        "${quote(parent)},${quote(if (parent.isEmpty()) "" else comment.text("postCid").orEmpty())}," +
        "$timestamp,${quote(title)},${quote(content)},${quote(link)},[" +
        gallery.joinToString(",") { quote(it) } + "]]"
      val verifier = EdDSAEngine(MessageDigest.getInstance("SHA-512"))
      verifier.initVerify(EdDSAPublicKey(EdDSAPublicKeySpec(key, curve)))
      verifier.update(message.toByteArray(Charsets.UTF_8))
      if (!verifier.verify(sig)) return null
      val hash = MessageDigest.getInstance("SHA-256").digest("5chan-tripcode-v1:$kind:".toByteArray() + key)
      var bits = 0
      var count = 0
      var chars = ""
      for (byte in hash) {
        bits = (bits shl 8) or (byte.toInt() and 255)
        count += 8
        while (count >= 6 && chars.length < 10) {
          count -= 6
          chars += alphabet[(bits shr count) and 63]
        }
        bits = bits and ((1 shl count) - 1)
        if (chars.length == 10) break
      }
      trips.append(if (kind == "secure") "!!" else "!").append(chars)
    }
    trips.toString().takeIf { it.isNotEmpty() }
  }.getOrNull()

  // Reject noncanonical encodings and small-order points before signature verification.
  private fun validPoint(bytes: ByteArray): Boolean = runCatching {
    val point = curve.curve.createPoint(bytes, false)
    if (!point.toByteArray().contentEquals(bytes)) return false
    val eight = point.dbl().toP3().dbl().toP3().dbl().toP3().toByteArray()
    !eight.contentEquals(ByteArray(32).also { it[0] = 1 })
  }.getOrDefault(false)

  // Match JSON.stringify for the string fields in the signed message.
  private fun quote(value: String): String = buildString {
    append('"')
    value.forEachIndexed { index, c ->
      when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\b' -> append("\\b")
        '\u000c' -> append("\\f")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c.code < 32 || (c.isHighSurrogate() && (index + 1 == value.length || !value[index + 1].isLowSurrogate())) ||
          (c.isLowSurrogate() && (index == 0 || !value[index - 1].isHighSurrogate()))) {
          append("\\u").append(c.code.toString(16).padStart(4, '0'))
        } else append(c)
      }
    }
    append('"')
  }
}
