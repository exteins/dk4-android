package com.exteins.dk4

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/**
 * Manages lightweight in-app GitHub hot-patches (fonts, rendering tuning, patch notes & data overlays)
 * with atomic staging/backup swap and automatic boot-marker crash rollback.
 */
object HotPatchManager {

    /**
     * Increment ONLY when the native C++ engine / JNI contract or host Kotlin UI changes
     * incompatibly with older APKs. Minor releases keeping the same NATIVE_ABI_VERSION
     * can be applied directly via lightweight hot-patch ZIPs without reinstalling the APK.
     */
    const val NATIVE_ABI_VERSION = 2

    const val FONT_REGULAR = "NanumBarunGothic.ttf"
    const val FONT_BOLD = "NanumBarunGothicBold.ttf"

    const val FONT_PRESET_HYBRID = 0 // 12px 픽셀정렬(Galmuri11) + 16px 고딕(NanumBarunGothic)
    const val FONT_PRESET_PIXEL = 1  // 전체 픽셀(Galmuri11)
    const val FONT_PRESET_GOTHIC = 2 // 전체 고딕(NanumBarunGothic)

    fun fontPresetLabel(preset: Int): String = when (preset) {
        FONT_PRESET_PIXEL -> "전체 픽셀"
        FONT_PRESET_GOTHIC -> "전체 고딕"
        else -> "하이브리드"
    }

    private fun rootDir(ctx: Context): File = File(ctx.filesDir, "hotpatch")
    private fun activeDir(ctx: Context): File = File(rootDir(ctx), "active")
    private fun backupDir(ctx: Context): File = File(rootDir(ctx), "backup")
    private fun stagingDir(ctx: Context): File = File(rootDir(ctx), "staging")
    private fun bootMarker(ctx: Context): File = File(rootDir(ctx), ".booting")

    /**
     * Call at the start of MainActivity.onCreate before loading game assets.
     * If a previous launch crashed while booting a newly applied hot-patch, rolls back automatically.
     * @return true if a crash rollback occurred.
     */
    fun onAppBootStart(ctx: Context): Boolean {
        val root = rootDir(ctx)
        val active = activeDir(ctx)
        val backup = backupDir(ctx)
        val marker = bootMarker(ctx)
        var rolledBack = false

        if (marker.exists()) {
            // Previous launch did not clear the boot marker -> rollback active hot-patch
            deleteRecursive(active)
            if (backup.isDirectory && File(backup, "patch-meta.json").isFile) {
                backup.renameTo(active)
            }
            marker.delete()
            rolledBack = true
        }

        // If the APK itself was upgraded past the active hot-patch version, discard stale hot-patch
        val apkVer = currentApkVersion(ctx)
        val patchVer = activePatchVersion(ctx)
        if (patchVer != null && UpdateManager.compareSemver(apkVer, patchVer) >= 0) {
            deleteRecursive(active)
            deleteRecursive(backup)
        }

        if (active.isDirectory && File(active, "patch-meta.json").isFile) {
            root.mkdirs()
            try { marker.writeText("1") } catch (_: Exception) {}
        }
        return rolledBack
    }

    /** Clear the crash-rollback boot marker once game & fonts have initialized cleanly. */
    fun onAppBootSucceeded(ctx: Context) {
        try { bootMarker(ctx).delete() } catch (_: Exception) {}
    }

    fun currentApkVersion(ctx: Context): String {
        return try {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0.0.0"
        } catch (_: Exception) {
            "0.0.0"
        }
    }

