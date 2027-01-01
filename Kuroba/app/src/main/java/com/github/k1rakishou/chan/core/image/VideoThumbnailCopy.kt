package com.github.k1rakishou.chan.core.image

import java.io.InputStream
import java.io.OutputStream
import java.io.File

// A thumbnail must never download an entire large video just to extract one frame.
internal fun InputStream.copyVideoThumbnailTo(output: OutputStream) {
  val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
  var remaining = 8 * 1024 * 1024
  while (remaining > 0) {
    val count = read(buffer, 0, minOf(buffer.size, remaining))
    if (count < 0) break
    output.write(buffer, 0, count)
    remaining -= count
  }
}

internal fun File.hasVideoThumbnailHeader(): Boolean = inputStream().use { input ->
  val header = ByteArray(8)
  var offset = 0
  while (offset < header.size) {
    val count = input.read(header, offset, header.size - offset)
    if (count <= 0) return@use false
    offset += count
  }
  val mp4 = header.copyOfRange(4, 8).toString(Charsets.US_ASCII) == "ftyp"
  val webm = header.copyOfRange(0, 4).contentEquals(byteArrayOf(0x1a, 0x45, 0xdf.toByte(), 0xa3.toByte()))
  mp4 || webm
}
