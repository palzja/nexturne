package com.nocturne.music.feature.downloads

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.MediaExtractor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.nocturne.music.AppGraph
import com.nocturne.music.R
import com.nocturne.music.core.db.DownloadEntity
import com.nocturne.music.feature.library.LocalIds
import com.nocturne.music.feature.library.Msg
import com.nocturne.music.feature.library.chunked
import com.nocturne.engine.model.AudioFormat
import com.nocturne.music.feature.playback.PlaybackPrefs
import com.nocturne.music.playback.NetworkWatch
import com.nocturne.engine.model.Unplayable
import com.nocturne.engine.net.BrowserAgents
import com.nocturne.engine.stream.choose
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * Downloads songs to app storage (filesDir/downloads/<id>.<ext>), three at a time, straight from YouTube (never from
 * the player cache). A partial file is resumed only when it is the very same format (itag and length); otherwise it
 * starts again from byte 0. Rows of the `download` table make the queue survive restarts.
 */
internal object DownloadEngine {
    private const val TAG = "NocturneDownloads"
    private const val PARALLEL = 3
    // googlevideo throttles large contiguous range requests: the player reads in bounded 1 MiB ranges for the same
    // reason (see RangedDataSource), and an 8 MiB download chunk came back HTTP 403 every time (refreshing the address
    // never helped because the address was fine). Keep downloads in the same small ranges the working player uses.
    private const val CHUNK = 1L * 1024 * 1024
    private const val MAX_ATTEMPTS = 6
    private const val MAX_REFRESHES = 4

    /** A finished download as the player sees it. */
    class DoneFile(val path: String, val size: Long)

    data class Active(val songId: String, val title: String, val bytes: Long, val total: Long)

    /**
     * The queue as the notification and the UI see it. [pausedForWifi] is true while the "only over Wi-Fi" setting
     * holds the queue: nothing is running and nothing failed, the rows are still queued and wait for a free network.
     */
    data class Status(val active: List<Active> = emptyList(), val queued: Int = 0, val pausedForWifi: Boolean = false) {
        val busy: Boolean get() = active.isNotEmpty() || queued > 0
    }

    private class Expired(code: Int) : IOException("stream address refused (HTTP $code)")

    /** The file behind the address is not the one the partial file came from: start again from byte 0. */
    private class FileChanged : IOException("file changed on the server")

    /**
     * The queue was parked for Wi-Fi in the middle of a transfer: not a failure and not a retry, the partial file stays
     * as it is and the next run continues from it.
     */
    private class Parked : Exception("waiting for an unmetered network")

    @Volatile private var graphRef: AppGraph? = null
    private val index = ConcurrentHashMap<String, DoneFile>()

    @Volatile var indexReady = false
        private set
    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeInfo = ConcurrentHashMap<String, Active>()
    private val damagedThisRun = ConcurrentHashMap.newKeySet<String>()

    /**
     * Songs that gave up since the queue was last fully idle (b63): a failed download used to leave no trace
     * anywhere — the row became indistinguishable from one never tried ([toDlState][com.nocturne.music.feature.library.toDlState]
     * collapsed FAILED into NONE), so the owner's "udah gw klik unduh malah ga masuk ke unduhan" had no error to
     * point at. [pump] flushes this as a toast the moment the whole batch finishes (not per song, so downloading
     * many songs with a few failures does not fire a toast per failure).
     */
    private data class FailureNote(val title: String, val reasonRes: Int)
    private val recentFailures = ConcurrentHashMap<String, FailureNote>()

    /** Songs being cancelled or removed right now: never (re)started meanwhile. */
    private val stopping = ConcurrentHashMap.newKeySet<String>()

    /**
     * The "only over Wi-Fi" setting holds the queue right now (metered network or no network at all). Written by [pump]
     * from the setting and [NetworkWatch], and read at every chunk by [transfer], so a running download stops at a
     * chunk boundary and keeps its partial file instead of failing.
     */
    @Volatile private var wifiHeld = false

    @Volatile private var stopAll = false
    private val pumpLock = Mutex()
    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    /** A foreground start was refused (app in the background); try again when an activity starts. */
    @Volatile private var startPending = false

    @Volatile var serviceRunning = false

    private var client: OkHttpClient? = null

    fun downloadsDir(context: Context): File = File(context.filesDir, "downloads")

    private fun http(graph: AppGraph): OkHttpClient =
        client ?: graph.http.newBuilder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build().also { client = it }