    fun activePatchVersion(ctx: Context): String? {
        val meta = File(activeDir(ctx), "patch-meta.json")
        if (!meta.isFile) return null
        return try {
            val json = JSONObject(meta.readText(Charsets.UTF_8))
            val abi = json.optInt("nativeAbiVersion", NATIVE_ABI_VERSION)
            if (abi > NATIVE_ABI_VERSION) return null
            json.optString("patchVersion", "").trim().ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    /** Effective installed version = max(APK version, active hot-patch version). */
    fun effectiveVersion(ctx: Context): String {
        val apkVer = currentApkVersion(ctx)
        val patchVer = activePatchVersion(ctx) ?: return apkVer
        return if (UpdateManager.compareSemver(patchVer, apkVer) > 0) patchVer else apkVer
    }

    /** Load font bytes from active hot-patch first, falling back to bundled APK assets. */
    fun loadFontBytes(ctx: Context, fileName: String): ByteArray? {
        val patched = File(File(activeDir(ctx), "fonts"), fileName)
        if (patched.isFile && patched.length() > 64L) {
            try { return patched.readBytes() } catch (_: Exception) {}
        }
        return try {
            ctx.assets.open("fonts/$fileName").use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Load fonts and apply font preset + remaster_patch.json tuning into native engine.
     * Safe to call on game start, right after hot-patch, or when switching font presets in ⚙ 메뉴!
     */
    fun applyFontsAndTuning(ctx: Context, preset: Int = FONT_PRESET_HYBRID) {
        val regBytes = loadFontBytes(ctx, FONT_REGULAR)
        val boldBytes = loadFontBytes(ctx, FONT_BOLD)

        when (preset) {
            FONT_PRESET_PIXEL -> {
                (boldBytes ?: regBytes)?.let {
                    NativeBridge.nativeLoadFont(it)
                    NativeBridge.nativeLoadBoldFont(it)
                }
                NativeBridge.nativeSetFontTuning(
                    boldMaxPx = 32,
                    smallScale = 1.16667f,
                    largeScale = 1.16667f,
                    gammaSmall = 1.00f,
                    gammaLarge = 1.00f,
                    solidCutSmall = 160,
                    ckeyThreshold = 128
                )
            }
            FONT_PRESET_GOTHIC -> {
                regBytes?.let { NativeBridge.nativeLoadFont(it) }
                boldBytes?.let { NativeBridge.nativeLoadBoldFont(it) }
                NativeBridge.nativeSetFontTuning(
                    boldMaxPx = 0,
                    smallScale = 0.94f,
                    largeScale = 0.98f,
                    gammaSmall = 0.45f,
                    gammaLarge = 0.68f,
                    solidCutSmall = 120,
                    ckeyThreshold = 64
                )
            }
            else -> {
                regBytes?.let { NativeBridge.nativeLoadFont(it) }
                boldBytes?.let { NativeBridge.nativeLoadBoldFont(it) }
                val cfgText = readPatchText(ctx, "remaster_patch.json")
                if (cfgText != null) {
                    try {
                        val root = JSONObject(cfgText)
                        val font = root.optJSONObject("font") ?: root
                        NativeBridge.nativeSetFontTuning(
                            boldMaxPx = font.optInt("boldMaxPx", 14),
                            smallScale = font.optDouble("smallScale", 1.16667).toFloat(),
                            largeScale = font.optDouble("largeScale", 0.96).toFloat(),
                            gammaSmall = font.optDouble("gammaSmall", 1.00).toFloat(),
                            gammaLarge = font.optDouble("gammaLarge", 0.70).toFloat(),
                            solidCutSmall = font.optInt("solidCutSmall", 160),
                            ckeyThreshold = font.optInt("ckeyThreshold", 128)
                        )
                    } catch (_: Exception) {}
                }
            }
        }
    }

    /** Optional live release-notes entries distributed inside a hot-patch. */
    fun loadHotPatchReleaseNotes(ctx: Context): List<ReleaseNotes.VersionEntry> {
        val text = readPatchText(ctx, "release_notes.json") ?: return emptyList()
        val out = mutableListOf<ReleaseNotes.VersionEntry>()
        try {
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ver = obj.optString("version", "").trim()
                if (ver.isEmpty()) continue
                val date = obj.optString("date", "")
                val title = obj.optString("title", "마이너 패치")
                val itemsArr = obj.optJSONArray("items")
                val items = mutableListOf<String>()
                if (itemsArr != null) {
                    for (j in 0 until itemsArr.length()) {
                        val s = itemsArr.optString(j, "").trim()
                        if (s.isNotEmpty()) items.add(s)
                    }
                }
                if (items.isNotEmpty()) {
                    out.add(ReleaseNotes.VersionEntry(ver, date, title, items))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun readPatchText(ctx: Context, relPath: String): String? {
        val patched = File(activeDir(ctx), relPath)
        if (patched.isFile && patched.length() > 0L) {
            try { return patched.readText(Charsets.UTF_8) } catch (_: Exception) {}
        }
        return try {
            ctx.assets.open("hotpatch/$relPath").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Atomically extract and activate a downloaded hot-patch ZIP.
     * Preserves backupDir until staging swap succeeds, restoring on any failure.
     */
    fun applyHotPatchZip(ctx: Context, zipFile: File): String {
        val root = rootDir(ctx).apply { mkdirs() }
        val staging = stagingDir(ctx)
        val active = activeDir(ctx)
        val backup = backupDir(ctx)
        var movedActiveToBackup = false

        try {
            deleteRecursive(staging)
            staging.mkdirs()
            val stagingCanon = staging.canonicalPath + File.separator

            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.isEmpty() || name.contains("..")) {
                        throw IllegalArgumentException("잘못된 패치 경로: $name")
                    }
                    val outFile = File(staging, name)
                    if (!outFile.canonicalPath.startsWith(stagingCanon)) {
                        throw IllegalArgumentException("패치 경로 검증 실패: $name")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val n = zis.read(buf)
                                if (n < 0) break
                                fos.write(buf, 0, n)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            // Validate patch-meta.json before touching active/
            val metaFile = File(staging, "patch-meta.json")
            if (!metaFile.isFile) {
                throw IllegalStateException("patch-meta.json이 없는 패치 파일입니다")
            }
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            val patchVer = meta.optString("patchVersion", "").trim()
            val reqAbi = meta.optInt("nativeAbiVersion", NATIVE_ABI_VERSION)
            if (patchVer.isEmpty()) {
                throw IllegalStateException("패치 버전 정보가 비어 있습니다")
            }
            if (reqAbi > NATIVE_ABI_VERSION) {
                throw IllegalStateException("이 패치는 새 APK 업데이트가 필요합니다 (ABI $reqAbi > $NATIVE_ABI_VERSION)")
            }

            // Carry forward existing active fonts if this minor patch only updated JSON configs!
            val prevFonts = File(active, "fonts")
            val nextFonts = File(staging, "fonts")
            if (prevFonts.isDirectory && !nextFonts.exists()) {
                copyDirRecursive(prevFonts, nextFonts)
            }

            // Atomic swap: active -> backup, then staging -> active
            if (active.exists()) {
                deleteRecursive(backup)
                if (!active.renameTo(backup)) {
                    throw IllegalStateException("기존 패치 백업 실패")
                }
                movedActiveToBackup = true
            }
            if (!staging.renameTo(active)) {
                throw IllegalStateException("새 패치 활성화 실패")
            }

            // Mark boot marker briefly? No — caller applies live immediately; write & clear cleanly on next restart.
            return patchVer
        } catch (e: Exception) {
            if (movedActiveToBackup && !active.exists() && backup.exists()) {
                backup.renameTo(active)
            }
            throw e
        } finally {
            deleteRecursive(staging)
        }
    }

    private fun copyDirRecursive(src: File, dst: File) {
        dst.mkdirs()
        src.listFiles()?.forEach { f ->
            val target = File(dst, f.name)
            if (f.isDirectory) copyDirRecursive(f, target)
            else f.copyTo(target, overwrite = true)
        }
    }

    private fun deleteRecursive(f: File) {
        if (!f.exists()) return
        if (f.isDirectory) {
            f.listFiles()?.forEach { deleteRecursive(it) }
        }
        f.delete()
    }
}
