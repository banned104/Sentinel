package com.sentinel.recorder.audio

class PreRollRingBuffer(val capacitySamples: Int) {

    init {
        require(capacitySamples >= 0) { "capacitySamples must be non-negative, got $capacitySamples" }
    }

    private val buffer = ShortArray(capacitySamples)
    private var writePos = 0

    var size: Int = 0
        private set

    fun write(frame: ShortArray) {
        if (capacitySamples == 0 || frame.isEmpty()) return

        if (frame.size >= capacitySamples) {
            frame.copyInto(
                destination = buffer,
                destinationOffset = 0,
                startIndex = frame.size - capacitySamples,
                endIndex = frame.size
            )
            writePos = 0
            size = capacitySamples
            return
        }

        val firstChunk = minOf(frame.size, capacitySamples - writePos)
        frame.copyInto(
            destination = buffer,
            destinationOffset = writePos,
            startIndex = 0,
            endIndex = firstChunk
        )

        val remaining = frame.size - firstChunk
        if (remaining > 0) {
            frame.copyInto(
                destination = buffer,
                destinationOffset = 0,
                startIndex = firstChunk,
                endIndex = frame.size
            )
        }

        writePos = (writePos + frame.size) % capacitySamples
        size = minOf(size + frame.size, capacitySamples)
    }

    fun drainToArray(): ShortArray {
        val result = snapshotTail(size)
        clear()
        return result
    }

    fun snapshotTail(numSamples: Int): ShortArray {
        if (numSamples <= 0 || size == 0) return ShortArray(0)

        val count = minOf(numSamples, size)
        val result = ShortArray(count)
        val startPos = (writePos - count + capacitySamples) % capacitySamples
        val firstPart = minOf(count, capacitySamples - startPos)

        buffer.copyInto(
            destination = result,
            destinationOffset = 0,
            startIndex = startPos,
            endIndex = startPos + firstPart
        )

        if (firstPart < count) {
            buffer.copyInto(
                destination = result,
                destinationOffset = firstPart,
                startIndex = 0,
                endIndex = count - firstPart
            )
        }

        return result
    }

    fun clear() {
        writePos = 0
        size = 0
    }
}
