package com.livingroom.player

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

internal fun flacComments(stream: InputStream): Map<String, String> {
    val input = DataInputStream(stream)
    if (input.readInt() != 0x664c6143) return emptyMap() // fLaC
    while (true) {
        val header = input.readUnsignedByte()
        val length = (input.readUnsignedShort() shl 8) or input.readUnsignedByte()
        if ((header and 0x7f) == 4) {
            if (length > 1_048_576) return emptyMap()
            val block = ByteArray(length).also(input::readFully)
            val fields = ByteBuffer.wrap(block).order(ByteOrder.LITTLE_ENDIAN)
            fun field(): String {
                val size = fields.int
                require(size in 0..fields.remaining())
                return ByteArray(size).also { fields.get(it) }.toString(Charsets.UTF_8)
            }
            field() // Vendor string
            val count = fields.int
            require(count in 0..(fields.remaining() / 4))
            return buildMap {
                repeat(count) {
                    val comment = field()
                    val key = comment.substringBefore('=').uppercase(Locale.ROOT)
                    val value = comment.substringAfter('=', "").trim()
                    if (key in listOf("TITLE", "ARTIST", "ALBUM") && value.isNotEmpty() && key !in this) put(key, value)
                }
            }
        }
        if ((header and 0x80) != 0) return emptyMap()
        var remaining = length
        while (remaining > 0) {
            val skipped = input.skipBytes(remaining)
            if (skipped == 0) {
                input.readByte()
                remaining--
            } else remaining -= skipped
        }
    }
}
