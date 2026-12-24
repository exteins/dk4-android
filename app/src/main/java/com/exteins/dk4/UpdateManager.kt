package com.exteins.dk4

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app APK auto-updater backed by GitHub Releases (exteins/dk4-android).
 * Downloads signed release APKs atomically to cacheDir/updates/, cleans up stale files,
 * and launches the system package installer via ApkFileProvider.
 */
object UpdateManager {

    private const val RELEASES_API = "https://api.github.com/repos/exteins/dk4-android/releases/latest"

    data class ReleaseInfo(
        val version: String,
        val tag: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long
    )

    fun currentVersionName(activity: Activity): String {
        return try {
            @Suppress("DEPRECATION")
            activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "0.0.0"
        } catch (_: Exception) {
            "0.0.0"
        }
    }

    /** Clean up stale downloaded APKs and interrupted .part files on app start. */
    fun cleanupCachedUpdates(activity: Activity) {
        val dir = File(activity.cacheDir, "updates")
        if (!dir.isDirectory) return
        val curVer = currentVersionName(activity)
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part")) {
                f.delete()
            } else if (f.name.endsWith(".apk")) {
                val verMatch = Regex("""(\d+\.\d+\.\d+)""").find(f.name)?.groupValues?.get(1)
                if (verMatch == null || compareSemver(verMatch, curVer) <= 0) {
                    f.delete()
                }
            }
        }
    }

    /**
     * Checks GitHub Releases on a background thread.
     * @param silent If true, only notifies when a newer version is available.
     */
    fun checkForUpdate(activity: Activity, silent: Boolean) {
        val currentVer = currentVersionName(activity)
        if (!silent) {
            Toast.makeText(activity, "업데이트 확인 중... (현재 v$currentVer)", Toast.LENGTH_SHORT).show()
        }
        Thread {
            try {
                val release = fetchLatestRelease()
                if (activity.isFinishing || activity.isDestroyed) return@Thread
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (release == null) {
                        if (!silent) {
                            Toast.makeText(activity, "릴리즈 정보를 찾을 수 없습니다", Toast.LENGTH_SHORT).show()
                        }
                        return@runOnUiThread
                    }
                    if (compareSemver(release.version, currentVer) > 0) {
                        showUpdateDialog(activity, currentVer, release)
                    } else if (!silent) {
                        Toast.makeText(
                            activity,
                            "최신 버전입니다 (v$currentVer)",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: Exception) {
                if (!silent && !activity.isFinishing && !activity.isDestroyed) {
                    activity.runOnUiThread {
                        Toast.makeText(
                            activity,
                            "업데이트 확인 실패: ${e.message ?: "네트워크 오류"}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }.start()
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "dk4-android-updater")
        }
        try {
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            if (tag.isEmpty()) return null
            val ver = tag.removePrefix("v").removePrefix("V")
            val notes = json.optString("body", "").trim()
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true) && !name.contains("debug", ignoreCase = true)) {
                    return ReleaseInfo(
                        version = ver,
                        tag = tag,
                        notes = notes,
                        apkUrl = a.optString("browser_download_url", ""),
                        apkName = name,
                        apkSizeBytes = a.optLong("size", -1L)
                    )
                }
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun showUpdateDialog(activity: Activity, currentVer: String, release: ReleaseInfo) {
        val sizeMb = if (release.apkSizeBytes > 0) {
            String.format("%.1f MB", release.apkSizeBytes / (1024.0 * 1024.0))
        } else {
            ""
        }
        val notesPreview = if (release.notes.length > 420) {
            release.notes.take(420) + "..."
        } else {
            release.notes
        }
        val msg = buildString {
            append("현재 버전: v$currentVer\n")
            append("최신 버전: ${release.tag}")
            if (sizeMb.isNotEmpty()) append(" ($sizeMb)")
            if (notesPreview.isNotEmpty()) {
                append("\n\n")
                append(notesPreview)
            }
        }

        AlertDialog.Builder(activity)
            .setTitle("새 버전 업데이트 가능")
            .setMessage(msg)
            .setPositiveButton("다운로드 및 설치") { _, _ ->
                downloadAndInstall(activity, release)
            }
            .setNegativeButton("나중에", null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseInfo) {
        val d = activity.resources.displayMetrics.density
        val pad = (18 * d).toInt()
        val statusText = TextView(activity).apply {
            text = "APK 다운로드 준비 중..."
            textSize = 14f
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(statusText)
            addView(progressBar)
        }
        var cancelled = false
        val dialog = AlertDialog.Builder(activity)
            .setTitle("업데이트 다운로드 (${release.tag})")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("취소") { _, _ -> cancelled = true }
            .create()
        dialog.show()

        Thread {
            val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
            val safeFileName = "dk4-pk-${release.version}.apk"
            val partFile = File(updatesDir, "$safeFileName.part")
            val finalFile = File(updatesDir, safeFileName)
            var conn: HttpURLConnection? = null
            try {
                if (partFile.exists()) partFile.delete()
                conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 12000
                    readTimeout = 20000
                    setRequestProperty("User-Agent", "dk4-android-updater")
                }
                if (conn.responseCode != 200) {
                    throw Exception("HTTP ${conn.responseCode}")
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSizeBytes
                var received = 0L
                val buf = ByteArray(16 * 1024)
                var lastUiUpdate = 0L

                conn.inputStream.use { inp ->
                    FileOutputStream(partFile).use { out ->
                        while (!cancelled) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            received += n
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 100L) {
                                lastUiUpdate = now
                                val pct = if (total > 0) ((received * 100L) / total).toInt().coerceIn(0, 100) else 0
                                val mb = received / (1024.0 * 1024.0)
                                val totMb = if (total > 0) total / (1024.0 * 1024.0) else 0.0
                                safeRunUi(activity) {
                                    progressBar.isIndeterminate = total <= 0
                                    progressBar.progress = pct
                                    statusText.text = if (total > 0) {
                                        String.format("%.1f / %.1f MB (%d%%)", mb, totMb, pct)
                                    } else {
                                        String.format("%.1f MB 다운로드 중...", mb)
                                    }
                                }
                            }
                        }
                    }
                }

                if (cancelled) {
                    partFile.delete()
                    return@Thread
                }
                if (received <= 0L || (total > 0L && received < total)) {
                    partFile.delete()
                    throw Exception("다운로드가 불완전합니다 ($received / $total bytes)")
                }
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.delete()
                    throw Exception("APK 파일 저장 실패")
                }

                safeRunUi(activity) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    installApk(activity, finalFile)
                }
            } catch (e: Exception) {
                partFile.delete()
                safeRunUi(activity) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    Toast.makeText(
                        activity,
                        "업데이트 다운로드 실패: ${e.message ?: "오류"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun installApk(activity: Activity, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !activity.packageManager.canRequestPackageInstalls()
        ) {
            AlertDialog.Builder(activity)
                .setTitle("앱 설치 권한 필요")
                .setMessage("업데이트 APK를 설치하려면 '이 출처 허용' 권한을 켜주세요. 설정 후 다시 업데이트를 눌러주세요.")
                .setPositiveButton("설정 열기") { _, _ ->
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(intent)
                }
                .setNegativeButton("취소", null)
                .show()
            return
        }

        val uri = ApkFileProvider.uriForApk(apkFile.name)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, ApkFileProvider.APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, "설치 화면 열기 실패: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun safeRunUi(activity: Activity, block: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        try {
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    try { block() } catch (_: Exception) {}
                }
            }
        } catch (_: Exception) {}
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = a.split(".").map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val n = maxOf(pa.size, pb.size)
        for (i in 0 until n) {
            val va = if (i < pa.size) pa[i] else 0
            val vb = if (i < pb.size) pb[i] else 0
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
