package com.sentinel.recorder.audio

interface VadFrameDetector {
    val windowSizeSamples: Int
    fun speechProbability(samples: FloatArray): Float
    fun reset() {}
}
