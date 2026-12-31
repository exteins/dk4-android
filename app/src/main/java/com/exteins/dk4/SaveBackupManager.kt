package com.exteins.dk4

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports & restores all player progress as a portable ZIP via Android Storage Access Framework (SAF):
 *  - Native DH4PK in-game saves (filesDir/dh4pk/ savedat*.dk4, *.sav)
 *  - Instant save states & auto-port ring slots (filesDir/savestates/ .dk4s files)
 *  - App preferences & gamepad key bindings (shared_prefs/dk4_prefs.xml)
 */
object SaveBackupManager {

    data class BackupStats(
        val gameSaves: Int,
        val saveStates: Int,
        val hasPrefs: Boolean,
        val totalBytes: Long
    )

    private fun isNativeSaveFile(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        val low = file.name.lowercase()
        return low.startsWith("savedat") || low.endsWith(".sav")
    }

    fun exportBackupZip(ctx: Context, uri: Uri): BackupStats {
        var gameSaves = 0
        var saveStates = 0
        var hasPrefs = false
        var totalBytes = 0L

        val outStream = ctx.contentResolver.openOutputStream(uri)
            ?: throw IllegalStateException("백업 파일을 열 수 없습니다")

        ZipOutputStream(BufferedOutputStream(outStream)).use { zos ->
            val buf = ByteArray(16 * 1024)

            fun addFile(entryName: String, file: File) {
                zos.putNextEntry(ZipEntry(entryName))
                FileInputStream(file).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n < 0) break
                        zos.write(buf, 0, n)
                        totalBytes += n
                    }
                }
                zos.closeEntry()
            }

            // 1) Native DH4PK save files (savedat0..7.dk4, savedata.dk4, *.sav)
            val gameDir = File(ctx.filesDir, "dh4pk")
            if (gameDir.isDirectory) {
                gameDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                    if (isNativeSaveFile(f)) {
                        addFile("game_saves/${f.name}", f)
                        gameSaves++
                    }
                }
            }

            // 2) Instant save states (slot1..3, auto, auto_port_1..3)
            val statesDir = File(ctx.filesDir, "savestates")
            if (statesDir.isDirectory) {
                statesDir.listFiles()?.sortedBy { it.name }?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".dk4s", ignoreCase = true) && f.length() > 0L) {
                        addFile("savestates/${f.name}", f)
                        saveStates++
                    }
                }
            }

            // 3) Preferences, gamepad key bindings & extended discovery journal
            val prefsFile = File(File(ctx.applicationInfo.dataDir, "shared_prefs"), "dk4_prefs.xml")
            if (prefsFile.isFile && prefsFile.length() > 0L) {
                addFile("prefs/dk4_prefs.xml", prefsFile)
                hasPrefs = true
            }
            val discFile = File(ctx.filesDir, "discovery_progress_v1.json")
            if (discFile.isFile && discFile.length() > 0L) {
                addFile("prefs/discovery_progress_v1.json", discFile)
            }
            val chronFile = File(ctx.filesDir, "voyage_chronicle_v1.json")
            if (chronFile.isFile && chronFile.length() > 0L) {
                addFile("prefs/voyage_chronicle_v1.json", chronFile)
            }
        }

        return BackupStats(gameSaves, saveStates, hasPrefs, totalBytes)
    }

    fun importBackupZip(ctx: Context, uri: Uri): BackupStats {
        var gameSaves = 0
        var saveStates = 0
        var hasPrefs = false
        var totalBytes = 0L

        val gameDir = File(ctx.filesDir, "dh4pk").apply { mkdirs() }
        val statesDir = File(ctx.filesDir, "savestates").apply { mkdirs() }
        val prefsDir = File(ctx.applicationInfo.dataDir, "shared_prefs").apply { mkdirs() }

        val gameCanon = gameDir.canonicalPath + File.separator
        val statesCanon = statesDir.canonicalPath + File.separator
        val prefsCanon = prefsDir.canonicalPath + File.separator
        val filesCanon = ctx.filesDir.canonicalPath + File.separator

        val inStream = ctx.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("백업 ZIP 파일을 읽을 수 없습니다")

        ZipInputStream(BufferedInputStream(inStream)).use { zis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.isDirectory) {
                    zis.closeEntry()
                    continue
                }
                val norm = entry.name.replace('\\', '/').trimStart('/')
                if (norm.contains("..") || norm.isEmpty()) {
                    throw IllegalArgumentException("잘못된 ZIP 경로: $norm")
                }

                val target: File?
                val expectedCanon: String
                when {
                    norm.startsWith("game_saves/") -> {
                        val base = norm.removePrefix("game_saves/")
                        if (base.contains('/') || base.isEmpty()) {
                            zis.closeEntry(); continue
                        }
                        target = File(gameDir, base)
                        expectedCanon = gameCanon
                        gameSaves++
                    }
                    norm.startsWith("savestates/") -> {
                        val base = norm.removePrefix("savestates/")
                        if (base.contains('/') || !base.endsWith(".dk4s", ignoreCase = true)) {
                            zis.closeEntry(); continue
                        }
                        target = File(statesDir, base)
                        expectedCanon = statesCanon
                        saveStates++
                    }
                    norm == "prefs/dk4_prefs.xml" -> {
                        target = File(prefsDir, "dk4_prefs.xml")
                        expectedCanon = prefsCanon
                        hasPrefs = true
                    }
                    norm == "prefs/discovery_progress_v1.json" -> {
                        target = File(ctx.filesDir, "discovery_progress_v1.json")
                        expectedCanon = filesCanon
                    }
                    norm == "prefs/voyage_chronicle_v1.json" -> {
                        target = File(ctx.filesDir, "voyage_chronicle_v1.json")
                        expectedCanon = filesCanon
                    }
                    else -> {
                        zis.closeEntry()
                        continue
                    }
                }

                if (!target.canonicalPath.startsWith(expectedCanon)) {
                    throw IllegalArgumentException("ZIP 경로 검증 실패: $norm")
                }

                FileOutputStream(target).use { fos ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n < 0) break
                        fos.write(buf, 0, n)
                        totalBytes += n
                    }
                }
                zis.closeEntry()
            }
        }

        return BackupStats(gameSaves, saveStates, hasPrefs, totalBytes)
    }
}
