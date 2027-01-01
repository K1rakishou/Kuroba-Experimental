package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.app.AlertDialog
import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.RenderProcessGoneDetail
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.FrameLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONArray
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

/** Runs the upstream PKC challenge exchange in a local, navigation-restricted WebView. */
internal class FiveChanPublisher {
  private val events = Channel<JSONObject>(Channel.UNLIMITED)
  private val iframeAnswers = Channel<JSONArray>(1)

  @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
  suspend fun publish(options: JSONObject): JSONObject = withContext(Dispatchers.Main.immediate) {
    val activity = FiveChanUi.activity() ?: error("No active activity for 5chan posting")
    val pending = activity.getSharedPreferences("fivechan_publishing", 0)
    val directoryOperation = options.optString("operation") in setOf("vote", "refreshVote", "tally", "tallies", "wallet")
    if (!directoryOperation && pending.contains("started")) {
      val proceed = suspendCancellableCoroutine<Boolean> { continuation ->
        val dialog = AlertDialog.Builder(activity).setTitle("Check previous 5chan publication")
          .setMessage("A previous publication may have reached the community. Check the thread before continuing to avoid a duplicate." +
            pending.getString("target", null)?.let { "\n\nTarget: $it" }.orEmpty())
          .setPositiveButton("Continue") { _, _ -> if (continuation.isActive) continuation.resume(true) }
          .setNegativeButton(android.R.string.cancel) { _, _ -> if (continuation.isActive) continuation.resume(false) }
          .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.show()
        continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
      }
      if (!proceed) error("Publication cancelled. Check the previous 5chan post first.")
    }
    val web = WebView(activity)
    var port: WebMessagePort? = null
    var rendererGone = false
    try {
      if (directoryOperation) FiveChanIdentity.read("voteKey")?.let { options.put("voteKey", it) }
      else FiveChanIdentity.read()?.let { options.put("privateKey", it) }
      val arguments = JSONObject.quote(options.toString())
      web.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
      }
      var started = false
      web.webViewClient = object : WebViewClient() {
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
          rendererGone = true
          events.trySend(JSONObject().put("event", "error").put("message",
            "5chan publisher stopped. Check the thread before retrying."))
          return true
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
          request.isForMainFrame || request.url.scheme != "https"

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
          val url = request.url
          if (url.host != HOST) return null
          if (url.path != "/fivechan-publisher.js") {
            return WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
          }
          return WebResourceResponse("application/javascript", "UTF-8", activity.assets.open("fivechan-publisher.js"))
        }

        override fun onPageFinished(view: WebView, url: String) {
          if (!started) {
            started = true
            val ports = view.createWebMessageChannel()
            port = ports[0]
            ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
              override fun onMessage(port: WebMessagePort, message: WebMessage) {
                val json = message.data ?: return
                if (json.length > 4_000_000) return
                val event = runCatching { JSONObject(json) }.getOrNull() ?: return
                if (event.optString("event") == "iframeAnswer") {
                  event.optJSONArray("answers")?.let { iframeAnswers.trySend(it) }
                } else events.trySend(event)
              }
            })
            view.postWebMessage(WebMessage("init", arrayOf(ports[1])), Uri.parse("https://$HOST"))
            // Persist before handing control to PKC. A process death can otherwise cause a duplicate retry.
            val target = listOfNotNull(
              options.optString("communityName").takeIf { it.isNotBlank() }
                ?: options.optString("communityPublicKey").takeIf { it.isNotBlank() },
              options.optString("commentCid").takeIf { it.isNotBlank() }
                ?: options.optString("parentCid").takeIf { it.isNotBlank() }
            ).joinToString(" / ")
            if (!directoryOperation) pending.edit().putLong("started", System.currentTimeMillis()).putString("target", target).commit()
            view.evaluateJavascript("startPublication(JSON.parse($arguments))", null)
          }
        }
      }
      val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1"><meta http-equiv="Content-Security-Policy" content="default-src 'none'; script-src 'self' 'unsafe-eval'; connect-src https: wss:; worker-src blob:; img-src data: blob:; style-src 'unsafe-inline'; frame-src https:"> <style>html,body{margin:0;width:100%;height:100%;background:white}</style><script src="/fivechan-publisher.js"></script></head><body></body></html>"""
      web.loadDataWithBaseURL("https://$HOST/", html, "text/html", "UTF-8", null)
      withTimeoutOrNull(if (options.optString("operation") == "tallies") 900_000 else 300_000) {
        while (true) {
          val event = events.receive()
          when (event.getString("event")) {
            "signer" -> FiveChanIdentity.save(event.getString("privateKey"))
            "voteSigner" -> FiveChanIdentity.save(event.getString("privateKey"), "voteKey")
            "challenge" -> {
              val answers = promptChallenges(web, event.getJSONObject("challenges"))
                ?: error("5chan challenge cancelled")
              web.evaluateJavascript("answerPublication(${answers})", null)
            }
            "published" -> {
              if (!directoryOperation) pending.edit().remove("started").remove("target").commit()
              return@withTimeoutOrNull event
            }
            "error" -> error(event.optString("message", "5chan publishing failed"))
          }
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
      } ?: error("5chan publishing timed out. Check the thread before retrying.")
    } finally {
      events.close()
      port?.close()
      if (!rendererGone) web.stopLoading()
      web.destroy()
    }
  }

  private suspend fun promptChallenges(web: WebView, challenges: JSONObject): JSONObject? {
    val answers = JSONObject()
    val indexes = challenges.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
    var position = 0
    while (position < indexes.size) {
      val index = indexes[position]
      val challenge = challenges.getJSONObject(index)
      val type = challenge.optString("type")
      val text = challenge.optString("challenge")
      if (type == "url/iframe") {
        val result = promptIframe(web, text) ?: return null
        val count = result.length().coerceAtLeast(1)
        require(count <= indexes.size - position) { "Invalid 5chan challenge answers" }
        repeat(count) { offset -> answers.put(indexes[position + offset], result.optString(offset, "")) }
        position += count
        continue
      }
      require(type == "text/plain" || type == "image/png") { "Unsupported 5chan challenge type: $type" }
      val answer = prompt(type, text) ?: return null
      answers.put(index, answer)
      position++
    }
    return answers
  }

  private suspend fun promptIframe(web: WebView, url: String): JSONArray? {
    val uri = runCatching { Uri.parse(url.replace("{userAddress}", "address")) }.getOrNull()
    require(uri?.scheme == "https" && !uri.host.isNullOrBlank() && uri.host != HOST && uri.userInfo == null) {
      "Invalid 5chan challenge URL"
    }
    val activity = FiveChanUi.activity() ?: return null
    val consent = suspendCancellableCoroutine<Boolean> { continuation ->
      val dialog = AlertDialog.Builder(activity).setTitle("5chan challenge")
        .setMessage("Open challenge from ${uri.host}?")
        .setPositiveButton("Open") { _, _ -> if (continuation.isActive) continuation.resume(true) }
        .setNegativeButton("Cancel") { _, _ -> if (continuation.isActive) continuation.resume(false) }
        .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }.show()
      continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
    }
    if (!consent) return null
    return coroutineScope {
      val completion = CompletableDeferred<JSONArray?>()
      val container = FrameLayout(activity)
      val height = (activity.resources.displayMetrics.heightPixels * 0.65).toInt()
      container.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)
      container.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
      val dialog = AlertDialog.Builder(activity).setTitle("5chan challenge").setView(container)
        .setPositiveButton("Finish") { _, _ -> completion.complete(JSONArray()) }
        .setNegativeButton("Cancel") { _, _ -> completion.complete(null) }
        .setOnCancelListener { completion.complete(null) }.show()
      val listener = launch { completion.complete(iframeAnswers.receive()) }
      try {
        web.evaluateJavascript("showChallengeFrame(${JSONObject.quote(url)})", null)
        completion.await()
      } finally {
        listener.cancel()
        dialog.dismiss()
        container.removeView(web)
        web.evaluateJavascript("hideChallengeFrame()", null)
      }
    }
  }

  private suspend fun prompt(type: String, text: String): String? = suspendCancellableCoroutine { continuation ->
    val activity = FiveChanUi.activity()
    if (activity == null || activity.isFinishing) {
      continuation.resume(null)
      return@suspendCancellableCoroutine
    }
    val input = EditText(activity).apply { hint = "Answer"; setSingleLine() }
    val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 16, 40, 0) }
    if (type == "image/png") {
      val encoded = text.substringAfter("base64,", text)
      require(encoded.length <= 2_000_000) { "5chan challenge image is too large" }
      val bytes = Base64.decode(encoded, Base64.DEFAULT)
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      require(bounds.outWidth in 1..4096 && bounds.outHeight in 1..4096) { "Invalid 5chan challenge image" }
      val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
      content.addView(ImageView(activity).apply { setImageBitmap(bitmap); adjustViewBounds = true })
    }
    content.addView(input)
    val dialog = AlertDialog.Builder(activity).setTitle("5chan challenge").setView(content)
      .apply { if (type == "text/plain") setMessage(text) }
      .setPositiveButton("Submit") { _, _ -> if (continuation.isActive) continuation.resume(input.text.toString()) }
      .setNegativeButton("Cancel") { _, _ -> if (continuation.isActive) continuation.resume(null) }
      .setOnCancelListener { if (continuation.isActive) continuation.resume(null) }.show()
    continuation.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
  }

  companion object { private const val HOST = "appassets.androidplatform.net" }
}

