package com.nocturne.music.feature.about

import java.io.File

/**
 * Whether crash reports are retained on this device. Old consent values are accepted for compatibility: `ALWAYS` and
 * `ASK` both mean [KEEP], while `NEVER` means [DISCARD].
 */
enum class CrashRetention {
    KEEP,
    DISCARD,
    ;

    companion object {
        /** Missing, empty or unknown text defaults to retaining reports locally. */
        fun parse(text: String?): CrashRetention = explicit(text) ?: KEEP

        /** The stored choice, or null when no recognised choice was ever written. */
        fun explicit(text: String?): CrashRetention? {
            val word = text?.trim()?.uppercase()?.takeIf { it.length <= 16 } ?: return null
            return when (word) {
                "KEEP", "ALWAYS", "ASK" -> KEEP
                "DISCARD", "NEVER" -> DISCARD
                else -> null
            }
        }
    }
}
/**
 * The files of the crash reports under `filesDir/crash/`: a plain-text retention choice (the main and `:crash` processes
 * both read it) and `pending-<epochMs>.json` local reports.
 * Plain `java.io.File` only (no Android classes), so the unit tests run it on the JVM.
 */
object CrashStore {
    private const val DIR = "crash"
    private const val RETENTION = "consent.txt"
    private const val PENDING_PREFIX = "pending-"
    private const val PENDING_SUFFIX = ".json"

    /** At most this many reports wait on the phone. */
    const val MAX_FILES = 5

    /** A report older than this is dropped (7 days). */
    const val MAX_AGE_MS = 7L * 24 * 3600 * 1000

    fun dir(filesDir: File): File = File(filesDir, DIR)

    // ---------------------------------------------------------------------------------------------- retention

    /** The choice the user made, or null when none was ever stored. Never throws. */
    fun readExplicitRetention(filesDir: File): CrashRetention? =
        try {
            val file = File(dir(filesDir), RETENTION)
            if (file.isFile && file.length() <= 64) CrashRetention.explicit(file.readText(Charsets.UTF_8)) else null
        } catch (_: Exception) {
            null
        }

    /** The retention choice in force, defaulting to [CrashRetention.KEEP]. Never throws. */
    fun readRetention(filesDir: File): CrashRetention = readExplicitRetention(filesDir) ?: CrashRetention.KEEP

    /** Stores [retention] beside the file and renames it atomically. False when it failed. */
    fun writeRetention(filesDir: File, retention: CrashRetention): Boolean =
        try {
            val dir = dir(filesDir)
            dir.mkdirs()
            val temp = File(dir, "$RETENTION.tmp")
            temp.writeText(retention.name, Charsets.UTF_8)
            val target = File(dir, RETENTION)
            if (temp.renameTo(target)) {
                true
            } else {
                target.delete()
                temp.renameTo(target)
            }
        } catch (_: Exception) {
            false
        }

    // ---------------------------------------------------------------------------------------------- pending files

    /**
     * Writes [json] as `pending-<now>.json` (a later millisecond when that name exists) and returns the file, or null
     * when it could not. Then drops what is too old or too many ([prune]). Never throws.
     */
    fun writePending(filesDir: File, json: String, now: Long): File? =
        try {
            val dir = dir(filesDir)
            dir.mkdirs()
            var stamp = now
            while (File(dir, pendingName(stamp)).exists()) stamp++
            val file = File(dir, pendingName(stamp))
            file.writeText(json, Charsets.UTF_8)
            try {
                prune(filesDir, now)
            } catch (_: Exception) {
            }
            file.takeIf { it.exists() }
        } catch (_: Exception) {
            null
        }

    private fun pendingName(stamp: Long) = "$PENDING_PREFIX$stamp$PENDING_SUFFIX"

    /** The time a report was written, from its name (`pending-<ms>.json`), else its file time. */
    internal fun stampOf(file: File): Long {
        val name = file.name
        if (name.startsWith(PENDING_PREFIX) && name.endsWith(PENDING_SUFFIX)) {
            name.removePrefix(PENDING_PREFIX).removeSuffix(PENDING_SUFFIX).toLongOrNull()?.let { return it }
        }
        return file.lastModified()
    }

    private fun isReport(file: File): Boolean {
        val name = file.name
        return file.isFile && name.startsWith(PENDING_PREFIX) && name.endsWith(PENDING_SUFFIX)
    }

    /** Every locally retained report, newest first. */
    private fun all(filesDir: File): List<File> =
        (dir(filesDir).listFiles() ?: emptyArray()).filter { isReport(it) }.sortedByDescending { stampOf(it) }

    /**
     * Keeps the newest [MAX_FILES] reports that are younger than [MAX_AGE_MS]; the rest are deleted. Returns how many
     * were deleted.
     */
    fun prune(filesDir: File, now: Long): Int {
        var deleted = 0
        all(filesDir).forEachIndexed { i, f ->
            if (i >= MAX_FILES || now - stampOf(f) > MAX_AGE_MS) {
                if (f.delete()) deleted++
            }
        }
        return deleted
    }

    /** Deletes every local report. */
    fun deleteAll(filesDir: File) {
        try {
            all(filesDir).forEach { it.delete() }
        } catch (_: Exception) {
        }
    }
}
