package com.nocturne.music.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.nocturne.music.R
import com.nocturne.music.ui.components.Toasts

/**
 * Copies the app's recent log lines to the clipboard: the last [lines] lines of this process's own logcat. Apps may
 * read their own log entries, so no permission is needed; devices that refuse the command just copy a short notice.
 */
internal fun copyRecentLog(context: Context, lines: Int = 500) {
    val text =
        runCatching {
            val pid = android.os.Process.myPid()
            val process = ProcessBuilder("logcat", "-d", "-v", "time", "--pid=$pid").redirectErrorStream(true).start()
            try {
                process.inputStream.bufferedReader().readLines().takeLast(lines).joinToString("\n")
            } finally {
                process.destroy()
            }
        }.getOrDefault("")
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    cm?.setPrimaryClip(ClipData.newPlainText("Nocturne log", text.ifBlank { "no log lines" }))
    Toasts.show(context.getString(R.string.look_copied))
}
