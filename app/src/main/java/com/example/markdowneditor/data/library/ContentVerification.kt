package com.example.markdowneditor.data.library

import android.content.ContentResolver
import android.net.Uri
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal data class ContentDigest(val byteSize: Long, val sha256: String)

/** A single streaming pass for archiving, copy fallback, or verification after a write. */
internal fun InputStream.digestContents(
    buffer: ByteArray,
    destination: OutputStream? = null,
): ContentDigest {
    val digest = MessageDigest.getInstance("SHA-256")
    var bytes = 0L
    while (true) {
        val count = read(buffer)
        if (count == -1) break
        if (count == 0) continue
        destination?.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        bytes += count
    }
    return ContentDigest(bytes, digest.digest().toHexString())
}

internal fun ContentResolver.verifyContents(uri: Uri, expected: ContentDigest, buffer: ByteArray) {
    val copied = openInputStream(uri)?.use { it.digestContents(buffer) }
        ?: throw FileNotFoundException("无法读取写入的副本")
    check(copied == expected) { "副本与原文件不一致，已保留原件" }
}
