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
 * Dual-tier GitHub Releases updater (exteins/dk4-android):
 * 1) Minor hot-patch ZIP (`dk4-hotpatch-*.zip` + `patch-meta.json`): applied instantly in-app
 *    with zero APK reinstall when `nativeAbiVersion <= HotPatchManager.NATIVE_ABI_VERSION`
 *    and installed APK >= `minApkVersion`.
 * 2) Major signed APK (`dk4-pk-*.apk`): atomic download to `cacheDir/updates/` + system installer,
 *    with upgrade-isolation fallback to `/releases/tags/v{minApkVersion}` if latest is hotpatch-only.
 */
object UpdateManager {

    private const val REPO_API_BASE = "https://api.github.com/repos/exteins/dk4-android/releases"
    private const val RELEASES_LATEST_API = "$REPO_API_BASE/latest"

    data class ReleaseInfo(
        val version: String,
        val tag: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long,
        val hotPatchUrl: String = "",
        val hotPatchName: String = "",
        val hotPatchSizeBytes: Long = -1L,
        val nativeAbiVersion: Int = HotPatchManager.NATIVE_ABI_VERSION,
        val minApkVersion: String = "0.0.0"
    ) {
        val hasApk: Boolean get() = apkUrl.isNotEmpty()
        val hasHotPatch: Boolean get() = hotPatchUrl.isNotEmpty()
    }

    fun currentVersionName(activity: Activity): String = HotPatchManager.currentApkVersion(activity)

    /** Clean up stale downloaded APKs, hot-patch ZIPs, and interrupted .part files on app start. */
    fun cleanupCachedUpdates(activity: Activity) {
        val dir = File(activity.cacheDir, "updates")
        if (!dir.isDirectory) return
        val effVer = HotPatchManager.effectiveVersion(activity)
        dir.listFiles()?.forEach { f ->
            if (f.name.endsWith(".part") || f.name.endsWith(".zip")) {
                f.delete()
            } else if (f.name.endsWith(".apk")) {
                val verMatch = Regex("""(\d+\.\d+\.\d+(?:\.\d+)?)""").find(f.name)?.groupValues?.get(1)
                if (verMatch == null || compareSemver(verMatch, effVer) <= 0) {
                    f.delete()
                }
            }
        }
    }

