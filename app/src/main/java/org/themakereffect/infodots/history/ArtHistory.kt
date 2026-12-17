package org.themakereffect.infodots.history

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The covers seen so far, saved at panel size (e.g. 64x64) as small PNG files
 * in the app's private storage, plus an index.json listing them newest first.
 *
 * The images are stored before the color boost, so changing the boost later
 * applies to saved covers too.
 *
 * Can be called from any thread; the functions that change things are
 * synchronized so two threads never write the index at once.
 */
class ArtHistory(context: Context) {

    data class Entry(
        val id: String,      // also the file name, without ".png"
        val title: String,
        val artist: String,
        val addedAt: Long,   // when it was last seen (ms since 1970)
        val hash: Int,       // fingerprint of the pixels, for spotting duplicates
    )

    private val dir = File(context.filesDir, "history").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")

    private val _entries = MutableStateFlow(readIndex())

    /** All saved covers, newest first. The settings screen watches this. */
    val entries: StateFlow<List<Entry>> = _entries

    init {
        // Remove any covers saved without an artist (from before add() refused them).
        val noArtist = _entries.value.filter { it.artist.isBlank() }.map { it.id }.toSet()
        if (noArtist.isNotEmpty()) {
            Log.d(TAG, "Removing ${noArtist.size} saved covers that have no artist")
            delete(noArtist)
        }
    }

    /**
     * Saves [art] (already shrunk to panel size), or, if the same cover or the
     * same song is already saved, moves that one to the front instead.
     */
    @Synchronized
    fun add(art: Bitmap, title: String, artist: String) {
        // Covers with no artist (often ads or untagged uploads) aren't kept.
        if (artist.isBlank()) return
        val hash = pixelHash(art)
        val now = System.currentTimeMillis()
        val list = _entries.value.toMutableList()

        // Same picture (e.g. another song from the same album), or the same song
        // arriving again with a sharper picture.
        val match = list.indexOfFirst {
            it.hash == hash || (title.isNotBlank() && it.title == title && it.artist == artist)
        }

        if (match >= 0) {
            val old = list.removeAt(match)
            if (old.hash != hash) writePng(old.id, art) // same song, new picture: replace it
            list.add(0, old.copy(title = title.ifBlank { old.title }, artist = artist.ifBlank { old.artist }, addedAt = now, hash = hash))
        } else {
            val id = "$now-${Integer.toHexString(hash)}"
            writePng(id, art)
            list.add(0, Entry(id, title, artist, now, hash))
            while (list.size > MAX_ENTRIES) {
                fileFor(list.removeAt(list.lastIndex).id).delete()
            }
        }
        publish(list)
    }

    /** The saved picture, or null if it's gone. */
    fun load(id: String): Bitmap? =
        fileFor(id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    @Synchronized
    fun delete(ids: Set<String>) {
        for (id in ids) fileFor(id).delete()
        publish(_entries.value.filter { it.id !in ids })
    }

    @Synchronized
    fun clear() {
        for (e in _entries.value) fileFor(e.id).delete()
        publish(emptyList())
    }

    // ---- Internals ----

    private fun fileFor(id: String) = File(dir, "$id.png")

    private fun writePng(id: String, art: Bitmap) {
        fileFor(id).outputStream().use { art.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Updates the in-memory list and writes index.json. */
    private fun publish(list: List<Entry>) {
        _entries.value = list
        val json = JSONArray()
        for (e in list) {
            json.put(
                JSONObject()
                    .put("id", e.id).put("title", e.title).put("artist", e.artist)
                    .put("addedAt", e.addedAt).put("hash", e.hash)
            )
        }
        indexFile.writeText(json.toString())
    }

    private fun readIndex(): List<Entry> = try {
        if (!indexFile.exists()) emptyList() else {
            val json = JSONArray(indexFile.readText())
            (0 until json.length()).map { i ->
                val o = json.getJSONObject(i)
                Entry(o.getString("id"), o.optString("title"), o.optString("artist"), o.getLong("addedAt"), o.getInt("hash"))
            }.filter { fileFor(it.id).exists() }
        }
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the saved covers list, starting empty: $e")
        emptyList()
    }

    /** Same pixels -> same number. Covers are deterministic once shrunk, so this spots repeats. */
    private fun pixelHash(b: Bitmap): Int {
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return 31 * (31 * b.width + b.height) + px.contentHashCode()
    }

    companion object {
        private const val TAG = "InfoDots"
        const val MAX_ENTRIES = 200
        const val UNKNOWN_ARTIST = "Unknown artist"

        /**
         * Groups covers by artist, A to Z (ignoring upper/lower case), with covers that
         * have no artist last. Within each artist, newest first.
         */
        /** Artist names compared this way, so "ABBA" and "Abba " count as the same artist. */
        fun artistKey(artist: String) = artist.trim().lowercase()

        fun groupByArtist(list: List<Entry>): List<Pair<String, List<Entry>>> =
            list.groupBy { artistKey(it.artist) }
                .entries
                .sortedWith(compareBy({ it.key.isEmpty() }, { it.key }))
                .map { (key, entries) ->
                    (if (key.isEmpty()) UNKNOWN_ARTIST else entries.first().artist.trim()) to entries
                }
    }
}
