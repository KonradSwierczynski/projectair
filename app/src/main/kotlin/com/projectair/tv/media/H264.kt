package com.projectair.tv.media

/** Helpers for H.264 data in Annex-B format (NAL units separated by start codes). */
object H264 {
    private const val NAL_SPS = 7
    private const val NAL_PPS = 8

    /**
     * If [data] begins with a sequence parameter set, returns the leading
     * parameter sets (SPS and PPS, each with its start code), which is what a
     * decoder needs as its configuration. Returns null for any other packet.
     *
     * AirPlay senders put SPS and PPS in front of every keyframe, so a
     * non-null result also means "this packet starts a keyframe".
     */
    fun parameterSets(data: ByteArray): ByteArray? {
        val first = nalStart(data, 0) ?: return null
        if (first.offset != 0 || nalType(data, first) != NAL_SPS) return null

        var end = data.size
        var position = first.payload
        while (true) {
            val next = nalStart(data, position) ?: break
            val type = nalType(data, next)
            if (type != NAL_SPS && type != NAL_PPS) {
                end = next.offset
                break
            }
            position = next.payload
        }
        return data.copyOfRange(0, end)
    }

    /**
     * Splits the result of [parameterSets] into the SPS and the rest (the PPS),
     * each still carrying its start code. The second part is null if there is
     * only one NAL unit.
     */
    fun splitParameterSets(parameterSets: ByteArray): Pair<ByteArray, ByteArray?> {
        val first = nalStart(parameterSets, 0) ?: return parameterSets to null
        val second = nalStart(parameterSets, first.payload) ?: return parameterSets to null
        return parameterSets.copyOfRange(0, second.offset) to
            parameterSets.copyOfRange(second.offset, parameterSets.size)
    }

    /** Position of a start code: [offset] is where it begins, [payload] where the NAL unit begins. */
    private class Start(val offset: Int, val payload: Int)

    private fun nalType(data: ByteArray, start: Start): Int =
        if (start.payload < data.size) data[start.payload].toInt() and 0x1F else -1

    /** Finds the next 00 00 01 or 00 00 00 01 start code at or after [from]. */
    private fun nalStart(data: ByteArray, from: Int): Start? {
        var i = from
        while (i + 2 < data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) return Start(i, i + 3)
                if (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) {
                    return Start(i, i + 4)
                }
            }
            i++
        }
        return null
    }
}
