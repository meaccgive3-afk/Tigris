package com.leslie.tvhome.cloud

import android.content.Context

/** Process-wide holder so the settings page and the keeper service share one connection. */
object CloudHub {
    @Volatile private var client: CloudClient? = null

    fun get(ctx: Context): CloudClient = client ?: synchronized(this) {
        client ?: CloudClient(ctx.applicationContext).also { client = it }
    }

    /** Called from the keeper service (also started at boot). Cheap when salOS Cloud is off or unpaired. */
    fun ensure(ctx: Context) {
        val store = CloudStore(ctx)
        if (store.enabled && store.hasToken()) get(ctx).start()
    }
}
