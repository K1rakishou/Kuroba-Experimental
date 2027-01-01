package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.EditText
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.github.k1rakishou.chan.ui.activity.StartActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

internal object FiveChanToolsUi {
  fun identity(context: Context) {
    FiveChanUi.bind(context)
    FiveChanUi.activity()?.let(FiveChanIdentityUi::show)
  }

  fun search(context: Context, client: OkHttpClient) {
    FiveChanUi.bind(context)
    val activity = FiveChanUi.activity() ?: return
    val index = FiveChanIndex(client)
    val input = EditText(activity).apply { hint = "Search 5chan"; filters = arrayOf(android.text.InputFilter.LengthFilter(200)) }
    fun error(e: Throwable) = Toast.makeText(activity, e.message ?: "5archive request failed", Toast.LENGTH_LONG).show()
    fun results(query: String, page: Int) {
      activity.lifecycleScope.launch {
        try {
          val result = index.search(query, page)
          if (activity.isFinishing) return@launch
          val labels = result.results.map { r ->
            "/${r.board}/ " + (r.title.ifBlank { r.excerpt }.ifBlank { r.cid })
          }.toTypedArray()
          val dialog = AlertDialog.Builder(activity).setTitle("5archive · Page $page · ${result.total} results")
            .setItems(labels) { _, indexInPage ->
              val cid = result.results[indexInPage].cid
              activity.lifecycleScope.launch {
                try {
                  val (board, _) = index.resolve(cid)
                  val url = "https://5chan.app/#/${board.substringBefore('~')}/thread/$cid"
                  activity.startActivity(Intent(activity, StartActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .setData(Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) { error(e) }
              }
            }.setNegativeButton(android.R.string.cancel, null)
          if (page > 1) dialog.setNeutralButton("Previous") { _, _ -> results(query, page - 1) }
          val next = page * 25 < result.total
          if (next) dialog.setPositiveButton("Next") { _, _ -> results(query, page + 1) }
          dialog.show()
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) { error(e) }
      }
    }
    AlertDialog.Builder(activity).setTitle("Search 5chan")
      .setMessage("Your query is sent to the public 5archive indexer, including NSFW results.")
      .setView(input).setNegativeButton(android.R.string.cancel, null)
      .setPositiveButton("Search") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { results(it, 1) } }.show()
  }
}
