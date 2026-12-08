package com.fastshare.app.preload

import java.io.File
import java.io.OutputStream

/**
 * Hidden ciphertext cache on a receiver. [root] is app-private (noBackupFilesDir/preload):
 * never MediaStore, never the gallery, never backed up. Entries hold ciphertext only and are
 * removed on discard, after [ttlMs], and all at once on app start ([purgeAll]).
 */
class PreloadCache(
    private val root: File,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS
) {
    private val created = mutableMapOf<String, Long>()
    private val complete = mutableSetOf<String>()
    private val lock = Any()

    /** Opens the ciphertext file of one part for writing; ids are validated so no path escapes [root]. */
    fun openPart(preloadId: String, part: String): OutputStream {
        val file = partFile(preloadId, part)
        synchronized(lock) {
            file.parentFile?.mkdirs()
            created.putIfAbsent(preloadId, nowMs())
        }
        return file.outputStream()
    }

    fun partFile(preloadId: String, part: String): File {
        require(ID.matches(preloadId)) { "bad preload id" }
        require(part == PREVIEW || part == FULL) { "bad part" }
        return File(File(root, preloadId), "$part.bin")
    }

    /** Marks a preload whose full part was written and closed; only then may a drop claim it. */
    fun markComplete(preloadId: String) {
        require(ID.matches(preloadId)) { "bad preload id" }
        synchronized(lock) { complete += preloadId }
    }

    /** True only after [markComplete] and while the full ciphertext is still on disk. */
    fun isComplete(preloadId: String): Boolean =
        ID.matches(preloadId) && synchronized(lock) { preloadId in complete } && partFile(preloadId, FULL).isFile

    /** Newest complete preload whose full ciphertext is still on disk; null when none. */
    fun latestComplete(): String? {
        val ordered = synchronized(lock) { complete.filter { it in created }.sortedByDescending { created.getValue(it) } }
        return ordered.firstOrNull { partFile(it, FULL).isFile }
    }

    fun has(preloadId: String, part: String): Boolean = ID.matches(preloadId) && partFile(preloadId, part).isFile

    /** Wipes one preload; true when something was removed. */
    fun discard(preloadId: String): Boolean {
        if (!ID.matches(preloadId)) return false
        synchronized(lock) {
            created.remove(preloadId)
            complete.remove(preloadId)
        }
        val dir = File(root, preloadId)
        return dir.exists() && dir.deleteRecursively()
    }

    /** Wipes every entry older than the TTL; returns how many were removed. */
    fun purgeExpired(): Int {
        val now = nowMs()
        val stale = synchronized(lock) { created.filterValues { now - it >= ttlMs }.keys.toList() }
        return stale.count { discard(it) }
    }

    /** App start: nothing from an earlier process may survive. */
    fun purgeAll(): Int {
        synchronized(lock) {
            created.clear()
            complete.clear()
        }
        val dirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        return dirs.count { it.deleteRecursively() }
    }

    companion object {
        const val PREVIEW = "preview"
        const val FULL = "full"
        const val DEFAULT_TTL_MS = 60_000L
        private val ID = Regex("^[0-9a-f]{32}$")
    }
}
