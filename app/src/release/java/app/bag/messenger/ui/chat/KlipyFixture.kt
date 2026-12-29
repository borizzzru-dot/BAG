package app.bag.messenger.ui.chat

import android.content.Context

/** Production variants never contain or enable synthetic provider data. */
@Suppress("UNUSED_PARAMETER")
internal object KlipyFixture {
    fun key(ctx: Context): String? = null
    fun client(ctx: Context): KlipyClient? = null
}
