package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** The curated lists are trusted as directory nominations. Community records are still verified separately. */
internal object FiveChanDirectories {
  private val codePattern = Regex("[a-z0-9]{1,16}")
  private val keyPattern = Regex("12D3KooW[1-9A-HJ-NP-Za-km-z]{44}")
  private val addressPattern = Regex("[A-Za-z0-9][A-Za-z0-9.-]{0,252}")
  private val filePattern = Regex("5chan-([a-z0-9]{1,16})-directory\\.json")
  private val developers = setOf("estebanabaroa.bso", "rinse12.bso", "bitsocialist.bso", "plebeius.bso")

  internal fun winner(code: String, json: JsonObject): FiveChanStore.Board? {
    if (!codePattern.matches(code)) return null
    val boards = json.getAsJsonArray("boards") ?: return null
    val ranked = boards.mapNotNull { element ->
      runCatching {
        val b = element.asJsonObject
        val address = b.get("address").asString
        val key = b.get("publicKey").asString
        require(addressPattern.matches(address) && keyPattern.matches(key))
        val score = b.get("score")?.asLong ?: 0L
        val added = b.get("addedAt")?.asLong ?: Long.MAX_VALUE
        val owner = b.get("owner")?.asString
        Candidate(FiveChanStore.Board(code, address, key), score, added, owner in developers)
      }.getOrNull()
    }
    return ranked.sortedWith(compareByDescending<Candidate> { it.score }
      .thenByDescending { it.developer }.thenBy { it.added }.thenBy { it.board.address }).firstOrNull()?.board
  }

  private data class Candidate(val board: FiveChanStore.Board, val score: Long, val added: Long, val developer: Boolean)

  // Cache verified Git blobs individually, then publish the complete directory snapshot atomically.
  suspend fun refresh(client: OkHttpClient): List<FiveChanStore.Board> = withContext(Dispatchers.IO) {
    val http = client.newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
    val prefs = com.github.k1rakishou.chan.Chan.getComponent().application.getSharedPreferences("fivechan_directory_blobs", 0)
    val tree = JsonParser.parseString(get(http, "https://api.github.com/repos/bitsocialnet/lists/git/trees/master?recursive=1").toString(Charsets.UTF_8)).asJsonObject
    require(tree.get("truncated")?.asBoolean != true) { "Incomplete 5chan directory tree" }
    val defaultsPath = "5chan-directories/5chan-directories-defaults.json"
    val defaultsSha = tree.getAsJsonArray("tree").first { it.asJsonObject.get("path").asString == defaultsPath }
      .asJsonObject.get("sha").asString
    val defaultsBytes = get(http, "https://raw.githubusercontent.com/bitsocialnet/lists/master/$defaultsPath")
    require(gitBlob(defaultsBytes) == defaultsSha) { "Directory defaults changed during refresh" }
    val defaults = JsonParser.parseString(defaultsBytes.toString(Charsets.UTF_8)).asJsonObject.getAsJsonObject("directories")
    val files = tree.getAsJsonArray("tree").mapNotNull { item ->
      val obj = item.asJsonObject
      val path = obj.get("path").asString
      if (!path.startsWith("5chan-directories/")) return@mapNotNull null
      val code = filePattern.matchEntire(path.substringAfter('/'))?.groupValues?.get(1) ?: return@mapNotNull null
      Triple(code, path, obj.get("sha").asString)
    }
    require(files.isNotEmpty() && files.size <= 300) { "Invalid 5chan directory tree" }
    val semaphore = Semaphore(8)
    val boards = coroutineScope {
      files.map { (code, path, sha) ->
        async {
          semaphore.withPermit {
            val cached = prefs.getString(sha, null)
            val body = cached ?: run {
              val bytes = get(http, "https://raw.githubusercontent.com/bitsocialnet/lists/master/$path")
              require(gitBlob(bytes) == sha) { "5chan directory changed during refresh" }
              bytes.toString(Charsets.UTF_8).also { prefs.edit().putString(sha, it).apply() }
            }
            prefs.edit().putString("directory:$code", body).apply()
            val directory = JsonParser.parseString(body).asJsonObject
            val requirements = defaults?.getAsJsonObject(code) ?: JsonObject()
            FiveChanSelection.select(code, directory, requirements, prefs.getString("tally:$code", null), http)
          }
        }
      }.awaitAll().filterNotNull()
    }
    require(boards.isNotEmpty()) { "Empty 5chan directory" }
    boards
  }

  internal fun gitBlob(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8))
    return digest.digest(bytes).joinToString("") { "%02x".format(it) }
  }

  private fun get(http: OkHttpClient, url: String): ByteArray = http.newCall(Request.Builder().url(url).build()).execute().use { response ->
    check(response.isSuccessful) { "Directory server returned HTTP ${response.code}" }
    val source = requireNotNull(response.body).source()
    require(!source.request(8_000_001)) { "Directory response too large" }
    source.readByteArray()
  }
}
