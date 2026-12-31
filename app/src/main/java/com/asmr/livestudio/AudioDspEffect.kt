
package com.asmr.livestudio

import android.content.Context
import com.pedro.encoder.input.audio.CustomAudioEffect
import kotlin.math.abs
import kotlin.math.sqrt

class AudioDspEffect(
    context: Context,
    private val onLevelChanged: (Float) -> Unit
) : CustomAudioEffect() {

    private val prefs = context.getSharedPreferences(
        "asmr_audio_settings",
        Context.MODE_PRIVATE
    )

    @Volatile
    var noiseSuppression =
        prefs.getBoolean("noise_suppression", true)
        set(value) {
            field = value
            prefs.edit()
                .putBoolean("noise_suppression", field)
                .apply()
        }

    @Volatile
    var noiseGate =
        prefs.getBoolean("noise_gate", false)
        set(value) {
            field = value
            prefs.edit()
                .putBoolean("noise_gate", field)
                .apply()
        }

    @Volatile
    var equalizer =
        prefs.getBoolean("equalizer", true)
        set(value) {
            field = value
            prefs.edit()
                .putBoolean("equalizer", field)
                .apply()
        }

    @Volatile
    var gateThreshold =
        prefs.getInt("gate_threshold", 700)
        set(value) {
            field = value.coerceIn(100, 5000)
            prefs.edit()
                .putInt("gate_threshold", field)
                .apply()
        }

    @Volatile
    var bass =
        prefs.getInt("eq_bass", 50)
        set(value) {
            field = value.coerceIn(0, 100)
            prefs.edit()
                .putInt("eq_bass", field)
                .apply()
        }

    @Volatile
    var mid =
        prefs.getInt("eq_mid", 50)
        set(value) {
            field = value.coerceIn(0, 100)
            prefs.edit()
                .putInt("eq_mid", field)
                .apply()
        }

    @Volatile
    var treble =
        prefs.getInt("eq_treble", 50)
        set(value) {
            field = value.coerceIn(0, 100)
            prefs.edit()
                .putInt("eq_treble", field)
                .apply()
        }

    private val lowState = FloatArray(2)
    private val midState = FloatArray(2)

    override fun process(pcmBuffer: ByteArray): ByteArray {

        if (pcmBuffer.size < 2) return pcmBuffer

        val sampleCount = pcmBuffer.size / 2
        var sumSquares = 0.0

        // REAL INPUT LEVEL

        for (i in 0 until sampleCount) {
            val offset = i * 2

            val sample = (
                (pcmBuffer[offset].toInt() and 0xFF) or
                    (pcmBuffer[offset + 1].toInt() shl 8)
                ).toShort().toInt()

            sumSquares += sample.toDouble() * sample.toDouble()
        }

        val rms = sqrt(
            sumSquares / sampleCount.coerceAtLeast(1)
        )

        val level = (rms / 12000.0)
            .toFloat()
            .coerceIn(0f, 1f)

        onLevelChanged(level)

        // SETTINGS

        val useGate = noiseGate
        val useSuppression = noiseSuppression
        val useEq = equalizer

        val threshold = gateThreshold

        val lowGain = 0.4f + bass / 50f
        val midGain = 0.4f + mid / 50f
        val highGain = 0.4f + treble / 50f

        val lowAlpha = 0.08f
        val midAlpha = 0.35f

        // PROCESS PCM

        for (i in 0 until sampleCount) {

            val offset = i * 2
            val channel = i and 1

            val original = (
                (pcmBuffer[offset].toInt() and 0xFF) or
                    (pcmBuffer[offset + 1].toInt() shl 8)
                ).toShort().toInt()

            var value = original.toFloat()
            val magnitude = abs(value)

            if (useGate && magnitude < threshold) {
                value = 0f
            } else {

                if (useSuppression && magnitude < 450f) {
                    value *= 0.25f
                }

                if (useEq) {

                    lowState[channel] +=
                        lowAlpha * (value - lowState[channel])

                    midState[channel] +=
                        midAlpha * (value - midState[channel])

                    val lowBand = lowState[channel]
                    val midBand = midState[channel] - lowBand
                    val highBand = value - midState[channel]

                    value =
                        lowBand * lowGain +
                            midBand * midGain +
                            highBand * highGain
                }
            }

            val output = value.toInt()
                .coerceIn(-32768, 32767)

            pcmBuffer[offset] =
                (output and 0xFF).toByte()

            pcmBuffer[offset + 1] =
                ((output shr 8) and 0xFF).toByte()
        }

        return pcmBuffer
    }
}
