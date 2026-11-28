package com.devsync.client

object SyncStatus {
    @Volatile var text: String = "Idle"
    @Volatile var listener: ((String) -> Unit)? = null

    fun set(s: String) {
        text = s
        listener?.invoke(s)
    }
}