    /** Called once at app start: loads the index, resumes the queue, watches for activities. */
    fun init(context: Context, graph: AppGraph) {
        graphRef = graph
        val app = context.applicationContext
        (app as? Application)?.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    if (startPending && _status.value.busy) ensureService(app)
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

                override fun onActivityResumed(activity: Activity) {}

                override fun onActivityPaused(activity: Activity) {}

                override fun onActivityStopped(activity: Activity) {}

                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {}
            },
        )
        graph.scope.launch(Dispatchers.IO) {
            // idempotent: the player starts the watch too, whichever comes first
            NetworkWatch.start(app)
            runCatching {
                val rows = graph.db.downloads().allNow()
                for (r in rows) {
                    if (r.state == Downloads.DONE && r.filePath != null) index[r.songId] = DoneFile(r.filePath, r.totalBytes)
                }
            }.onFailure { Log.w(TAG, "reading downloads failed", it) }
            indexReady = true
            pump(app, graph)
            watchWifiOnly(app, graph)
        }
    }

    /**
     * Parks and resumes the queue on its own: [NetworkWatch] reports every default-network change (metered or not) and
     * the loss of the network, and the setting itself is watched as well. Each change re-reads the gate in [pump], so
     * an unmetered network starts the queue again with nothing to tap.
     */
    private fun watchWifiOnly(app: Context, graph: AppGraph) {
        graph.scope.launch(Dispatchers.IO) {
            val setting = graph.prefs.flow(DownloadPrefs.WifiOnly)
            combine(setting, NetworkWatch.flow) { only, net -> only && (!net.online || net.metered) }
                .distinctUntilChanged()
                .collect { pump(app, graph) }
        }
    }

    /** True when the Wi-Fi only setting must hold the queue at this moment: a metered network, or no network at all. */
    private fun wifiOnlyHolds(graph: AppGraph): Boolean =
        graph.prefs.now(DownloadPrefs.WifiOnly) && (!NetworkWatch.online || NetworkWatch.metered)

    // ---- public actions (see Downloads) ----

    fun enqueue(context: Context, graph: AppGraph, songIds: List<String>) {
        val ids = songIds.filter { !LocalIds.isLocal(it) }.distinct()
        if (ids.isEmpty()) return
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            runCatching {
                val dao = graph.db.downloads()
                val now = System.currentTimeMillis()
                val existing = chunked(ids) { part -> part.mapNotNull { dao.get(it) } }.associateBy { it.songId }
                graph.db.withTransaction {
                    ids.forEachIndexed { i, id ->
                        val old = existing[id]
                        val keep =
                            when (old?.state) {
                                Downloads.QUEUED, Downloads.RUNNING -> true
                                Downloads.DONE -> old.filePath != null && File(old.filePath).let { it.exists() && it.length() == old.totalBytes }
                                else -> false
                            }
                        if (!keep) {
                            index.remove(id)
                            // a FAILED or broken row starts over; the partial file stays only if it is still pinned
                            dao.upsert(
                                (old ?: DownloadEntity(songId = id, state = Downloads.QUEUED))
                                    .copy(state = Downloads.QUEUED, createdAt = now + i, error = null, doneAt = null),
                            )
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "queueing downloads failed", it) }
            pump(app, graph)
        }
    }

    fun cancel(context: Context, graph: AppGraph, songIds: List<String>) {
        if (songIds.isEmpty()) return
        val app = context.applicationContext
        stopping.addAll(songIds)
        graph.scope.launch(Dispatchers.IO) {
            try {
                for (id in songIds) {
                    jobs[id]?.cancelAndJoin()
                    runCatching {
                        val row = graph.db.downloads().get(id) ?: return@runCatching
                        if (row.state != Downloads.DONE) {
                            graph.db.downloads().delete(id)
                            File(downloadsDir(app), "$id.part").delete()
                        }
                    }.onFailure { Log.w(TAG, "cancelling $id failed", it) }
                }
            } finally {
                stopping.removeAll(songIds.toSet())
            }
            pump(app, graph)
        }
    }

    fun cancelAll(context: Context, graph: AppGraph) {
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            val pending = runCatching { graph.db.downloads().pending() }.getOrDefault(emptyList()).map { it.songId }
            cancel(app, graph, (pending + jobs.keys).distinct())
        }
    }

    fun remove(context: Context, graph: AppGraph, songIds: List<String>) {
        if (songIds.isEmpty()) return
        val app = context.applicationContext
        stopping.addAll(songIds)
        graph.scope.launch(Dispatchers.IO) {
            try {
                for (id in songIds) jobs[id]?.cancelAndJoin()
                runCatching {
                    val rows = chunked(songIds) { part -> part.mapNotNull { graph.db.downloads().get(it) } }
                    graph.db.withTransaction {
                        for (r in rows) {
                            graph.db.downloads().delete(r.songId)
                            if (!LocalIds.isLocal(r.songId)) graph.db.songs().setLocalUri(r.songId, null)
                        }
                    }
                    for (r in rows) {
                        index.remove(r.songId)
                        r.filePath?.let { File(it).delete() }
                        File(downloadsDir(app), "${r.songId}.part").delete()
                    }
                }.onFailure { Log.w(TAG, "removing downloads failed", it) }
            } finally {
                stopping.removeAll(songIds.toSet())
            }
            pump(app, graph)
        }
    }

    /** "Clear all downloads": every file and every row, also running ones. */
    suspend fun removeAll(context: Context, graph: AppGraph) {
        stopAll = true
        try {
            for (job in jobs.values.toList()) job.cancelAndJoin()
            clearRows(context, graph)
            recentFailures.clear()
        } finally {
            stopAll = false
        }
        pump(context.applicationContext, graph)
    }

    private suspend fun clearRows(context: Context, graph: AppGraph) {
        runCatching {
            val rows = graph.db.downloads().allNow()
            graph.db.withTransaction {
                for (part in rows.map { it.songId }.chunked(500)) graph.db.downloads().deleteMany(part)
                for (r in rows) if (!LocalIds.isLocal(r.songId)) graph.db.songs().setLocalUri(r.songId, null)
            }
            index.clear()
            downloadsDir(context).listFiles()?.forEach { it.delete() }
        }.onFailure { Log.w(TAG, "clearing downloads failed", it) }
    }

    fun onUserLiked(context: Context, graph: AppGraph, songIds: List<String>) {
        val ids = songIds.filter { !LocalIds.isLocal(it) }
        if (ids.isEmpty()) return
        graph.scope.launch(Dispatchers.IO) {
            if (graph.prefs.now(DownloadPrefs.AutoOnLike)) enqueue(context, graph, ids)
        }
    }

    fun saveToDevice(context: Context, graph: AppGraph, songId: String) = SaveToDevice.run(context.applicationContext, graph, songId)

    fun isDownloaded(songId: String): Boolean {
        val f = index[songId] ?: return false
        return File(f.path).length() == f.size
    }

    /** The finished file of a song for the player, or null. Waits for the index only on the very first plays. */
    fun doneFile(songId: String): DoneFile? {
        index[songId]?.let { return it }
        if (indexReady) return null
        val graph = graphRef ?: return null
        val row = runCatching { kotlinx.coroutines.runBlocking { graph.db.downloads().get(songId) } }.getOrNull() ?: return null
        if (row.state != Downloads.DONE || row.filePath == null) return null
        return DoneFile(row.filePath, row.totalBytes).also { index[songId] = it }
    }

    /** A finished file is missing or has the wrong size: drop it, play online, download again once per run. */
    fun onDamaged(context: Context, songId: String) {
        val graph = graphRef ?: return
        index.remove(songId)
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            runCatching {
                val row = graph.db.downloads().get(songId)
                row?.filePath?.let { File(it).delete() }
                graph.db.withTransaction {
                    graph.db.downloads().delete(songId)
                    graph.db.songs().setLocalUri(songId, null)
                }
            }.onFailure { Log.w(TAG, "dropping damaged download $songId failed", it) }
            if (damagedThisRun.add(songId)) {
                Msg.show(app, R.string.downloads_msg_damaged)
                enqueue(app, graph, listOf(songId))
            }
        }
    }

    fun removeFromCache(context: Context, graph: AppGraph, songIds: List<String>) {
        if (songIds.isEmpty()) return
        val app = context.applicationContext
        graph.scope.launch(Dispatchers.IO) {
            for (id in songIds) SongCache.removeSong(app, id)
            runCatching { for (part in songIds.chunked(500)) graph.db.downloads().unmarkCached(part) }
        }
    }

    suspend fun verifyCached(context: Context, graph: AppGraph) {
        runCatching {
            val marks = graph.db.downloads().cachedNow()
            if (marks.isEmpty()) return
            if (SongCache.peek() == null) SongCache.get(context.applicationContext)
            val gone = marks.filter { SongCache.fullyCached(it.songId) == null || isDownloaded(it.songId) }.map { it.songId }
            for (part in gone.chunked(500)) graph.db.downloads().unmarkCached(part)
        }.onFailure { Log.w(TAG, "checking cached songs failed", it) }
    }

    // ---- queue ----

    private suspend fun pump(context: Context, graph: AppGraph) {
        pumpLock.withLock {
            // the gate is re-read on every pump: a network change or the setting itself parks and resumes the queue
            wifiHeld = wifiOnlyHolds(graph)
            val pending =
                if (stopAll) emptyList() else runCatching { graph.db.downloads().pending() }.getOrDefault(emptyList()).filter { it.songId !in stopping }
            // while the Wi-Fi only setting holds the queue nothing new starts: the rows stay QUEUED, not FAILED
            val startable: List<DownloadEntity> = if (wifiHeld) emptyList() else pending
            for (row in startable) {
                if (jobs.size >= PARALLEL) break
                if (jobs.containsKey(row.songId)) continue
                val id = row.songId
                val job =
                    graph.scope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            download(context, graph, id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "download of $id failed", e)
                            markFailed(context, graph, id, e.message)
                        } finally {
                            jobs.remove(id)
                            activeInfo.remove(id)
                            graph.scope.launch(Dispatchers.IO) { pump(context, graph) }
                        }
                    }
                jobs[id] = job
                job.start()
            }
            val queued = pending.count { !jobs.containsKey(it.songId) }
            publish(queued)
            if (_status.value.busy) ensureService(context) else flushFailures(context)
        }
    }

    /** The whole batch just went idle (nothing active, nothing queued): say what failed, once, not per song. */
    private fun flushFailures(context: Context) {
        if (recentFailures.isEmpty()) return
        val snapshot = recentFailures.values.toList()
        recentFailures.clear()
        if (snapshot.size == 1) {
            val note = snapshot[0]
            Msg.show(context, context.getString(R.string.downloads_toast_failed, note.title, context.getString(note.reasonRes)), long = true)
        } else {
            Msg.show(context, context.resources.getQuantityString(R.plurals.downloads_toast_failed_many, snapshot.size, snapshot.size), long = true)
        }
    }

    private fun publish(queued: Int = _status.value.queued) {
        _status.value = Status(activeInfo.values.sortedBy { it.songId }, queued, wifiHeld)
    }

    private fun ensureService(context: Context) {
        if (serviceRunning) {
            startPending = false
            return
        }
        try {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            startPending = false
        } catch (e: Exception) {
            // Android 12+ refuses foreground starts from the background; downloads still run while the app lives
            Log.i(TAG, "download service start refused, will retry when the app opens", e)
            startPending = true
        }
    }

    private suspend fun markFailed(context: Context, graph: AppGraph, id: String, error: String?) {
        // activeInfo still holds this id's title: the job's `finally` only removes it after this returns
        val title = activeInfo[id]?.title ?: id
        runCatching {
            val row = graph.db.downloads().get(id) ?: return
            if (row.state != Downloads.DONE) graph.db.downloads().upsert(row.copy(state = Downloads.FAILED, error = error?.take(300)))
        }
        recentFailures[id] = FailureNote(title, DownloadFailureReason.of(error))
    }

    /**
     * Puts a download back in the queue because the Wi-Fi only setting holds it. The row becomes [Downloads.QUEUED]
     * again and keeps its format, its total and the bytes of its partial file, so [download] resumes from that file
     * instead of starting over. Nothing is recorded as a failure and no retry is spent: the song is not the problem.
     */
    private suspend fun park(context: Context, graph: AppGraph, id: String) {
        runCatching {
            val row = graph.db.downloads().get(id) ?: return
            if (row.state == Downloads.DONE) return
            val part = File(downloadsDir(context), "$id.part")
            val done = if (part.exists()) part.length() else row.bytes
            graph.db.downloads().upsert(row.copy(state = Downloads.QUEUED, error = null, bytes = done))
        }.onFailure { Log.w(TAG, "parking $id for Wi-Fi failed", it) }
        activeInfo.remove(id)
        publish()
    }

    // ---- one download ----

    private suspend fun download(context: Context, graph: AppGraph, id: String) {
        val dao = graph.db.downloads()
        if (id in stopping || stopAll) return
        // parked for Wi-Fi before it even started: the row stays QUEUED and untouched
        if (wifiHeld) return
        var row = dao.get(id) ?: return
        if (row.state != Downloads.QUEUED && row.state != Downloads.RUNNING) return
        val song = graph.db.songs().get(id)
        val title = song?.title?.takeIf { it.isNotBlank() } ?: id
        row = row.copy(state = Downloads.RUNNING, error = null)
        dao.upsert(row)
        activeInfo[id] = Active(id, title, row.bytes, row.totalBytes)
        publish()

        val dir = downloadsDir(context).apply { mkdirs() }
        val part = File(dir, "$id.part")
        var format: AudioFormat? = null
        var attempts = 0
        var refreshes = 0
        var validationRetried = false
        while (true) {
            coroutineContext.ensureActive()
            if (!awaitNetwork(context)) {
                park(context, graph, id)
                return
            }
            try {
                if (format == null) {
                    // InnerTubeX (web-client + PoToken) first — the Apple clients are refused on some networks
                    val s = graph.streams.resolveForDownload(id)
                    // "Kualitas unduhan" (playback_quality_download), Opus first
                    val f: AudioFormat = graph.streams.downloadFormat(s) ?: throw Unplayable(id, "no audio")
                    // pin the partial file to one exact format
                    val same = row.itag == f.itag && f.contentLength != null && row.totalBytes == f.contentLength && part.exists()
                    if (!same) part.delete()
                    row = row.copy(itag = f.itag, mimeType = f.mimeType, totalBytes = f.contentLength ?: 0L, bytes = if (same) part.length() else 0L, filePath = part.absolutePath)
                    dao.upsert(row)
                    format = f
                }
                val total = transfer(graph, id, title, format, part, row.totalBytes)
                if (total != row.totalBytes) {
                    row = row.copy(totalBytes = total)
                    dao.upsert(row)
                }
                if (part.length() != total) throw IOException("size ${part.length()} != $total")
                val file = File(dir, "$id.${extensionFor(format.mimeType)}")
                file.delete()
                if (!part.renameTo(file)) {
                    part.copyTo(file, overwrite = true)
                    part.delete()
                }
                if (!looksPlayable(file)) {
                    file.delete()
                    if (validationRetried) throw IOException("downloaded file does not play")
                    validationRetried = true
                    row = row.copy(itag = null, bytes = 0)
                    format = null
                    continue
                }
                finish(context, graph, id, row, file, total)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Parked) {
                // Wi-Fi went away (or the setting was switched on mid-transfer): stop here, keep the partial file
                park(context, graph, id)
                return
            } catch (e: Unplayable) {
                markFailed(context, graph, id, e.reason)
                return
            } catch (e: Expired) {
                refreshes++
                if (refreshes > MAX_REFRESHES) throw e
                // a fresh address; the pin check above restarts at 0 when the format changed
                format = null
            } catch (e: FileChanged) {
                refreshes++
                if (refreshes > MAX_REFRESHES) throw e
                part.delete()
                row = row.copy(itag = null, bytes = 0, totalBytes = 0)
                format = null
            } catch (e: IOException) {
                // a transfer cut off by the Wi-Fi gate is not a failed attempt: park it instead of counting a retry
                if (wifiHeld) {
                    park(context, graph, id)
                    return
                }
                attempts++
                if (attempts >= MAX_ATTEMPTS) throw e
                Log.i(TAG, "download of $id interrupted ($attempts): ${e.message}")
                delay(1_000L * attempts * attempts)
            }
        }
    }

    /**
     * Fetches the rest of the file into [part] in 1 MiB ranges. Returns the total length.
     *
     * The bytes are asked for under a real browser agent and with `Accept-Encoding: identity`, the same recipe ReChord's
     * downloads use ([DesktopDownloadHttp]): some networks and Google edges refuse the Apple-client agents that minted
     * the stream URL with HTTP 403 while a Chrome agent passes, and a raw (non-gzip) body keeps Content-Range and the
     * byte offsets the file's own.
     *
     * The Wi-Fi only gate is checked before every chunk and every 64 KiB read ([wifiHeld]), so a transfer that loses its
     * unmetered network stops at a clean boundary: the stream and the file are closed and the bytes already written
     * stay, which is exactly what the resume path expects.
     */
    private suspend fun transfer(graph: AppGraph, id: String, title: String, format: AudioFormat, part: File, knownTotal: Long): Long {
        var total = knownTotal
        var offset = if (part.exists()) part.length() else 0L
        if (total > 0 && offset > total) {
            part.delete()
            offset = 0
        }
        var lastReport = 0L
        while (total <= 0 || offset < total) {
            coroutineContext.ensureActive()
            if (wifiHeld) throw Parked()
            val end = if (total > 0) minOf(offset + CHUNK, total) - 1 else offset + CHUNK - 1
            val request =
                Request.Builder().url(format.url)
                    .header("User-Agent", BrowserAgents.chrome140)
                    .header("Accept-Encoding", "identity")
                    .apply { format.headers.forEach { (k, v) -> header(k, v) } }
                    .header("Range", "bytes=$offset-$end").get().build()
            var got = 0L
            http(graph).newCall(request).execute().use { response ->
                when (response.code) {
                    403, 410, 416 -> {
                        if (response.code == 416 && total > 0 && offset >= total) return total
                        throw Expired(response.code)
                    }
                    200 -> {
                        // the server ignored the range: start again from the beginning with the whole file
                        if (offset > 0) {
                            part.delete()
                            offset = 0
                        }
                        val len = response.body?.contentLength() ?: -1L
                        if (len > 0) total = len
                    }
                    206 -> {
                        val all = response.header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull()
                        if (all != null && all > 0) {
                            if (total > 0 && all != total) throw FileChanged()
                            total = all
                        }
                    }
                    else -> throw IOException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IOException("no body")
                FileOutputStream(part, offset > 0).use { out ->
                    val input = body.byteStream()
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        if (wifiHeld) throw Parked()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        offset += n
                        got += n
                        val now = System.currentTimeMillis()
                        if (now - lastReport > 500) {
                            lastReport = now
                            activeInfo[id] = Active(id, title, offset, total)
                            publish()
                            runCatching { graph.db.downloads().setProgress(id, offset, total) }
                        }
                    }
                }
            }
            if (got == 0L) throw IOException("empty answer at $offset")
            // without a known total, a short answer means the end of the file
            if (total <= 0 && got < CHUNK) total = offset
        }
        activeInfo[id] = Active(id, title, offset, total)
        publish()
        return total
    }

    private suspend fun finish(context: Context, graph: AppGraph, id: String, row: DownloadEntity, file: File, total: Long) {
        val now = System.currentTimeMillis()
        graph.db.withTransaction {
            graph.db.downloads().upsert(
                row.copy(state = Downloads.DONE, doneAt = now, filePath = file.absolutePath, bytes = total, totalBytes = total, error = null),
            )
            graph.db.songs().setLocalUri(id, file.absolutePath)
            graph.db.downloads().unmarkCached(listOf(id))
        }
        index[id] = DoneFile(file.absolutePath, total)
        // the player-cache copy is not needed any more
        SongCache.removeSong(context, id)
        // keep the covers for offline use
        runCatching {
            val song = graph.db.songs().get(id)
            OfflineCovers.save(context, graph, song?.thumbnailUrl)
            song?.albumId?.let { aid -> graph.db.albums().get(aid)?.thumbnailUrl }?.let { OfflineCovers.save(context, graph, it) }
        }
    }

    /**
     * Waits until the queue may transfer: any network, or only an unmetered one while the Wi-Fi only setting is on.
     * False means the setting holds the queue, so the caller parks the row: it stays queued, spends no retry and is not
     * a failure.
     */
    private suspend fun awaitNetwork(context: Context): Boolean {
        while (true) {
            coroutineContext.ensureActive()
            if (wifiHeld) return false
            if (hasNetwork(context)) return true
            delay(3_000)
        }
    }

    fun hasNetwork(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun extensionFor(mimeType: String?): String {
        val base = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when {
            base.endsWith("/webm") -> "webm"
            base.endsWith("/mp4") || base.endsWith("/m4a") -> "m4a"
            base.endsWith("/ogg") -> "ogg"
            base.endsWith("/mpeg") -> "mp3"
            base.endsWith("/flac") || base.endsWith("/x-flac") -> "flac"
            else -> "m4a"
        }
    }

    /** A quick check that the system can read the file as audio. */
    private fun looksPlayable(file: File): Boolean {
        val ex = MediaExtractor()
        return try {
            ex.setDataSource(file.absolutePath)
            ex.trackCount > 0
        } catch (e: Exception) {
            Log.w(TAG, "downloaded file ${file.name} does not parse", e)
            false
        } finally {
            runCatching { ex.release() }
        }
    }
}
