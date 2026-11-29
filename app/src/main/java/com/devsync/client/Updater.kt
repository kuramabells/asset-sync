package com.devsync.client

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

object Updater {
    private const val RELEASE_API = "https://api.github.com/repos/kuramabells/asset-sync/releases/latest"
    private const val APK_URL = "https://github.com/kuramabells/asset-sync/releases/latest/download/devsync.apk"
    private val client = OkHttpClient()

    fun currentCode(ctx: Context): Long {
        return try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        } catch (_: Exception) { 0L }
    }

    fun checkAndUpdate(act: Activity, status: (String) -> Unit) {
        Thread {
            try {
                status("Checking for update...")
                val meta = client.newCall(Request.Builder().url(RELEASE_API).build()).execute().use { r ->
                    if (!r.isSuccessful) { status("Update check failed: HTTP ${r.code}"); return@Thread }
                    r.body?.string() ?: ""
                }
                val notes = JSONObject(meta).optString("body", "")
                val latest = Regex("vcode=(\\d+)").find(notes)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val cur = currentCode(act)
                if (latest <= cur) { status("Up to date (build $cur)."); return@Thread }
                status("Downloading build $latest...")
                val apk = client.newCall(Request.Builder().url(APK_URL).build()).execute().use { r ->
                    if (!r.isSuccessful) { status("Download failed: HTTP ${r.code}"); return@Thread }
                    r.body?.bytes() ?: ByteArray(0)
                }
                if (apk.isEmpty()) { status("Downloaded nothing."); return@Thread }
                if (Build.VERSION.SDK_INT >= 26 && !act.packageManager.canRequestPackageInstalls()) {
                    status("Turn on install permission, then tap update again.")
                    try {
                        act.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))
                        )
                    } catch (_: Exception) {}
                    return@Thread
                }
                status("Installing build $latest...")
                install(act, apk)
            } catch (e: Exception) {
                status("Update error: ${e.message}")
            }
        }.start()
    }

    private fun install(ctx: Context, apk: ByteArray) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        session.openWrite("devsync", 0, apk.size.toLong()).use { out ->
            out.write(apk)
            session.fsync(out)
        }
        val intent = Intent(ctx, MainActivity::class.java)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getActivity(ctx, sessionId, intent, flags)
        session.commit(pending.intentSender)
        session.close()
    }
}
