package com.multiroute.hook

import java.io.File

/**
 * Leaf-lock cached file snapshot keyed by `(exists, lastModified, length)` with optional stat
 * throttling (`minStatIntervalMs`). Never invokes `readText()` or [parse] unless the file metadata
 * actually changed or `force = true`.
 */
internal class CachedFileSnapshot<T>(
    private val path: String,
    private val defaultValue: T,
    private val minStatIntervalMs: Long = 0L,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val onError: ((Throwable) -> Unit)? = null,
    private val parse: (String) -> T
) {
    data class ReadResult<T>(
        val value: T,
        val exists: Boolean,
        val changed: Boolean
    )

    private val lock = Any()
    private var initialized = false
    private var invalidated = false
    private var lastStatCheckMs = 0L
    private var cachedExists = false
    private var cachedLastModified = -1L
    private var cachedLength = -1L
    private var cachedValue: T = defaultValue

    fun read(force: Boolean = false): ReadResult<T> {
        val checkNow = nowMs()
        synchronized(lock) {
            if (!force && !invalidated && initialized && minStatIntervalMs > 0L && checkNow - lastStatCheckMs < minStatIntervalMs) {
                return ReadResult(value = cachedValue, exists = cachedExists, changed = false)
            }
        }

        val file = File(path)
        val exists = file.isFile
        val mtime = if (exists) file.lastModified() else -1L
        val len = if (exists) file.length() else -1L

        synchronized(lock) {
            lastStatCheckMs = checkNow
            if (!force && !invalidated && initialized && exists == cachedExists && mtime == cachedLastModified && len == cachedLength) {
                return ReadResult(value = cachedValue, exists = cachedExists, changed = false)
            }
            if (!exists) {
                val changed = !initialized || cachedExists
                invalidated = false
                initialized = true
                cachedExists = false
                cachedLastModified = -1L
                cachedLength = -1L
                cachedValue = defaultValue
                return ReadResult(value = defaultValue, exists = false, changed = changed)
            }
            return try {
                val raw = file.readText()
                val parsed = parse(raw)
                val changed = !initialized || !cachedExists || parsed != cachedValue
                invalidated = false
                initialized = true
                cachedExists = true
                cachedLastModified = mtime
                cachedLength = len
                cachedValue = parsed
                ReadResult(value = parsed, exists = true, changed = changed)
            } catch (t: Throwable) {
                onError?.invoke(t)
                ReadResult(value = cachedValue, exists = true, changed = false)
            }
        }
    }

    fun invalidate() {
        synchronized(lock) {
            invalidated = true
        }
    }
}
