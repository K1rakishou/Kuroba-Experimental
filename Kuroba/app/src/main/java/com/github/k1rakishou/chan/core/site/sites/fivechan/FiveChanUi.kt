package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/** UI host used only while a 5chan catalog or thread is bound. */
internal object FiveChanUi {
  @Volatile private var host: WeakReference<ComponentActivity>? = null

  fun sharePostReport(post: com.github.k1rakishou.model.data.descriptor.PostDescriptor) {
    val activity = activity() ?: return
    val board = post.boardDescriptor().boardCode
    val entry = FiveChanStore.entry(board, post.postNo) ?: return
    val cid = entry.getAsJsonObject("commentUpdate")?.get("cid")?.asString ?: return
    val input = android.widget.EditText(activity).apply {
      hint = "Reason for report"
      maxLines = 5
    }
    android.app.AlertDialog.Builder(activity)
      .setTitle("Share post report")
      .setMessage("5chan has no manual report endpoint. Choose a recipient in the share sheet.")
      .setView(input)
      .setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton("Share") { _, _ ->
        val report = "/${board.substringBefore('~')}/ #${post.postNo}\nCID: $cid\n" +
          "https://5chan.app/#/thread/$cid\n" + input.text.toString().trim()
        val send = android.content.Intent(android.content.Intent.ACTION_SEND)
          .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, report)
        activity.startActivity(android.content.Intent.createChooser(send, "Share post report"))
      }.show()
  }

  fun bind(context: Context) {
    var current = context
    while (current is ContextWrapper && current !is ComponentActivity) {
      val base = current.baseContext ?: break
      if (base === current) break
      current = base
    }
    if (current is ComponentActivity) {
      host = WeakReference(current)
      FiveChanVoteRefresh.start(current)
    }
  }

  fun activity(): ComponentActivity? = host?.get()?.takeIf {
    !it.isFinishing && !it.isDestroyed && it.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
  }

  suspend fun requestEdit(original: String): String? = withContext(Dispatchers.Main.immediate) {
    val activity = activity() ?: return@withContext null
    suspendCancellableCoroutine { continuation ->
      val input = android.widget.EditText(activity).apply { setText(original); setSelection(text.length) }
      val dialog = android.app.AlertDialog.Builder(activity)
        .setTitle(com.github.k1rakishou.chan.R.string.post_edit_fivechan).setView(input)
        .setNegativeButton(android.R.string.cancel) { _, _ -> if (continuation.isActive) continuation.resume(null) }
        .setPositiveButton(android.R.string.ok) { _, _ ->
          if (continuation.isActive) continuation.resume(input.text.toString())
        }
        .setOnCancelListener { if (continuation.isActive) continuation.resume(null) }.show()
      continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
    }
  }
}
