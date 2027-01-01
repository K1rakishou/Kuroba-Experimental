package com.github.k1rakishou.chan.core.site.sites.fivechan

import com.github.k1rakishou.chan.Chan
import com.github.k1rakishou.chan.core.usecase.LoadBoardFlagsUseCase.FlagInfo
import com.google.gson.JsonObject
import org.json.JSONArray
import org.json.JSONObject

/** Only offers flags explicitly permitted by signed community challenge policies. */
internal object FiveChanFlags {
  private val prefs get() = Chan.getComponent().application.getSharedPreferences("fivechan_flags", 0)
  private const val DESCRIPTION = "Add verified flag assertions to Bitsocial comments."

  internal data class Policy(val index: Int, val families: Set<String>, val required: Boolean)

  internal fun policies(community: JsonObject): List<Policy> {
    val signed = community.getAsJsonObject("signature")?.getAsJsonArray("signedPropertyNames")
    if (signed?.any { it.asString == "challenges" } != true) return emptyList()
    val challenges = community.get("challenges")?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
    return challenges.mapIndexedNotNull { index, item -> runCatching {
      val challenge = item.asJsonObject
      if (challenge.get("type")?.asString != "url/iframe" ||
        challenge.get("description")?.asString != DESCRIPTION) return@runCatching null
      val options = challenge.getAsJsonObject("publicOptions") ?: return@runCatching null
      val families = options.get("allowedFlags").asString.split(',').map { it.trim().lowercase() }.toSet()
      val required = options.get("requireFlag").asString
      if (families.isEmpty() || !setOf("country", "pol", "pony").containsAll(families) ||
        required !in setOf("true", "false")) return@runCatching null
      Policy(index, families, required == "true")
    }.getOrNull() }.filterNotNull()
  }

  fun update(board: String, community: JsonObject) {
    val explicit = policies(community)
    val signed = community.getAsJsonObject("signature")?.getAsJsonArray("signedPropertyNames")
    val hasFlags = signed?.any { it.asString == "features" } == true &&
      community.getAsJsonObject("features")?.get("hasFlags")?.asBoolean == true
    val policies = if (explicit.isNotEmpty() || !hasFlags) explicit else {
      val families = when (board.substringBefore('~')) {
        "mlp" -> setOf("pony")
        "pol" -> setOf("country", "pol")
        else -> setOf("country")
      }
      listOf(Policy(-1, families, false))
    }
    val data = JSONArray()
    policies.forEach { policy ->
      data.put(JSONObject().put("index", policy.index).put("families", JSONArray(policy.families.toList()))
        .put("required", policy.required))
    }
    prefs.edit().putString("policy:$board", data.toString()).apply()
  }

  private fun policies(board: String): List<Policy> = runCatching {
    val array = JSONArray(prefs.getString("policy:$board", "[]"))
    (0 until array.length()).map { i ->
      val obj = array.getJSONObject(i)
      val families = obj.getJSONArray("families")
      Policy(obj.getInt("index"), (0 until families.length()).map { families.getString(it) }.toSet(), obj.getBoolean("required"))
    }
  }.getOrDefault(emptyList())

  fun options(board: String): List<FlagInfo> {
    val policies = policies(board)
    if (policies.isEmpty()) return emptyList()
    if (policies.singleOrNull()?.index == -1 && board.substringBefore('~') in setOf("bant", "int", "sp")) return emptyList()
    val families = policies.map { it.families }.reduce { a, b -> a intersect b }
    val result = mutableListOf<FlagInfo>()
    if (policies.none { it.required } &&
      !(policies.singleOrNull()?.index == -1 && families == setOf("country") ||
        policies.singleOrNull()?.index == -1 && board.substringBefore('~') == "pol")) result.add(FlagInfo("none", "None"))
    if ("country" in families) result.add(FlagInfo("country:auto", "Geographic location"))
    fiveChanFlagLabels.forEach { (key, label) ->
      if (key.substringBefore(':') in families) result.add(FlagInfo(key, label))
    }
    return result
  }

  fun selected(board: String): FlagInfo? = options(board).let { options ->
    val key = prefs.getString("selected:$board", null)
    options.firstOrNull { it.flagKey == key } ?: options.firstOrNull()
  }

  fun select(board: String, flag: FlagInfo) {
    if (options(board).any { it.flagKey == flag.flagKey }) prefs.edit().putString("selected:$board", flag.flagKey).apply()
  }

  fun applyTo(board: String, key: String, options: JSONObject) {
    val automatic = policies(board).singleOrNull()?.index == -1 && board.substringBefore('~') in setOf("bant", "int", "sp")
    val selected = if (automatic) "country:auto" else key
    if (selected.isEmpty() || selected == "none") return
    require(automatic || this.options(board).any { it.flagKey == selected }) { "This flag is no longer available on this board" }
    val family = selected.substringBefore(':')
    val code = selected.substringAfter(':')
    val text = "flag:$selected"
    options.put("flairs", JSONArray().put(JSONObject().put("type", family).put("code", code).put("text", text)))
    if (family == "country") {
      val answers = JSONObject()
      policies(board).filter { it.index >= 0 }.forEach { answers.put(it.index.toString(), "bitsocial-flags:5chan:$text") }
      if (answers.length() > 0) options.put("challengeRequest", JSONObject().put("challengeAnswers", answers))
    }
  }
}
