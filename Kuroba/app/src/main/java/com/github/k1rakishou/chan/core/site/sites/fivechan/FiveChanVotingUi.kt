package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.CheckBox
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONArray

internal object FiveChanVotingUi {
  fun stopRefresh(context: Context) {
    AlertDialog.Builder(context).setTitle("Stop automatic ballot refresh")
      .setMessage("Stop renewing all 5chan ballots on this device? Existing ballots will expire normally.")
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton("Stop") { _, _ -> FiveChanVoteRefresh.clear(context) }.show()
  }
  fun show(context: Context) {
    FiveChanUi.bind(context)
    val activity = FiveChanUi.activity() ?: return
    val prefs = activity.getSharedPreferences("fivechan_directory_blobs", 0)
    val codes = FiveChanStore.activeBoards.map { it.code.substringBefore('~') }.distinct().sorted()
    fun run(operation: String, code: String = "", key: String? = null, complete: (JSONObject) -> Unit) {
      activity.lifecycleScope.launch {
        try {
          val options = JSONObject().put("operation", operation).put("code", code)
          if (key != null) options.put("publicKey", key)
          complete(FiveChanPublisher().publish(options))
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) { Toast.makeText(activity, e.message ?: "Voting unavailable", Toast.LENGTH_LONG).show() }
      }
    }
    fun wallet() {
      run("wallet") { result ->
        AlertDialog.Builder(activity).setTitle("5chan voting wallet")
          .setMessage("Wallet address: ${result.optString("address")}\n\nVoting requires a 5chan Pass on this wallet.")
          .setPositiveButton(android.R.string.ok, null)
          .setNeutralButton("Import Pass") { _, _ ->
            val fields = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.VERTICAL }
            fun field(label: String) = EditText(activity).apply {
              hint = label
              inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
              fields.addView(this)
            }
            val token = field("Pass token")
            val pin = field("Pass PIN")
            AlertDialog.Builder(activity).setTitle("Import 5chan Pass")
              .setMessage("This replaces the voting wallet on this device. The token and PIN stay local.")
              .setView(fields).setNegativeButton(android.R.string.cancel, null)
              .setPositiveButton("Import") { _, _ ->
                activity.lifecycleScope.launch {
                  try {
                    val options = JSONObject().put("operation", "wallet")
                      .put("passToken", token.text.toString()).put("passPin", pin.text.toString())
                    val imported = FiveChanPublisher().publish(options)
                    FiveChanVoteRefresh.clear(activity)
                    Toast.makeText(activity, "Pass wallet: ${imported.getString("address")}", Toast.LENGTH_LONG).show()
                  } catch (cancelled: CancellationException) { throw cancelled }
                  catch (e: Exception) { Toast.makeText(activity, e.message ?: "Pass import failed", Toast.LENGTH_LONG).show() }
                }
              }.show()
          }
          .setNegativeButton("Import wallet") { _, _ ->
            val input = EditText(activity).apply {
              hint = "0x… private key"
              inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            AlertDialog.Builder(activity).setTitle("Import voting wallet")
              .setMessage("This key controls the wallet. Import only a key you intend to store on this device.")
              .setView(input).setNegativeButton(android.R.string.cancel, null)
              .setPositiveButton("Import") { _, _ ->
                val key = input.text.toString().trim()
                if (Regex("0x[0-9a-fA-F]{64}").matches(key)) {
                  AlertDialog.Builder(activity).setMessage("Replace the existing voting wallet?")
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton("Replace") { _, _ ->
                      runCatching {
                        FiveChanIdentity.save(key, "voteKey")
                        FiveChanVoteRefresh.clear(activity)
                      }.onSuccess { wallet() }
                        .onFailure { Toast.makeText(activity, "Could not save wallet", Toast.LENGTH_LONG).show() }
                    }.show()
                } else Toast.makeText(activity, "Invalid private key", Toast.LENGTH_LONG).show()
              }.show()
          }.show()
      }
    }
    fun choose(code: String) {
      val body = prefs.getString("directory:$code", null)
      val candidates = runCatching {
        val array = JSONObject(body ?: error("Refresh boards first")).getJSONArray("boards")
        (0 until array.length()).map { array.getJSONObject(it) }
      }.getOrElse { Toast.makeText(activity, "Refresh 5chan boards first", Toast.LENGTH_LONG).show(); return }
      val labels = (candidates.map { it.optString("address") } + "Nominate another community").toTypedArray()
      AlertDialog.Builder(activity).setTitle("/$code/ voting")
        .setItems(labels) { _, index ->
          if (index == candidates.size) {
            val input = EditText(activity).apply { hint = "Community public key" }
            AlertDialog.Builder(activity).setTitle("Nominate a community")
              .setView(input).setNegativeButton(android.R.string.cancel, null)
              .setPositiveButton("Continue") { _, _ ->
                val key = input.text.toString().trim()
                if (!Regex("12D3KooW[1-9A-HJ-NP-Za-km-z]{44}").matches(key)) {
                  Toast.makeText(activity, "Invalid community public key", Toast.LENGTH_LONG).show()
                } else AlertDialog.Builder(activity).setMessage("Sign and broadcast a public ballot for $key?")
                  .setNegativeButton(android.R.string.cancel, null)
                  .setPositiveButton("Vote") { _, _ ->
                    FiveChanVoteRefresh.disable(activity, code)
                    run("vote", code, key) { Toast.makeText(activity, "Ballot published", Toast.LENGTH_LONG).show() }
                  }.show()
              }.show()
            return@setItems
          }
          val candidate = candidates[index]
          val renew = CheckBox(activity).apply { text = "Refresh this ballot automatically while the app is open" }
          AlertDialog.Builder(activity).setTitle("Vote for ${candidate.optString("address")}?")
            .setMessage("This signs and broadcasts a public directory ballot using your Pass wallet.")
            .setView(renew)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Vote") { _, _ ->
              val key = candidate.getString("publicKey")
              FiveChanVoteRefresh.disable(activity, code)
              run("vote", code, key) {
                if (renew.isChecked) FiveChanVoteRefresh.enable(activity, code, key, it.getLong("blockNumber"))
                Toast.makeText(activity, "Ballot published", Toast.LENGTH_LONG).show()
              }
            }.show()
        }.setNeutralButton("Withdraw") { _, _ ->
          AlertDialog.Builder(activity).setMessage("Publish an empty ballot to withdraw your vote?")
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton("Withdraw") { _, _ ->
              FiveChanVoteRefresh.disable(activity, code)
              run("vote", code) {
              Toast.makeText(activity, "Withdrawal published", Toast.LENGTH_LONG).show()
            } }.show()
        }.setNegativeButton("Tally") { _, _ ->
          run("tally", code) { result ->
            val ranking = result.optJSONArray("ranking")
            if (result.optInt("chainId") == 1 && ranking != null) {
              prefs.edit().putString("tally:$code", ranking.toString()).apply()
            }
            AlertDialog.Builder(activity).setTitle("/$code/ tally")
              .setMessage((ranking?.toString(2) ?: "No tally available") + "\n\nRefresh 5chan boards to apply the cached tally.")
              .setPositiveButton(android.R.string.ok, null).show()
          }
        }.show()
    }
    fun refreshTallies() {
      AlertDialog.Builder(activity).setTitle("Refresh live directory tallies")
        .setMessage("This joins Bitsocial voting topics and may use significant network data. It can take several minutes.")
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton("Refresh") { _, _ ->
          val progress = AlertDialog.Builder(activity).setTitle("Refreshing 5chan tallies")
            .setMessage("Connecting to voting topics…").setNegativeButton(android.R.string.cancel, null).show()
          val job = activity.lifecycleScope.launch {
            try {
              val result = FiveChanPublisher().publish(JSONObject().put("operation", "tallies").put("codes", JSONArray(codes.toList())))
              val results = result.getJSONObject("results")
              val edit = prefs.edit()
              results.keys().forEach { code -> edit.putString("tally:$code", results.getJSONArray(code).toString()) }
              edit.apply()
              Toast.makeText(activity, "Updated ${results.length()} tallies. Refresh boards to apply them.", Toast.LENGTH_LONG).show()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { Toast.makeText(activity, e.message ?: "Tally refresh failed", Toast.LENGTH_LONG).show() }
            finally { progress.dismiss() }
          }
          progress.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener { job.cancel() }
          progress.setOnCancelListener { job.cancel() }
        }.show()
    }
    AlertDialog.Builder(activity).setTitle("5chan directory voting")
      .setItems(codes.map { "/$it/" }.toTypedArray()) { _, index -> choose(codes[index]) }
      .setNeutralButton("Voting wallet") { _, _ -> wallet() }
      .setPositiveButton("Refresh tallies") { _, _ -> refreshTallies() }
      .setNegativeButton(android.R.string.cancel, null).show()
  }
}