    /**
     * Checks GitHub Releases on a background thread.
     * @param silent If true, only notifies when a newer version or minor hot-patch is available.
     * @param onHotPatchApplied Optional UI-thread callback invoked immediately after a hot-patch activates.
     */
    fun checkForUpdate(
        activity: Activity,
        silent: Boolean,
        onHotPatchApplied: (() -> Unit)? = null
    ) {
        val apkVer = currentVersionName(activity)
        val effVer = HotPatchManager.effectiveVersion(activity)
        if (!silent) {
            Toast.makeText(activity, "업데이트 확인 중... (현재 v$effVer)", Toast.LENGTH_SHORT).show()
        }
        Thread {
            try {
                var release = fetchReleaseFromUrl(RELEASES_LATEST_API)
                if (release != null) {
                    val canHotPatch = release.hasHotPatch &&
                        release.nativeAbiVersion <= HotPatchManager.NATIVE_ABI_VERSION &&
                        compareSemver(apkVer, release.minApkVersion) >= 0

                    // Upgrade isolation guard: if latest is hotpatch-only and this APK is too old,
                    // fetch the base APK release v{minApkVersion} so old APKs never get stuck.
                    if (!canHotPatch && !release.hasApk && release.minApkVersion != "0.0.0") {
                        val baseRel = fetchReleaseFromUrl("$REPO_API_BASE/tags/v${release.minApkVersion}")
                        if (baseRel != null && baseRel.hasApk) {
                            release = baseRel
                        }
                    }
                }

                if (activity.isFinishing || activity.isDestroyed) return@Thread
                val resolved = release
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (resolved == null) {
                        if (!silent) {
                            Toast.makeText(activity, "릴리즈 정보를 찾을 수 없습니다", Toast.LENGTH_SHORT).show()
                        }
                        return@runOnUiThread
                    }
                    if (compareSemver(resolved.version, effVer) > 0) {
                        val useHotPatch = resolved.hasHotPatch &&
                            resolved.nativeAbiVersion <= HotPatchManager.NATIVE_ABI_VERSION &&
                            compareSemver(apkVer, resolved.minApkVersion) >= 0
                        if (useHotPatch) {
                            showHotPatchDialog(activity, effVer, resolved, onHotPatchApplied)
                        } else if (resolved.hasApk) {
                            showApkUpdateDialog(activity, effVer, resolved)
                        } else if (!silent) {
                            Toast.makeText(activity, "최신 버전입니다 (v$effVer)", Toast.LENGTH_SHORT).show()
                        }
                    } else if (!silent) {
                        Toast.makeText(activity, "최신 버전입니다 (v$effVer)", Toast.LENGTH_SHORT).show()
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

    private fun fetchReleaseFromUrl(apiUrl: String): ReleaseInfo? {
        val conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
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
            var ver = tag.removePrefix("patch-").removePrefix("v").removePrefix("V")
            val notes = json.optString("body", "").trim()
            val assets = json.optJSONArray("assets") ?: return null

            var apkUrl = ""
            var apkName = ""
            var apkSize = -1L
            var patchUrl = ""
            var patchName = ""
            var patchSize = -1L
            var metaUrl = ""

            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name", "")
                val url = a.optString("browser_download_url", "")
                val size = a.optLong("size", -1L)
                when {
                    name.endsWith(".apk", ignoreCase = true) && !name.contains("debug", ignoreCase = true) -> {
                        apkUrl = url; apkName = name; apkSize = size
                    }
                    name.contains("hotpatch", ignoreCase = true) && name.endsWith(".zip", ignoreCase = true) -> {
                        patchUrl = url; patchName = name; patchSize = size
                    }
                    name.equals("patch-meta.json", ignoreCase = true) -> {
                        metaUrl = url
                    }
                }
            }

            if (apkUrl.isEmpty() && patchUrl.isEmpty()) return null

            var nativeAbi = HotPatchManager.NATIVE_ABI_VERSION
            var minApk = "0.0.0"
            if (metaUrl.isNotEmpty()) {
                fetchJsonText(metaUrl)?.let { metaText ->
                    try {
                        val mj = JSONObject(metaText)
                        val pv = mj.optString("patchVersion", "").trim()
                        if (pv.isNotEmpty()) ver = pv
                        nativeAbi = mj.optInt("nativeAbiVersion", nativeAbi)
                        minApk = mj.optString("minApkVersion", minApk).trim().ifEmpty { "0.0.0" }
                    } catch (_: Exception) {}
                }
            }

            return ReleaseInfo(
                version = ver,
                tag = tag,
                notes = notes,
                apkUrl = apkUrl,
                apkName = apkName,
                apkSizeBytes = apkSize,
                hotPatchUrl = patchUrl,
                hotPatchName = patchName,
                hotPatchSizeBytes = patchSize,
                nativeAbiVersion = nativeAbi,
                minApkVersion = minApk
            )
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchJsonText(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 6000
            readTimeout = 6000
            setRequestProperty("User-Agent", "dk4-android-updater")
        }
        return try {
            if (conn.responseCode == 200) conn.inputStream.bufferedReader().use { it.readText() } else null
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        return if (bytes < 1024L * 1024L) {
            String.format("%.0f KB", bytes / 1024.0)
        } else {
            String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    private fun showHotPatchDialog(
        activity: Activity,
        currentVer: String,
        release: ReleaseInfo,
        onHotPatchApplied: (() -> Unit)?
    ) {
        val sizeStr = formatSize(release.hotPatchSizeBytes)
        val notesPreview = if (release.notes.length > 420) release.notes.take(420) + "..." else release.notes
        val msg = buildString {
            append("현재 버전: v$currentVer\n")
            append("최신 패치: v${release.version}")
            if (sizeStr.isNotEmpty()) append(" ($sizeStr · APK 재설치 없음)")
            if (notesPreview.isNotEmpty()) {
                append("\n\n")
                append(notesPreview)
            }
        }

        val builder = AlertDialog.Builder(activity)
            .setTitle("마이너 패치 적용 가능")
            .setMessage(msg)
            .setPositiveButton("패치 바로 적용") { _, _ ->
                downloadAndApplyHotPatch(activity, release, onHotPatchApplied)
            }
            .setNegativeButton("나중에", null)
        if (release.hasApk) {
            builder.setNeutralButton("전체 APK 설치") { _, _ ->
                downloadAndInstallApk(activity, release)
            }
        }
        builder.show()
    }

    private fun showApkUpdateDialog(activity: Activity, currentVer: String, release: ReleaseInfo) {
        val sizeStr = formatSize(release.apkSizeBytes)
        val notesPreview = if (release.notes.length > 420) release.notes.take(420) + "..." else release.notes
        val msg = buildString {
            append("현재 버전: v$currentVer\n")
            append("최신 버전: ${release.tag}")
            if (sizeStr.isNotEmpty()) append(" ($sizeStr)")
            if (notesPreview.isNotEmpty()) {
                append("\n\n")
                append(notesPreview)
            }
        }

        AlertDialog.Builder(activity)
            .setTitle("새 버전 APK 업데이트 가능")
            .setMessage(msg)
            .setPositiveButton("다운로드 및 설치") { _, _ ->
                downloadAndInstallApk(activity, release)
            }
            .setNegativeButton("나중에", null)
            .show()
    }

    private fun downloadAndApplyHotPatch(
        activity: Activity,
        release: ReleaseInfo,
        onHotPatchApplied: (() -> Unit)?
    ) {
        val d = activity.resources.displayMetrics.density
        val pad = (18 * d).toInt()
        val statusText = TextView(activity).apply {
            text = "패치 다운로드 준비 중..."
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
            .setTitle("마이너 패치 적용 (${release.tag})")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("취소") { _, _ -> cancelled = true }
            .create()
        dialog.show()

        Thread {
            val updatesDir = File(activity.cacheDir, "updates").apply { mkdirs() }
            val safeName = "dk4-hotpatch-${release.version}.zip"
            val partFile = File(updatesDir, "$safeName.part")
            val zipFile = File(updatesDir, safeName)
            var conn: HttpURLConnection? = null
            try {
                if (partFile.exists()) partFile.delete()
                conn = (URL(release.hotPatchUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 12000
                    readTimeout = 20000
                    setRequestProperty("User-Agent", "dk4-android-updater")
                }
                if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.hotPatchSizeBytes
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
                            if (now - lastUiUpdate >= 80L) {
                                lastUiUpdate = now
                                val pct = if (total > 0) ((received * 100L) / total).toInt().coerceIn(0, 100) else 0
                                safeRunUi(activity) {
                                    progressBar.isIndeterminate = total <= 0
                                    progressBar.progress = pct
                                    statusText.text = if (total > 0) {
                                        "${formatSize(received)} / ${formatSize(total)} ($pct%)"
                                    } else {
                                        "${formatSize(received)} 다운로드 중..."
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
                    throw Exception("패치 다운로드가 불완전합니다 ($received / $total bytes)")
                }
                if (zipFile.exists()) zipFile.delete()
                if (!partFile.renameTo(zipFile)) {
                    partFile.delete()
                    throw Exception("패치 파일 저장 실패")
                }

                safeRunUi(activity) {
                    progressBar.isIndeterminate = true
                    statusText.text = "패치 압축 해제 및 적용 중..."
                }
                val appliedVer = HotPatchManager.applyHotPatchZip(activity, zipFile)
                zipFile.delete()

                safeRunUi(activity) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    try { onHotPatchApplied?.invoke() } catch (_: Exception) {}
                    Toast.makeText(
                        activity,
                        "패치 적용 완료! (v$appliedVer · 즉시 반영됨)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                partFile.delete()
                zipFile.delete()
                safeRunUi(activity) {
                    try { dialog.dismiss() } catch (_: Exception) {}
                    Toast.makeText(
                        activity,
                        "패치 적용 실패: ${e.message ?: "오류"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    private fun downloadAndInstallApk(activity: Activity, release: ReleaseInfo) {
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
