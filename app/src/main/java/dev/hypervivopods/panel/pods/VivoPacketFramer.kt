package dev.hypervivopods.panel.pods

/**
 * Splits an RFCOMM byte stream into individual vivo GAIA frames.
 *
 * GAIA frame: FF [version] [flags] [payloadLen] [vendor 2B] [cmd 2B] [payload...]
 * Total frame length = 8 + payloadLen. Frames may arrive concatenated or fragmented
 * across RFCOMM reads, so we keep a rolling [pending] buffer.
 *
 * Notification envelopes (FF 13 01 / FF 11 01 ...) are themselves valid frames whose
 * payloadLen covers the embedded inner frame; they are emitted whole and unwrapped by
 * [VivoProtocol.parse].
 */
internal class VivoPacketFramer {
    private var pending = ByteArray(0)

    fun append(bytes: ByteArray, length: Int): List<ByteArray> {
        if (length <= 0) return emptyList()
        pending += bytes.copyOf(length)
        val frames = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < pending.size) {
            // Skip until a preamble.
            if ((pending[offset].toInt() and 0xFF) != VivoProtocol.PREAMBLE) {
                offset++
                continue
            }
            if (pending.size - offset < 8) break // need at least the 8-byte header
            val flags = pending[offset + 2].toInt() and 0xFF
            val end = if (flags == 0x01) {
                // Notification envelope: FF [type] 01 [inner FF frame] [checksum].
                // Inner frame starts at offset+3; its payloadLen is at offset+6.
                // Total = 3 (envelope hdr) + (8 + innerLen) + 1 (checksum).
                if (pending.size - offset < 12) break
                offset + 12 + (pending[offset + 6].toInt() and 0xFF)
            } else {
                // Flat frame: FF [ver] 00 [len] [vendor 2B] [cmd 2B] [payload]
                offset + 8 + (pending[offset + 3].toInt() and 0xFF)
            }
            if (end > pending.size) break // incomplete frame, wait for more bytes
            frames += pending.copyOfRange(offset, end)
            offset = end
        }
        if (offset > 0) {
            pending = pending.copyOfRange(offset, pending.size)
        }
        return frames
    }

    fun reset() {
        pending = ByteArray(0)
    }
}
