package com.nocturne.music.feature.sound

import android.content.ContentResolver
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap

/**
 * The ReplayGain a local file declares in its own tags, exposed per media id so [SoundEngine.gainDb] can add it to the
 * normalisation gain.
 *
 * Three costs, deliberately separated:
 * - [of] is one hash look-up, safe from the audio thread (SoundChain calls it every buffer through the gain path);
 * - [resolve] parses off the caller's thread on [Dispatchers.IO], caches per media id and shares one parse between
 *   concurrent callers;
 * - [read] is the synchronous parser, for background callers only.
 *
 * Only a value the file really declares is used. Nothing is estimated from loudness: a song whose file carries no tag
 * stays untagged, which is what makes the feature additive and predictable.
 */
object TagGain {
    private const val TAG = "NocturneTagGain"

    /** A tag outside this range is more likely a broken tag than a real setting, so it is clamped rather than dropped. */
    private const val MIN_DB = -24.0
    private const val MAX_DB = 24.0

    /** Ceiling for any single read, so a corrupt size field cannot make the app allocate gigabytes. */
    private const val MAX_READ = 16 * 1024 * 1024

    /** Tag text is short: mean/name/data payloads are read through this much at most. */
    private const val MAX_TEXT = 1024

    private const val MAX_FRAMES = 1024
    private const val MAX_COMMENTS = 4096
    private const val MAX_PAGES = 64
    private const val MAX_PACKETS = 8
    private const val MAX_BOXES = 256
    private const val MAX_ITEMS = 64

    /** Cache ceiling. Overflow drops the maps; a re-parse is a background read, never a wrong answer. */
    private const val MAX_IDS = 4096

    private const val KEY_TRACK = "REPLAYGAIN_TRACK_GAIN"
    private const val KEY_ALBUM = "REPLAYGAIN_ALBUM_GAIN"
    private const val MEAN_APPLE = "com.apple.iTunes"

    /** The key the platform extractor is asked for, where a string-keyed read happens to exist. */
    private const val PLATFORM_KEY = "replaygain_track_gain"

    /** Resolved values by media id; the only map the audio thread touches. */
    private val gains = ConcurrentHashMap<String, Double>()

    /** In-flight or finished parses by media id, so a song is never read twice. */
    private val work = ConcurrentHashMap<String, Deferred<Double?>>()

    /** Holds the parses while the caller is only waiting for the answer, not for the work. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The track gain in dB the file itself declares, or null.
     *
     * Background threads only: this opens and parses the file. Accepts a bare absolute path or a `file://` URI. A
     * `content://` URI returns null here because opening one needs a [Context], which this entry point does not take;
     * [resolve] is the entry point for those. Never throws - a broken or foreign file simply reads as null.
     */
    fun read(path: String): Double? {
        if (path.trim().startsWith("content://", ignoreCase = true)) return null
        val file = fileOf(path) ?: return null
        return parseClosed(FileSource.open(file), file.name, file.extension.lowercase())
    }

