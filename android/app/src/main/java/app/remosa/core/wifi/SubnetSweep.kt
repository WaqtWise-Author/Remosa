package app.remosa.core.wifi

/** The addresses to ask one by one when nothing answers a broadcast. */
internal object SubnetSweep {

    /** At most this many bits are walked through: a larger network is asked only around the phone. */
    private const val SMALLEST_PREFIX = 24

    /** Every address on the network of [own] with [prefix], but for itself and those to [skip]. */
    fun addresses(own: String, prefix: Int, skip: Set<String>): List<String> {
        val me = own.split('.').fold(0) { bits, part -> (bits shl 8) or part.toInt() }
        val hostBits = 32 - prefix.coerceIn(SMALLEST_PREFIX, 32)
        val network = if (hostBits == 0) me else me and (-1 shl hostBits)
        return (1..(1 shl hostBits) - 2)
            .map { network or it }
            .filter { it != me }
            .map { "${it ushr 24}.${it shr 16 and 0xFF}.${it shr 8 and 0xFF}.${it and 0xFF}" }
            .filter { it !in skip }
    }
}
