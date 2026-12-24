package com.audiosync.app.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

data class LiveAudioFrame(
    val seq: Int,
    val targetMasterTimeMs: Long,
    val opusPayload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LiveAudioFrame) return false
        return seq == other.seq &&
            targetMasterTimeMs == other.targetMasterTimeMs &&
            opusPayload.contentEquals(other.opusPayload)
    }

    override fun hashCode(): Int {
        var result = seq
        result = 31 * result + targetMasterTimeMs.hashCode()
        result = 31 * result + opusPayload.contentHashCode()
        return result
    }
}

/**
 * Encodes and decodes binary live Opus audio frames with a fixed 14-byte Big-Endian header:
 * - bytes 0..1: magic/version (0x41, 0x53 -> "AS" v1)
 * - bytes 2..5: sequence number (Int, Big-Endian)
 * - bytes 6..13: targetMasterTimeMs (Long, Big-Endian)
 * - bytes 14..N: Opus payload bytes
 */
object LiveAudioFrameCodec {
    const val HEADER_SIZE_BYTES = 14
    const val MAGIC_BYTE_0: Byte = 0x41 // 'A'
    const val MAGIC_BYTE_1: Byte = 0x53 // 'S'

    fun encode(seq: Int, targetMasterTimeMs: Long, opusPayload: ByteArray): ByteArray {
        require(opusPayload.isNotEmpty()) { "Opus payload must not be empty" }
        val buffer = ByteBuffer.allocate(HEADER_SIZE_BYTES + opusPayload.size)
            .order(ByteOrder.BIG_ENDIAN)
        buffer.put(MAGIC_BYTE_0)
        buffer.put(MAGIC_BYTE_1)
        buffer.putInt(seq)
        buffer.putLong(targetMasterTimeMs)
        buffer.put(opusPayload)
        return buffer.array()
    }

    fun encode(frame: LiveAudioFrame): ByteArray =
        encode(frame.seq, frame.targetMasterTimeMs, frame.opusPayload)

    fun decode(bytes: ByteArray): LiveAudioFrame? {
        if (bytes.size <= HEADER_SIZE_BYTES) return null
        if (bytes[0] != MAGIC_BYTE_0 || bytes[1] != MAGIC_BYTE_1) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.position(2)
        val seq = buffer.int
        val targetMasterTimeMs = buffer.long
        val payload = ByteArray(bytes.size - HEADER_SIZE_BYTES)
        buffer.get(payload)
        return LiveAudioFrame(
            seq = seq,
            targetMasterTimeMs = targetMasterTimeMs,
            opusPayload = payload
        )
    }
}
