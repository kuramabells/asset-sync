package com.devsync.client

object SyncStatus {
    @Volatile var text: String = "Idle"
    @Volatile var listener: ((String) -> Unit)? = null
    @Volatile var persist: ((String) -> Unit)? = null

    fun set(s: String) {
        text = s
        persist?.invoke(s)
        listener?.invoke(s)
    }
}