    /**
     * Parses [path] off the caller's thread, caches the answer per media id and returns it.
     *
     * A path already resolved returns at once. Repeats for a media id that is still parsing share that parse. [path]
     * may be a bare absolute path, a `file://` URI or a `content://` URI; the [context] is what opens the last of those,
     * and what the platform extractor fallback needs.
     */
    suspend fun resolve(context: Context, mediaId: String, path: String?): Double? {
        gains[mediaId]?.let { return it }
        evict()
        val app = context.applicationContext ?: context
        val task = work.computeIfAbsent(mediaId) { id ->
            scope.async {
                val db = load(app, path)
                if (db != null) gains[id] = db
                db
            }
        }
        return try {
            task.await()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "gain resolve failed: " + t.javaClass.simpleName)
            null
        }
    }

    /** The cached gain for a media id, or null when unknown. Cheap, safe from the audio thread. */
    fun of(mediaId: String): Double? = gains[mediaId]

    private fun evict() {
        if (gains.size > MAX_IDS) gains.clear()
        if (work.size > MAX_IDS) work.clear()
    }

    /**
     * Everything [resolve] does off the main thread: bytes first, because a real tag is exact and cheap, then the
     * platform extractor, which is the only route for a container parsed here only partly.
     */
    private fun load(context: Context, path: String?): Double? {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return null
        // A content URI is the library's normal shape: MediaStore hands one out for every scanned phone song, and a
        // provider descriptor can be seeked just like a file, so those are parsed like any other.
        if (raw.startsWith("content://", ignoreCase = true)) return contentGain(context, raw)
        val file = fileOf(raw) ?: return null
        parseClosed(FileSource.open(file), file.name, file.extension.lowercase())?.let { return it }
        return platformGain(context, Uri.fromFile(file), file.absolutePath)
    }

    /** The content URI route: a provider descriptor where it is seekable, a capped copy where it is not. */
    private fun contentGain(context: Context, uri: String): Double? {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return null
        parseClosed(openContent(context.contentResolver, parsed), parsed.lastPathSegment ?: uri, "")?.let { return it }
        return platformGain(context, parsed, null)
    }

    /**
     * Parses what [source] holds and closes it again, whatever happens. The one place that closes a source, so an early
     * return inside the parser cannot leave a descriptor open.
     */
    private fun parseClosed(source: RandomSource?, name: String, ext: String): Double? {
        if (source == null) return null
        return try {
            parseSource(source, ext)
        } catch (t: Throwable) {
            Log.w(TAG, "tag read failed for " + name + ": " + t.javaClass.simpleName)
            null
        } finally {
            runCatching { source.close() }
        }
    }

    /**
     * The local file [path] names, or null. Both `file:///abs/path` and a bare `/abs/path` map to a [File]; a remote
     * scheme or anything that is not an existing file does not.
     */
    private fun fileOf(path: String?): File? {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (raw.startsWith("content://", ignoreCase = true)) return null
        val local = when {
            raw.startsWith("file:", ignoreCase = true) -> runCatching { Uri.parse(raw).path }.getOrNull()
            raw.contains("://") -> null
            else -> raw
        } ?: return null
        val file = File(local)
        return if (file.isFile) file else null
    }

    /**
     * Sniffs the container from its first bytes and falls back to the extension [ext] (empty when the name is unknown,
     * as it is for a MediaStore URI) for files whose header is not at offset 0 or is damaged.
     */
    private fun parseSource(f: RandomSource, ext: String): Double? {
        val head = readAt(f, 0, 12) ?: return null
        val total = f.length()
        val gain = when {
            head.ascii(0, 4) == "fLaC" -> flacGain(f, total)
            head.ascii(0, 4) == "OggS" -> oggGain(f, total)
            head.ascii(0, 3) == "ID3" -> id3Gain(f, total)
            head.ascii(4, 4) == "ftyp" -> mp4Gain(f, total)
            ext == "mp4" || ext == "m4a" || ext == "m4b" -> mp4Gain(f, total)
            ext == "mp3" || ext == "aac" -> id3Gain(f, total)
            ext == "flac" -> flacGain(f, total)
            ext == "ogg" || ext == "oga" || ext == "opus" -> oggGain(f, total)
            else -> null
        }
        return gain
    }

    // ---------------------------------------------------------------- tag value

    private val leadingDecimal = Regex("^[+-]?\\d+(?:[.,]\\d+)?")

    /**
     * Reads the leading signed decimal of a gain tag ("-7.23 dB", "-7.23dB", "+3.1 dB", plain "-7.23") and ignores
     * whatever trails it, then clamps to [MIN_DB]..[MAX_DB].
     */
    private fun parseGain(raw: String?): Double? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val hit = leadingDecimal.find(text) ?: return null
        val value = hit.value.replace(',', '.').toDoubleOrNull() ?: return null
        if (!value.isFinite()) return null
        return value.coerceIn(MIN_DB, MAX_DB)
    }

    /**
     * The track gain when the file declares one. Album gain is only a fallback for files tagged per album and with no
     * per-track value, which is common for a rip done in one go; a track value always wins so a song is never shifted
     * twice.
     */
    private fun pickGain(track: String?, album: String?): Double? = parseGain(track) ?: parseGain(album)

    // ---------------------------------------------------------------- ID3v2

    /**
     * ID3v2.3 or 2.4 tag: gain lives in TXXX ("user defined text") frames whose description names it.
     *
     * A tag with the unsynchronisation flag is skipped outright: its payload bytes are escaped and a gain value is not
     * worth un-escaping. Frames are walked by their own size field, so an unknown frame type is simply stepped over,
     * and walking stops at padding, which is where the recorded frames end.
     */
    private fun id3Gain(f: RandomSource, fileLen: Long): Double? {
        val header = readAt(f, 0, 10) ?: return null
        if (header.ascii(0, 3) != "ID3") return null
        val major = header[3].toInt() and 0xFF
        if (major != 3 && major != 4) return null
        val flags = header[5].toInt() and 0xFF
        if (flags and 0x80 != 0) return null
        val tagSize = syncsafe(header, 6).toLong()
        if (tagSize <= 0 || tagSize > fileLen) return null
        val body = readAt(f, 10, tagSize.coerceAtMost(MAX_READ.toLong()).toInt()) ?: return null

        val v4 = major == 4
        var pos = 0
        if (flags and 0x40 != 0) {
            // Extended header: v2.4 counts its own four size bytes in the value, v2.3 does not
            if (body.size < 4) return null
            pos = if (v4) syncsafe(body, 0) else 4 + be32(body, 0)
            if (pos < 0 || pos >= body.size) return null
        }

        var track: String? = null
        var album: String? = null
        var frames = 0
        while (pos + 10 <= body.size && frames < MAX_FRAMES) {
            val id = body.ascii(pos, 4)
            if (id.isEmpty() || id[0] == '\u0000') break
            if (id.any { it.code !in 0x41..0x5A && it.code !in 0x30..0x39 }) break
            val size = if (v4) syncsafe(body, pos + 4) else be32(body, pos + 4)
            if (size <= 0) break
            val formatFlags = body[pos + 9].toInt() and 0xFF
            var at = pos + 10
            var len = size
            if (v4) {
                // Optional bytes in front of the payload, in the order the spec fixes: grouping identity, then the
                // data length indicator. Compressed or encrypted payloads cannot be decoded here, and an
                // unsynchronised one would have to be un-escaped first, so those frames are stepped over.
                if (formatFlags and 0x40 != 0) {
                    at += 1
                    len -= 1
                }
                if (formatFlags and 0x01 != 0) {
                    at += 4
                    len -= 4
                }
                if (formatFlags and 0x0E != 0) {
                    pos = at + len
                    continue
                }
            } else {
                if (formatFlags and 0x20 != 0) {
                    at += 1
                    len -= 1
                }
                if (formatFlags and 0xC0 != 0) {
                    pos = at + len
                    continue
                }
            }
            if (len <= 0 || at + len > body.size) break
            if (id == "TXXX") {
                val split = splitTxxx(body, at, len)
                if (split != null) {
                    val key = split.first.trim().uppercase()
                    if (key == KEY_TRACK) track = split.second
                    else if (key == KEY_ALBUM) album = split.second
                }
            }
            pos = at + len
            frames++
        }
        return pickGain(track, album)
    }

    /**
     * Splits a TXXX payload into its description and value. The description ends at one 0x00 for the single-byte
     * encodings and at two 0x00 bytes for the UTF-16 ones, so the scan steps by the encoding's unit size.
     */
    private fun splitTxxx(payload: ByteArray, at: Int, len: Int): Pair<String, String>? {
        if (len < 2) return null
        val encoding = payload[at].toInt() and 0xFF
        val start = at + 1
        val end = at + len
        val wide = encoding == 1 || encoding == 2
        var descEnd = -1
        var i = start
        while (i < end) {
            if (payload[i].toInt() == 0) {
                if (!wide) {
                    descEnd = i
                    break
                }
                if (i + 1 < end && payload[i + 1].toInt() == 0) {
                    descEnd = i
                    break
                }
                i += 2
            } else {
                i += if (wide) 2 else 1
            }
        }
        if (descEnd < 0) return null
        val desc = decodeText(payload, start, descEnd - start, encoding) ?: return null
        val valueAt = descEnd + if (wide) 2 else 1
        if (valueAt >= end) return null
        val value = decodeText(payload, valueAt, end - valueAt, encoding) ?: return null
        return desc to value
    }

    private fun decodeText(b: ByteArray, at: Int, len: Int, encoding: Int): String? {
        if (len <= 0 || at < 0 || at + len > b.size) return null
        return runCatching {
            when (encoding) {
                0 -> String(b, at, len, Charsets.ISO_8859_1)
                1 -> String(b, at, len, Charsets.UTF_16)
                2 -> String(b, at, len, Charsets.UTF_16BE)
                3 -> String(b, at, len, Charsets.UTF_8)
                else -> null
            }
        }.getOrNull()?.trimEnd('\u0000')
    }

    // ---------------------------------------------------------------- FLAC

    /** "fLaC" marker, then metadata blocks; block type 4 is the Vorbis comment block holding the tags. */
    private fun flacGain(f: RandomSource, fileLen: Long): Double? {
        val marker = readAt(f, 0, 4) ?: return null
        if (marker.ascii(0, 4) != "fLaC") return null
        var pos = 4L
        var blocks = 0
        while (pos + 4 <= fileLen && blocks < MAX_BOXES) {
            val head = readAt(f, pos, 4) ?: return null
            val last = head[0].toInt() and 0x80 != 0
            val type = head[0].toInt() and 0x7F
            val len = ((head[1].toInt() and 0xFF) shl 16) or
                ((head[2].toInt() and 0xFF) shl 8) or
                (head[3].toInt() and 0xFF)
            if (type == 4) {
                // A comment block that cannot be read whole is skipped rather than fatal: later blocks could still
                // hold a usable tag, and this object never fails loudly on a damaged file.
                val block = readAt(f, pos + 4, len)
                if (block != null) vorbisGain(block, 0, block.size)?.let { return it }
            }
            pos += 4 + len
            blocks++
            if (last) break
        }
        return null
    }

    // ---------------------------------------------------------------- Vorbis comments

    /**
     * One Vorbis comment structure: little-endian vendor length and vendor string, then the entry count and the
     * entries themselves as length-prefixed UTF-8 `KEY=VALUE` strings. Keys are compared upper case, so taggers that
     * write lower case names match as well.
     */
    private fun vorbisGain(b: ByteArray, at: Int, end: Int): Double? {
        var p = at
        if (p < 0 || end > b.size || p + 4 > end) return null
        val vendorLen = le32(b, p)
        p += 4
        if (vendorLen < 0 || p.toLong() + vendorLen > end.toLong()) return null
        p += vendorLen
        if (p + 4 > end) return null
        val count = le32(b, p)
        p += 4
        if (count < 0 || count > MAX_COMMENTS) return null

        var track: String? = null
        var album: String? = null
        var i = 0
        while (i < count && p + 4 <= end) {
            val len = le32(b, p)
            p += 4
            if (len < 0 || p.toLong() + len > end.toLong()) return null
            val eq = indexOf(b, p, p + len, '=')
            if (eq > p) {
                val key = String(b, p, eq - p, Charsets.ISO_8859_1).uppercase()
                val value = String(b, eq + 1, p + len - eq - 1, Charsets.UTF_8)
                if (key == KEY_TRACK) track = value
                else if (key == KEY_ALBUM) album = value
            }
            p += len
            i++
        }
        return pickGain(track, album)
    }

    private fun indexOf(b: ByteArray, from: Int, to: Int, ch: Char): Int {
        val target = ch.code.toByte()
        for (i in from until to) if (b[i] == target) return i
        return -1
    }

    // ---------------------------------------------------------------- Ogg

    /**
     * Walks Ogg pages and reassembles packets, because a comment header may be split over several pages by its lacing
     * table. Only the first few packets are looked at: the identifying and comment headers are packet one and two in
     * both Vorbis and Opus, so the loop gives up long before the audio.
     */
    private fun oggGain(f: RandomSource, fileLen: Long): Double? {
        var pos = 0L
        var pages = 0
        var packets = 0
        val packet = ByteArrayOutputStream()
        while (pos + 27 <= fileLen && pages < MAX_PAGES) {
            val head = readAt(f, pos, 27) ?: return null
            if (head.ascii(0, 4) != "OggS") return null
            val segments = head[26].toInt() and 0xFF
            if (segments == 0) return null
            val table = readAt(f, pos + 27, segments) ?: return null
            var bodyLen = 0
            for (s in 0 until segments) bodyLen += table[s].toInt() and 0xFF
            if (bodyLen > MAX_READ) return null
            if (bodyLen > 0) {
                val body = readAt(f, pos + 27 + segments, bodyLen) ?: return null
                var offset = 0
                for (s in 0 until segments) {
                    val lacing = table[s].toInt() and 0xFF
                    packet.write(body, offset, lacing)
                    offset += lacing
                    if (lacing == 255) continue
                    if (packet.size() > MAX_READ) return null
                    val done = packet.toByteArray()
                    packet.reset()
                    oggPacketGain(done)?.let { return it }
                    packets++
                    if (packets >= MAX_PACKETS) return null
                }
            }
            pos += 27 + segments + bodyLen
            pages++
        }
        return null
    }

    private fun oggPacketGain(packet: ByteArray): Double? {
        val at = when {
            packet.size >= 7 && (packet[0].toInt() and 0xFF) == 3 && packet.ascii(1, 6) == "vorbis" -> 7
            packet.size >= 8 && packet.ascii(0, 8) == "OpusTags" -> 8
            else -> return null
        }
        return vorbisGain(packet, at, packet.size)
    }

    // ---------------------------------------------------------------- MP4 ilst

    /**
     * ISO base media file. The freeform ReplayGain atoms sit under `moov` -> `udta` -> `meta` -> `ilst` (or `moov` ->
     * `meta` -> `ilst`), so only that chain is descended into; every box is read by seeking, never by loading the file.
     */
    private fun mp4Gain(f: RandomSource, fileLen: Long): Double? = ilstGain(f, 0, fileLen, 0)

    private fun ilstGain(f: RandomSource, start: Long, limit: Long, depth: Int): Double? {
        if (depth > 8) return null
        var pos = start
        var boxes = 0
        while (pos + 8 <= limit && boxes < MAX_BOXES) {
            val box = boxAt(f, pos, limit) ?: return null
            when (box.type) {
                "ilst" -> freeformGain(f, box)?.let { return it }
                "moov", "udta", "meta" -> {
                    // "meta" is a full box: four version/flags bytes come before its children
                    val inner = if (box.type == "meta") box.dataStart + 4 else box.dataStart
                    if (inner + 8 <= box.end) ilstGain(f, inner, box.end, depth + 1)?.let { return it }
                }
            }
            pos = box.end
            boxes++
        }
        return null
    }

    /**
     * The `ilst` children are one box per tag, named by the tag. ReplayGain is a freeform `----` item whose `mean` and
     * `name` children identify it and whose `data` child holds the text.
     */
    private fun freeformGain(f: RandomSource, ilst: Box): Double? {
        var pos = ilst.dataStart
        var track: String? = null
        var album: String? = null
        var items = 0
        while (pos + 8 <= ilst.end && items < MAX_ITEMS) {
            val item = boxAt(f, pos, ilst.end) ?: return null
            if (item.type == "----") {
                val value = freeformValue(f, item)
                if (value != null) {
                    if (value.first == KEY_TRACK) track = value.second
                    else if (value.first == KEY_ALBUM) album = value.second
                    if (track != null) break
                }
            }
            pos = item.end
            items++
        }
        return pickGain(track, album)
    }

    private fun freeformValue(f: RandomSource, item: Box): Pair<String, String>? {
        var pos = item.dataStart
        var mean: String? = null
        var name: String? = null
        var value: String? = null
        var children = 0
        while (pos + 8 <= item.end && children < 4) {
            val child = boxAt(f, pos, item.end) ?: return null
            when (child.type) {
                "mean" -> mean = boxText(f, child, 4)
                "name" -> name = boxText(f, child, 4)
                "data" -> value = boxText(f, child, 8)
            }
            pos = child.end
            children++
        }
        val app = mean ?: return null
        val label = name ?: return null
        val text = value ?: return null
        if (!app.trim().equals(MEAN_APPLE, ignoreCase = true)) return null
        return label.trim().uppercase() to text
    }

    /** Text of a box that carries a header before its payload (four bytes for mean/name, eight for data). */
    private fun boxText(f: RandomSource, box: Box, skip: Int): String? {
        val len = box.end - box.dataStart - skip
        if (len <= 0) return null
        val b = readAt(f, box.dataStart + skip, len.coerceAtMost(MAX_TEXT.toLong()).toInt()) ?: return null
        return String(b, 0, b.size, Charsets.UTF_8).trimEnd('\u0000')
    }

    /** One box header at [pos], bounded by [limit]; null when the size field cannot describe a real box. */
    private fun boxAt(f: RandomSource, pos: Long, limit: Long): Box? {
        val head = readAt(f, pos, 8) ?: return null
        val type = head.ascii(4, 4)
        if (type.isEmpty() || type.any { it.code < 0x20 }) return null
        var size = be32(head, 0).toLong() and 0xFFFFFFFFL
        var headerLen = 8L
        if (size == 1L) {
            val big = readAt(f, pos + 8, 8) ?: return null
            size = ((be32(big, 0).toLong() and 0xFFFFFFFFL) shl 32) or (be32(big, 4).toLong() and 0xFFFFFFFFL)
            headerLen = 16
        } else if (size == 0L) {
            // A zero size means "runs to the end of the containing box"
            size = limit - pos
        }
        if (size < headerLen) return null
        val end = pos + size
        if (end > limit || end < pos) return null
        return Box(type, pos + headerLen, end)
    }

    private class Box(val type: String, val dataStart: Long, val end: Long)

    // ---------------------------------------------------------------- platform extractor

    /**
     * Last resort for a container the parser above does not know. The retriever's documented metadata API is int-keyed
     * and has no ReplayGain entry, so this is a guarded attempt at a string-keyed read: a few vendor builds accept one,
     * the rest answer nothing. The method is looked up once, and every retriever call is wrapped, because the platform
     * extractor throws freely on odd files.
     */
    private fun platformGain(context: Context, uri: Uri, path: String?): Double? {
        val extract = platformExtract ?: return null
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                // The Context route is the only one that opens a content URI; a plain path is handed over directly
                // when that fails, because a resolver does not always resolve a file scheme.
                val fromUri = runCatching { retriever.setDataSource(context, uri) }.isSuccess
                if (!fromUri && path != null) retriever.setDataSource(path)
                parseGain(extract.invoke(retriever, PLATFORM_KEY) as? String)
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrNull()
    }

    private val platformExtract by lazy {
        runCatching { MediaMetadataRetriever::class.java.getMethod("extractMetadata", String::class.java) }
            .getOrNull()
    }

    // ---------------------------------------------------------------- IO layer

    /**
     * Bytes that can be seeked and read without being held in memory. Three ways to reach the same file: a path the app
     * opens itself, a content provider's descriptor for a MediaStore URI, and the whole array only when a provider
     * cannot seek.
     */
    private interface RandomSource {
        fun length(): Long

        /** The [len] bytes at [pos], or null when they are not all there or the read fails. */
        fun readAt(pos: Long, len: Int): ByteArray?

        fun close()
    }

    /** A file the app opens itself: every download, and any path that is not a provider URI. */
    private class FileSource private constructor(private val raf: RandomAccessFile) : RandomSource {
        override fun length(): Long = runCatching { raf.length() }.getOrDefault(0L)

        override fun readAt(pos: Long, len: Int): ByteArray? {
            if (len <= 0 || len > MAX_READ) return null
            if (pos < 0 || pos > length() - len) return null
            return runCatching {
                raf.seek(pos)
                val out = ByteArray(len)
                raf.readFully(out)
                out
            }.getOrNull()
        }

        override fun close() {
            runCatching { raf.close() }
        }

        companion object {
            fun open(file: File): FileSource? = runCatching { FileSource(RandomAccessFile(file, "r")) }.getOrNull()
        }
    }

    /**
     * A content provider's descriptor, read through its channel: [FileChannel.position] is the seek, so a MediaStore
     * file on an ordinary volume is read in place and a 200 MB FLAC costs a few kilobytes of IO.
     *
     * The stream owns the descriptor ([ParcelFileDescriptor.AutoCloseInputStream]), so it is the only thing closed:
     * closing both would close the same fd twice, which on Android can close whatever recycled the number.
     */
    private class ChannelSource private constructor(
        private val stream: ParcelFileDescriptor.AutoCloseInputStream,
        private val channel: FileChannel,
    ) : RandomSource {
        override fun length(): Long = runCatching { channel.size() }.getOrDefault(0L)

        override fun readAt(pos: Long, len: Int): ByteArray? {
            if (len <= 0 || len > MAX_READ) return null
            if (pos < 0 || pos > length() - len) return null
            return runCatching {
                channel.position(pos)
                val buffer = ByteBuffer.allocate(len)
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer) <= 0) return null
                }
                buffer.array()
            }.getOrNull()
        }

        override fun close() {
            runCatching { stream.close() }
        }
    }

    /** Bytes already in memory, used only when a provider handed out something that cannot seek. */
    private class MemorySource(private val data: ByteArray) : RandomSource {
        override fun length(): Long = data.size.toLong()

        override fun readAt(pos: Long, len: Int): ByteArray? {
            if (len <= 0 || len > MAX_READ) return null
            if (pos < 0 || pos + len > data.size.toLong()) return null
            val from = pos.toInt()
            return data.copyOfRange(from, from + len)
        }

        override fun close() {
            // nothing to release: the bytes are a plain array
        }
    }

    /**
     * Opens the descriptor behind [uri]. A provider may hand out a pipe rather than a file, in which case seeking throws
     * and nothing is left but a capped copy in memory; a slow answer is better than a wrong one, and MediaStore files on
     * an ordinary volume take the seekable route.
     */
    private fun openContent(resolver: ContentResolver, uri: Uri): RandomSource? {
        val pfd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
        if (pfd != null) {
            val stream = runCatching { ParcelFileDescriptor.AutoCloseInputStream(pfd) }.getOrNull()
            if (stream != null) {
                val channel = stream.channel
                val seekable = runCatching {
                    channel.position(0)
                    channel.size()
                }.isSuccess
                if (seekable) return ChannelSource(stream, channel)
                // Closing the stream closes the descriptor it owns, so nothing is left open here.
                runCatching { stream.close() }
            } else {
                runCatching { pfd.close() }
            }
        }
        return openInMemory(resolver, uri)
    }

    /** The rare path: the whole file as one array, at most [MAX_READ] bytes, or nothing. */
    private fun openInMemory(resolver: ContentResolver, uri: Uri): RandomSource? = runCatching {
        resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                out.write(chunk, 0, n)
                if (out.size() > MAX_READ) return null
            }
            MemorySource(out.toByteArray())
        }
    }.getOrNull()

    private fun readAt(f: RandomSource, pos: Long, len: Int): ByteArray? {
        if (len <= 0 || len > MAX_READ || pos < 0) return null
        return f.readAt(pos, len)
    }

    private fun ByteArray.ascii(at: Int, len: Int): String =
        if (at < 0 || len <= 0 || at + len > size) "" else String(this, at, len, Charsets.ISO_8859_1)

    private fun be32(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or
            ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or
            (b[at + 3].toInt() and 0xFF)

    private fun le32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or
            ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or
            ((b[at + 3].toInt() and 0xFF) shl 24)

    /** ID3's four synchsafe bytes: seven bits each, so no 0xFF pattern can appear inside a size field. */
    private fun syncsafe(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0x7F) shl 21) or
            ((b[at + 1].toInt() and 0x7F) shl 14) or
            ((b[at + 2].toInt() and 0x7F) shl 7) or
            (b[at + 3].toInt() and 0x7F)
}
