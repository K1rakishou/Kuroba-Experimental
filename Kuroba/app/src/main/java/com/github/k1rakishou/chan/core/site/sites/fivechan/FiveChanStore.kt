package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.github.k1rakishou.chan.Chan
import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal object FiveChanStore {
  data class Board(val code: String, val address: String, val publicKey: String)

  private val application get() = Chan.getComponent().application
  private val preferences get() = application.getSharedPreferences("fivechan_posts", 0)
  private val directoryPrefs get() = application.getSharedPreferences("fivechan_directories", 0)
  private data class DirectoryState(val all: Map<String, Board>, val active: List<Board>)
  private val initial: DirectoryState by lazy {
    val saved = directoryPrefs.getString("state", null)?.let { raw -> runCatching {
      val state = JsonParser.parseString(raw).asJsonObject
      fun parse(obj: JsonObject) = Board(obj.get("code").asString, obj.get("address").asString, obj.get("publicKey").asString)
      DirectoryState(state.getAsJsonArray("all").map { parse(it.asJsonObject) }.associateBy { it.code },
        state.getAsJsonArray("active").map { parse(it.asJsonObject) })
    }.getOrNull() }
    if (saved != null) return@lazy saved
    application.assets.open("fivechan-directories.json").bufferedReader().use { reader ->
      val boards = JsonParser.parseReader(reader).asJsonArray.associate { entry ->
        val obj = entry.asJsonObject
        val board = Board(obj.get("code").asString, obj.get("address").asString, obj.get("publicKey").asString)
        board.code to board
      }
      DirectoryState(boards, boards.values.toList())
    }
  }
  @Volatile private var current: DirectoryState? = null
  val boards: Map<String, Board> get() = (current ?: initial).all
  val activeBoards: List<Board> get() = (current ?: initial).active

  @Synchronized fun updateDirectories(winners: List<Board>) {
    val all = boards.toMutableMap()
    val active = winners.map { winner ->
      val existing = all.values.firstOrNull {
        it.code.substringBefore('~') == winner.code && it.publicKey == winner.publicKey
      }
      val code = existing?.code ?: if (winner.code !in all) winner.code else "${winner.code}~${winner.publicKey}"
      winner.copy(code = code).also { all[code] = it }
    }
    fun array(items: Collection<Board>) = com.google.gson.JsonArray().apply {
      items.forEach { b -> add(JsonObject().apply {
        addProperty("code", b.code); addProperty("address", b.address); addProperty("publicKey", b.publicKey)
      }) }
    }
    val json = JsonObject().apply { add("all", array(all.values)); add("active", array(active)) }
    directoryPrefs.edit().putString("state", json.toString()).apply()
    current = DirectoryState(all, active)
  }

  fun resolveDirectory(code: String): String? = activeBoards.firstOrNull { it.code.substringBefore('~') == code }?.code
    ?: code.takeIf { it in boards }

  fun remember(board: String, number: Long, entry: JsonObject) {
    val cid = entry.getAsJsonObject("commentUpdate")?.get("cid")?.asString ?: return
    // Only the original post is needed to locate its current update after it leaves the catalog.
    val stored = entry.deepCopy()
    stored.getAsJsonObject("commentUpdate").remove("replies")
    preferences.edit().putString("$board:$number", stored.toString())
      .putString("cid:$cid", "$board:$number").apply()
  }

  fun entry(board: String, number: Long): JsonObject? = preferences.getString("$board:$number", null)
    ?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }

  fun markOwned(cid: String) { preferences.edit().putBoolean("owned:$cid", true).apply() }
  fun rememberUnnumbered(board: String, cid: String, pendingApproval: Boolean) {
    preferences.edit().putString("unnumbered:$cid", board)
      .putBoolean("pendingApproval:$cid", pendingApproval).commit()
  }
  fun isOwned(cid: String): Boolean = preferences.getBoolean("owned:$cid", false)
  fun ownedCids(): Set<String> = preferences.all.filter { (key, value) ->
    key.startsWith("owned:") && value == true
  }.keys.map { it.removePrefix("owned:") }.toSet()

  @Synchronized fun replaceOwnedCids(cids: Set<String>) {
    val edit = preferences.edit()
    ownedCids().forEach { edit.remove("owned:$it") }
    cids.forEach { edit.putBoolean("owned:$it", true) }
    check(edit.commit()) { "Could not restore 5chan ownership records" }
  }
  fun owns(post: com.github.k1rakishou.model.data.descriptor.PostDescriptor): Boolean {
    val cid = entry(post.boardDescriptor().boardCode, post.postNo)?.getAsJsonObject("commentUpdate")
      ?.get("cid")?.asString ?: return false
    return isOwned(cid)
  }

  fun find(cid: String): Pair<String, Long>? {
    val parts = preferences.getString("cid:$cid", null)?.split(':') ?: return null
    val number = parts.getOrNull(1)?.toLongOrNull() ?: return null
    return parts[0] to number
  }

  fun rememberThreadForCid(cid: String, board: String, thread: Long) {
    preferences.edit().putString("thread:$cid", "$board:$thread").apply()
  }

  fun threadForCid(cid: String): Pair<String, Long>? {
    val parts = preferences.getString("thread:$cid", null)?.split(':')
    val number = parts?.getOrNull(1)?.toLongOrNull() ?: return null
    return parts[0] to number
  }
}
