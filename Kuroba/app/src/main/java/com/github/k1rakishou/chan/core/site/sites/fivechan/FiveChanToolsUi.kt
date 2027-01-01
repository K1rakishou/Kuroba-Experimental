package com.github.k1rakishou.chan.core.site.sites.fivechan

import android.content.Context

internal object FiveChanToolsUi {
  fun identity(context: Context) {
    FiveChanUi.bind(context)
    FiveChanUi.activity()?.let(FiveChanIdentityUi::show)
  }
}
