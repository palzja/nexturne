package com.nocturne.music.feature.local

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.nocturne.music.core.settings.Pref
import com.nocturne.music.core.settings.Prefs
import java.util.Locale

/**
 * Music folders the user picked with the system folder picker (SAF), on top of what MediaStore already indexes.
 *
 * Why this exists: `LocalScanner` only reads `MediaStore.Audio`, so a folder the media index skips - a download
 * folder, a folder on a card the index did not rescan, a shared folder - simply had no way into the library.
 *
 * Ids: a SAF document has no MediaStore id, and `LocalFileEntity.mediaId` is a `Long` primary key that song ids are
 * built from (`local:<mediaId>`). Changing that column would mean a schema change under
 * `fallbackToDestructiveMigration`, which would wipe the library. MediaStore ids are always positive, so a document
 * gets a **negative** id derived from its tree and document id: collision-free in practice, and the existing tables
 * carry it without a migration.
 */
internal object SafRoots {
    /** Tree URIs the user granted, as strings (the picker hands out a tree per folder). */
    val Roots = Pref.stringSet("local_saf_roots", emptySet())

    /** Deeper trees are not walked: a music library is not a filesystem dump. */
    private const val MAX_DEPTH = 12

    /** A hard stop for a tree that turns out to be huge, so one scan cannot run for minutes. */
    private const val MAX_FILES = 20_000

    private val audioExtensions =
        setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus", "wav", "wave", "alac", "aiff", "aif", "ape", "wv", "mka", "mp4", "3gp")

    /** One audio file found under a tree. [uri] is the document's own content URI, playable as it is. */
    internal class Doc(
        val tree: String,
        val documentId: String,
        val name: String,
        /** Path inside the tree, e.g. "Band/Album/", used as the folder the app groups by. */
        val folder: String,
        val sizeBytes: Long,
        val dateModified: Long,
    ) {
        /** The stable negative id described on [SafRoots]. */
        val mediaId: Long
            get() {
                // 64-bit FNV-1a over tree + document id, forced negative and kept away from 0 (which some code reads
                // as "no id")
                var hash = -0x340d631b7bdddcdbL
                for (ch in (tree + "\u0000" + documentId)) {
                    hash = hash xor ch.code.toLong()
                    hash *= 0x100000001b3L
                }
                val candidate = -(Math.abs(hash) + 1)
                return if (candidate == 0L) -1L else candidate
            }
    }

    /** The trees the user granted, newest first, as they were stored. */
    fun roots(prefs: Prefs): List<String> = prefs.now(Roots).filter { it.isNotBlank() }.sorted()

    suspend fun add(prefs: Prefs, tree: Uri) {
        prefs.set(Roots, prefs.now(Roots) + tree.toString())
    }

    suspend fun remove(prefs: Prefs, tree: String) {
        prefs.set(Roots, prefs.now(Roots) - tree)
    }

    /**
     * Walks every granted tree and returns the audio documents. A tree that throws (a revoked grant, a card that was
     * pulled out) is skipped and logged: one broken tree must not stop the scan of the others.
     */
    fun walk(context: Context, trees: List<String>): List<Doc> {
        val out = ArrayList<Doc>()
        for (tree in trees) {
            if (out.size >= MAX_FILES) break
            runCatching {
                val treeUri = Uri.parse(tree)
                val root = DocumentsContract.getTreeDocumentId(treeUri)
                walkDir(context, tree, treeUri, root, "", 0, out)
            }.onFailure { Log.w("NocturneSaf", "tree $tree could not be read", it) }
        }
        return out
    }

    private fun walkDir(context: Context, tree: String, treeUri: Uri, parentId: String, path: String, depth: Int, out: MutableList<Doc>) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        val projection =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
        val dirs = ArrayList<Pair<String, String>>()
        context.contentResolver.query(children, projection, null, null, null)?.use { c ->
            val idAt = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameAt = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeAt = c.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeAt = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
            val dateAt = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (c.moveToNext()) {
                if (out.size >= MAX_FILES) break
                val id = c.getString(idAt) ?: continue
                val name = c.getString(nameAt).orEmpty()
                val mime = c.getString(mimeAt).orEmpty()
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    dirs.add(id to name)
                    continue
                }
                // the platform is the authority on "this is audio"; the extension check catches providers that report
                // application/octet-stream for everything
                val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                val isAudio = mime.startsWith("audio/") || mime == "application/ogg" || ext in audioExtensions
                if (!isAudio) continue
                val size = if (sizeAt >= 0 && !c.isNull(sizeAt)) c.getLong(sizeAt) else 0L
                val modified = if (dateAt >= 0 && !c.isNull(dateAt)) c.getLong(dateAt) else 0L
                out.add(Doc(tree, id, name, path, size, modified))
            }
        }
        for ((id, name) in dirs) walkDir(context, tree, treeUri, id, path + name + "/", depth + 1, out)
    }
}
