package com.cookiegames.smartcookie.imagesearch

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Bounds-checked reader for the primitive operations recovered from AliExpress
 * q5/b.java. The APK uses big-endian primitive reads.
 *
 * This is intentionally a binary cursor, not a fabricated AHE grammar. The
 * widget/attribute record layout and several string encodings still need their
 * exact parser mappings before a complete main.ahe decoder can be implemented.
 */
class AheBinaryReader(
    private val bytes: ByteArray,
    initialPosition: Int = 0
) {
    private var cursor: Int = initialPosition

    init {
        require(initialPosition in 0..bytes.size) { "Initial AHE cursor is outside the byte array" }
    }

    val position: Int
        get() = cursor

    val remaining: Int
        get() = bytes.size - cursor

    fun readByte(): Int {
        requireAvailable(1)
        return bytes[cursor++].toInt() and 0xff
    }

    fun readShort(): Int {
        requireAvailable(2)
        val value = ((bytes[cursor].toInt() and 0xff) shl 8) or
                (bytes[cursor + 1].toInt() and 0xff)
        cursor += 2
        return value
    }

    fun readInt(): Int {
        requireAvailable(4)
        val value = ((bytes[cursor].toInt() and 0xff) shl 24) or
                ((bytes[cursor + 1].toInt() and 0xff) shl 16) or
                ((bytes[cursor + 2].toInt() and 0xff) shl 8) or
                (bytes[cursor + 3].toInt() and 0xff)
        cursor += 4
        return value
    }

    fun readLong(): Long {
        requireAvailable(8)
        var value = 0L
        for (index in 0 until 8) {
            value = (value shl 8) or (bytes[cursor + index].toLong() and 0xffL)
        }
        cursor += 8
        return value
    }

    fun readDouble(): Double {
        return java.lang.Double.longBitsToDouble(readLong())
    }

    fun readBytes(count: Int): ByteArray {
        require(count >= 0) { "Byte count cannot be negative" }
        requireAvailable(count)
        val result = bytes.copyOfRange(cursor, cursor + count)
        cursor += count
        return result
    }

    fun seek(position: Int) {
        require(position in 0..bytes.size) { "AHE seek target is outside the byte array" }
        cursor = position
    }

    fun skip(offset: Int) {
        val target = cursor.toLong() + offset.toLong()
        require(target in 0L..bytes.size.toLong()) { "AHE skip target is outside the byte array" }
        cursor = target.toInt()
    }

    fun peekBytes(count: Int): ByteArray {
        require(count >= 0) { "Byte count cannot be negative" }
        requireAvailable(count)
        return bytes.copyOfRange(cursor, cursor + count)
    }

    private fun requireAvailable(count: Int) {
        require(count <= remaining) {
            "Truncated AHE data: need $count bytes, only $remaining remain at offset $cursor"
        }
    }

    companion object {
        private val MAGIC = byteArrayOf(0x41, 0x48, 0x45) // ASCII "AHE"

        @JvmStatic
        fun hasAheMagic(bytes: ByteArray): Boolean {
            return bytes.size >= MAGIC.size &&
                    bytes[0] == MAGIC[0] &&
                    bytes[1] == MAGIC[1] &&
                    bytes[2] == MAGIC[2]
        }

        @JvmStatic
        fun forTemplate(bytes: ByteArray): AheBinaryReader {
            require(hasAheMagic(bytes)) { "Template does not start with the AHE magic header" }
            return AheBinaryReader(bytes, MAGIC.size)
        }
    }
}

/**
 * Immutable copy of a remotely downloaded AHE template. Keeping the original
 * bytes allows later decoding when the exact widget attribute table is known.
 */
data class AheTemplatePackage(
    val templateName: String?,
    val version: String?,
    val sourceUrl: String?,
    private val sourceBytes: ByteArray
) {
    init {
        require(AheBinaryReader.hasAheMagic(sourceBytes)) {
            "Invalid AHE template package: missing AHE header"
        }
    }

    fun bytes(): ByteArray = sourceBytes.copyOf()
    fun reader(): AheBinaryReader = AheBinaryReader.forTemplate(sourceBytes)
}
