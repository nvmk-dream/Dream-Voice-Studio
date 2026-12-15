package com.example.audio

/**
 * Pre-sized ShortArray builder that grows capacity by doubling,
 * avoiding boxed MutableList<Short> allocations during PCM synthesis.
 */
class ShortArrayBuilder(initialCapacity: Int = 4096) {
    private var buffer = ShortArray(initialCapacity.coerceAtLeast(256))
    var size: Int = 0
        private set

    fun append(chunk: ShortArray) {
        if (chunk.isEmpty()) return
        ensureCapacity(size + chunk.size)
        System.arraycopy(chunk, 0, buffer, size, chunk.size)
        size += chunk.size
    }

    fun append(sample: Short) {
        ensureCapacity(size + 1)
        buffer[size++] = sample
    }

    private fun ensureCapacity(minCapacity: Int) {
        if (minCapacity <= buffer.size) return
        var newCap = buffer.size * 2
        while (newCap < minCapacity) {
            newCap *= 2
        }
        buffer = buffer.copyOf(newCap)
    }

    fun toShortArray(): ShortArray = buffer.copyOf(size)
}
