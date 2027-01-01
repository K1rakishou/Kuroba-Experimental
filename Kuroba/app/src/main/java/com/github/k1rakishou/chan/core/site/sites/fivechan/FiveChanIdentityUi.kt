package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.decodeBase64
import org.json.JSONArray
import org.json.JSONObject

internal object FiveChanIdentityUi {
  fun show(context: Context) {
    AlertDialog.Builder(context).setTitle("5chan identity")
      .setItems(arrayOf("Export encrypted backup", "Restore encrypted backup")) { _, which ->
        if (which == 0) password(context, true) { pass -> export(context, pass) }
        else restoreInput(context)
      }.setNegativeButton(android.R.string.cancel, null).show()
  }

  private fun password(context: Context, confirm: Boolean, action: (CharArray) -> Unit) {
    val layout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun field(hint: String) = EditText(context).apply {
      this.hint = hint
      inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
      layout.addView(this)
    }
    val first = field("Backup password")
    val second = if (confirm) field("Confirm password") else null
    AlertDialog.Builder(context).setTitle("Backup password").setView(layout)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton("Continue") { _, _ ->
        val value = first.text.toString()
        if (value.length < 10 || second != null && second.text.toString() != value) {
          message(context, "Use at least 10 characters and confirm the password.")
        } else action(value.toCharArray())
      }.show()
  }

  private fun runWork(context: Context, pass: CharArray, work: () -> String, done: (String) -> Unit) {
    val owner = context as? LifecycleOwner ?: run { pass.fill(0.toChar()); return }
    owner.lifecycleScope.launch {
      val result = try { withContext(Dispatchers.IO) { runCatching(work) } }
      finally { pass.fill(0.toChar()) }
      result.onSuccess(done).onFailure { message(context, "Backup operation failed. Check the password and backup.") }
    }
  }

  private fun export(context: Context, pass: CharArray) {
    runWork(context, pass, {
      val key = FiveChanIdentity.read()
      val voteKey = FiveChanIdentity.read("voteKey")
      require(key != null || voteKey != null) { "No 5chan identity yet" }
      val data = JSONObject().put("key", key ?: JSONObject.NULL).put("voteKey", voteKey ?: JSONObject.NULL)
        .put("owned", JSONArray(FiveChanStore.ownedCids().toList()))
      FiveChanBackup.encrypt(data.toString(), pass)
    }) { backup ->
      val output = EditText(context).apply { setText(backup); setSelectAllOnFocus(true) }
      AlertDialog.Builder(context).setTitle("Encrypted 5chan backup").setView(output)
        .setMessage("Save this text and your password in a safe place.")
        .setPositiveButton("Copy") { _, _ ->
          val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          clipboard.setPrimaryClip(ClipData.newPlainText("5chan encrypted backup", backup))
        }.setNegativeButton(android.R.string.cancel, null).show()
    }
  }

  private fun restoreInput(context: Context) {
    val input = EditText(context).apply { hint = "Paste encrypted backup" }
    AlertDialog.Builder(context).setTitle("Restore 5chan identity")
      .setMessage("Restoring replaces the current identity and its ownership records. Export it first if needed.")
      .setView(input).setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton("Continue") { _, _ ->
        val backup = input.text.toString().trim()
        password(context, false) { pass ->
          runWork(context, pass, {
            val data = JSONObject(FiveChanBackup.decrypt(backup, pass))
            val key = if (data.isNull("key")) null else data.getString("key")
            val voteKey = if (data.isNull("voteKey")) null else data.getString("voteKey")
            require(key == null || key.decodeBase64()?.size == 32) { "Invalid signing key" }
            require(voteKey == null || Regex("0x[0-9a-fA-F]{64}").matches(voteKey)) { "Invalid voting key" }
            require(key != null || voteKey != null)
            val array = data.getJSONArray("owned")
            require(array.length() <= 100000)
            val owned = (0 until array.length()).map { array.getString(it) }.toSet()
            require(owned.all { FiveChanUrl.parse("https://5chan.app/#/thread/$it") != null })
            // Store only after the entire envelope has been validated.
            if (key == null) FiveChanIdentity.remove("key") else FiveChanIdentity.save(key)
            if (voteKey == null) FiveChanIdentity.remove("voteKey") else FiveChanIdentity.save(voteKey, "voteKey")
            FiveChanVoteRefresh.clear(context)
            FiveChanStore.replaceOwnedCids(owned)
            "Identity restored"
          }) { message(context, it) }
        }
      }.show()
  }

  private fun message(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
}

