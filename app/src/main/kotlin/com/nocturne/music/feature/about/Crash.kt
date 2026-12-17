package com.nocturne.music.feature.about

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.FileProvider
import com.nocturne.music.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * The global crash handler (FEATURES 34.3): builds a text report and opens [CrashActivity] in its own process, then
 * ends the broken one. If anything goes wrong the system's own crash handling runs. Before the crash screen opens it
 * also writes a small scrubbed JSON report to `filesDir/crash/` when local retention is enabled. Nothing is uploaded;
 * the user may inspect the report on screen or explicitly share it.
 */
object CrashHandler {
    private const val EXTRA_REPORT = "report"

    fun install(context: Context) {
        val app = context.applicationContext
        // the crash screen's own process must not install it again (a crash there falls back to the system)
        if (processName(app).endsWith(":crash")) return
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val trace = error.stackTraceToString()
                val report = report(app, thread, error, trace)
                // Saving the local report is best-effort and must never keep the crash screen from opening.
                runCatching { writePending(app, thread, trace) }
                val intent =
                    Intent(app, CrashActivity::class.java)
                        .putExtra(EXTRA_REPORT, report.take(200_000))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                app.startActivity(intent)
                Process.killProcess(Process.myPid())
                exitProcess(10)
            } catch (_: Throwable) {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    fun reportOf(intent: Intent?): String = intent?.getStringExtra(EXTRA_REPORT).orEmpty()

    private fun processName(context: Context): String {
        if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return am?.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName.orEmpty()
    }

    /** Writes the JSON report for local retention, unless the user disabled it. */
    private fun writePending(context: Context, thread: Thread, trace: String): File? {
        val files = context.filesDir
        if (CrashStore.readRetention(files) == CrashRetention.DISCARD) return null
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val now = System.currentTimeMillis()
        val fields = CrashFields(versionCode(info), info?.versionName.orEmpty(), context.packageName, "${Build.MANUFACTURER} ${Build.MODEL}".trim(), Build.VERSION.SDK_INT, thread.name, now, trace)
        return CrashStore.writePending(files, CrashReport.json(fields), now)
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: android.content.pm.PackageInfo?): Long =
        if (Build.VERSION.SDK_INT >= 28) info?.longVersionCode ?: 0L else info?.versionCode?.toLong() ?: 0L

    private fun report(context: Context, thread: Thread, error: Throwable, trace: String): String {
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val code = versionCode(info)
        val outOfMemory = generateSequence(error) { it.cause.takeIf { c -> c !== it } }.take(10).any { it is OutOfMemoryError }
        return buildString {
            appendLine("Nocturne crash report")
            appendLine(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date()))
            appendLine()
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("App: ${info?.versionName} ($code)")
            val rt = Runtime.getRuntime()
            appendLine("Java heap: ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB used of ${rt.maxMemory() / 1048576} MB")
            appendLine("Native heap: ${Debug.getNativeHeapAllocatedSize() / 1048576} MB")
            if (!outOfMemory) {
                runCatching {
                    val threads = Thread.getAllStackTraces().keys
                    appendLine("Threads: ${threads.size} (${threads.take(6).joinToString { it.name }})")
                }
            }
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(trace)
        }
    }
}

/** The crash screen ([CrashScreen]): the report to read and share, and the way back into the app. Runs in its own process and follows the phone's light / dark setting. */
class CrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val report = CrashHandler.reportOf(intent).ifBlank { "Nocturne crash report\n(no details)" }
        setContent {
            CrashScreen(
                report = report,
                onClose = { finishAndRemoveTask() },
                onReopen = { reopen() },
                onShare = { share(report) },
            )
        }
    }

    /** "Buka lagi": starts the app's launcher screen in a clean task, then ends this one. A failure only ends this screen. */
    private fun reopen() {
        runCatching { relaunchIntent(packageManager, packageName)?.let { startActivity(it) } }
        finishAndRemoveTask()
    }

    private fun share(report: String) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val sent =
            runCatching {
                val dir = File(cacheDir, "shared").apply { mkdirs() }
                val file = File(dir, "nocturne_crash_$stamp.txt").apply { writeText(report) }
                val uri = FileProvider.getUriForFile(this, LookFileProvider.authority(this), file)
                val send =
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, getString(R.string.look_crash_subject))
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                startActivity(Intent.createChooser(send, getString(R.string.look_crash_chooser)))
            }.isSuccess
        if (!sent) {
            runCatching {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report).putExtra(Intent.EXTRA_SUBJECT, getString(R.string.look_crash_subject))
                startActivity(Intent.createChooser(send, getString(R.string.look_crash_chooser)))
            }
        }
    }
}

/** The intent that opens the app again from its icon, as a new task that replaces the old one (null when the system has none). */
internal fun relaunchIntent(packageManager: PackageManager, packageName: String): Intent? =
    packageManager.getLaunchIntentForPackage(packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

/** File sharing for this feature (its own class, so other features can declare their own provider). */
class LookFileProvider : FileProvider(R.xml.look_file_paths) {
    companion object {
        fun authority(context: Context) = "${context.packageName}.look.files"
    }
}
