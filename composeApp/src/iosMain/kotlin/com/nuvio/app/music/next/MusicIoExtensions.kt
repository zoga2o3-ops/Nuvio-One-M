package com.nuvio.app.music.next

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.StringReader

internal fun String.reader(): StringReader = StringReader(this)

internal fun File.deleteRecursively(): Boolean {
    if (!exists) return true
    if (isDirectory) {
        listFiles()?.forEach { it.deleteRecursively() }
    }
    return delete()
}

internal fun File.walkTopDown(): Sequence<File> = sequence {
    yield(this@walkTopDown)
    if (isDirectory) {
        listFiles()?.forEach { yieldAll(it.walkTopDown()) }
    }
}

internal fun File.walkBottomUp(): Sequence<File> = sequence {
    if (isDirectory) {
        listFiles()?.forEach { yieldAll(it.walkBottomUp()) }
    }
    yield(this@walkBottomUp)
}

internal fun File.copyTo(target: File, overwrite: Boolean = false): File {
    if (target.exists && !overwrite) throw java.io.IOException("Target already exists: ${target.path}")
    target.parentFile?.mkdirs()
    if (isDirectory) {
        target.mkdirs()
        listFiles()?.forEach { it.copyTo(File(target, it.name), overwrite) }
    } else {
        target.writeBytes(readBytes())
    }
    return target
}

internal fun File.copyRecursively(target: File, overwrite: Boolean = false): Boolean = runCatching {
    copyTo(target, overwrite)
}.isSuccess

internal fun InputStream.copyTo(out: OutputStream, bufferSize: Int = 8192): Long {
    val buffer = ByteArray(bufferSize.coerceAtLeast(1))
    var total = 0L
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        out.write(buffer, 0, read)
        total += read
    }
    return total
}

internal fun File.reader(): StringReader = StringReader(readText())

internal inline fun <T : java.io.Closeable?, R> T.use(block: (T) -> R): R {
    try {
        return block(this)
    } finally {
        runCatching { this?.close() }
    }
}
