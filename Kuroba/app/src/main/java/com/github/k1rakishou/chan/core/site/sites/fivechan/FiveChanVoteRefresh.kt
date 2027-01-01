package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.WeakHashMap

/** Optional ballot renewal runs only while the app is in the foreground. */
internal object FiveChanVoteRefresh {
  private val jobs = WeakHashMap<ComponentActivity, kotlinx.coroutines.Job>()
  private fun prefs(context: Context) = context.getSharedPreferences("fivechan_auto_votes", 0)

  fun enable(context: Context, code: String, key: String, block: Long) {
    prefs(context).edit().putString(code, JSONObject().put("key", key).put("block", block).toString()).apply()
  }
  fun disable(context: Context, code: String) { prefs(context).edit().remove(code).apply() }
  fun clear(context: Context) { prefs(context).edit().clear().apply() }

  @Synchronized fun start(activity: ComponentActivity) {
    if (jobs[activity]?.isActive == true) return
    jobs[activity] = activity.lifecycleScope.launch {
      activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        while (true) {
          for ((code, value) in prefs(activity).all) {
            val saved = runCatching { JSONObject(value as String) }.getOrNull() ?: continue
            try {
              val options = JSONObject().put("operation", "refreshVote").put("code", code)
                .put("publicKey", saved.getString("key")).put("blockNumber", saved.getLong("block"))
              val result = FiveChanPublisher().publish(options)
              if (result.optBoolean("refreshed")) enable(activity, code, saved.getString("key"), result.getLong("blockNumber"))
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) {
              com.github.k1rakishou.core_logger.Logger.w("FiveChan", "Ballot refresh failed for $code: ${e.message}")
            }
          }
          delay(15 * 60 * 1000L)
        }
      }
    }
  }
}
