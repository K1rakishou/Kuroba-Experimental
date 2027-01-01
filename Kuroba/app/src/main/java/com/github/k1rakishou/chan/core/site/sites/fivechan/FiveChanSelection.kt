package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigInteger
import java.util.concurrent.TimeUnit

/** Selects only from verified community records, with the official directory fallback order. */
internal object FiveChanSelection {
  private val developers = setOf("estebanabaroa.bso", "rinse12.bso", "bitsocialist.bso", "plebeius.bso")
  private val keyPattern = Regex("12D3KooW[1-9A-HJ-NP-Za-km-z]{44}")
  private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
  private fun JsonObject.arr(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
  private fun JsonObject.str(key: String) = get(key)?.takeUnless { it.isJsonNull }?.asString

  fun eligible(record: JsonObject, defaults: JsonObject): Boolean {
    val features = record.obj("features") ?: JsonObject()
    val required = defaults.obj("features") ?: JsonObject()
    if (required.str("pseudonymityMode") != null && features.str("pseudonymityMode") != required.str("pseudonymityMode")) return false
    if (required.has("safeForWork") && (features.get("safeForWork")?.asBoolean == true) != required.get("safeForWork").asBoolean) return false
    if (required.get("requirePostLinkIsMedia")?.asBoolean == true && features.get("requirePostLinkIsMedia")?.asBoolean != true) return false
    if (listOf("maxPostGalleryItems", "maxReplyGalleryItems").any { (features.get(it)?.asInt ?: 0) > 0 }) return false
    if (record.arr("challenges")?.any { it.isJsonObject && it.asJsonObject.get("pendingApproval")?.asBoolean == true } != true) return false
    val rules = defaults.arr("rules") ?: JsonArray()
    val actual = record.arr("rules") ?: JsonArray()
    return actual.size() >= rules.size() && (0 until rules.size()).all { actual[it].asString.trim() == rules[it].asString.trim() }
  }

  private fun record(client: OkHttpClient, key: String): JsonObject? {
    val http = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
    for (url in FiveChanNetwork.urls("ipns", key).take(2)) {
      val result = runCatching {
        http.newCall(Request.Builder().url(url).build()).execute().use { response ->
          check(response.isSuccessful)
          val source = requireNotNull(response.body).source()
          require(!source.request(16_000_001))
          val obj = JsonParser.parseString(source.readUtf8()).asJsonObject
          val required = mutableSetOf("updatedAt")
          for (field in listOf("features", "challenges", "rules")) if (obj.has(field)) required.add(field)
          require(FiveChanSignatures.verify(obj, key, required))
          val age = System.currentTimeMillis() / 1000 - obj.get("updatedAt").asLong
          require(age in -300..1800)
          obj
        }
      }.getOrNull()
      if (result != null) return result
    }
    return null
  }

  fun select(code: String, directory: JsonObject, defaults: JsonObject, tally: String?, client: OkHttpClient): FiveChanStore.Board? {
    val weights = runCatching {
      JsonParser.parseString(tally ?: "[]").asJsonArray.associate {
        val row = it.asJsonObject
        row.get("publicKey").asString to (row.get("weight").asString.toBigIntegerOrNull() ?: BigInteger.ZERO)
      }
    }.getOrDefault(emptyMap())
    val listed = directory.arr("boards")?.mapNotNull { item -> runCatching {
      val b = item.asJsonObject
      val key = b.str("publicKey") ?: error("Missing key")
      val address = b.str("address") ?: error("Missing address")
      require(keyPattern.matches(key) && Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,252}").matches(address))
      Triple(FiveChanStore.Board(code, address, key), b, weights[key] ?: BigInteger.ZERO)
    }.getOrNull() }.orEmpty()
    val listedKeys = listed.map { it.first.publicKey }.toSet()
    val nominated = weights.filter { (key, weight) -> key !in listedKeys && keyPattern.matches(key) && weight > BigInteger.ZERO }
      .map { (key, weight) ->
        Triple(FiveChanStore.Board(code, key, key), JsonObject(), weight)
      }
    val candidates = listed + nominated
    val hasVotes = weights.values.any { it > BigInteger.ZERO }
    val ranked = candidates.sortedWith(compareByDescending<Triple<FiveChanStore.Board, JsonObject, BigInteger>> { if (hasVotes) it.third else BigInteger.ZERO }
      .thenByDescending { if (hasVotes) 0L else it.second.get("score")?.asLong ?: 0L }
      .thenByDescending { it.second.str("owner") in developers }
      .thenBy { it.second.get("addedAt")?.asLong ?: Long.MAX_VALUE }
      .thenBy { it.first.address })
    var online: FiveChanStore.Board? = null
    for ((board, _, _) in ranked) {
      val community = record(client, board.publicKey) ?: continue
      if (online == null) online = board
      if (runCatching { eligible(community, defaults) }.getOrDefault(false)) return board
    }
    return online ?: ranked.firstOrNull()?.first
  }
}
