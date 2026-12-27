package org.percin.ultimatelink

import kotlin.test.Test
import kotlin.test.assertEquals

class SenderTuningTest {
    @Suppress("unused")
    enum class Preference { MAINTAIN_FRAMERATE, MAINTAIN_RESOLUTION, LIBRARY }

    class Encoding { @JvmField var maxBitrate: Int? = null }

    class Parameters {
        @JvmField var encodings: List<Encoding> = listOf(Encoding())
        @JvmField var degradationPreference: Preference? = Preference.LIBRARY
    }

    class Sender {
        private var current = Parameters()
        fun getParameters() = current
        fun setParameters(value: Parameters) { current = value }
    }

    /** Oturum içinde kalite değişince önceki profilin önceliği kalmaz. */
    @Test
    fun switchingBackRestoresLibraryPreference() {
        val sender = Sender()
        val tuning = SenderTuning(sender)
        val seen = listOf(StreamQuality.BALANCED, StreamQuality.HIGH, StreamQuality.SMOOTH, StreamQuality.BALANCED).map {
            tuning.apply(it)
            sender.getParameters().degradationPreference to sender.getParameters().encodings[0].maxBitrate
        }
        assertEquals(
            listOf<Pair<Preference?, Int?>>(
                Preference.LIBRARY to 12_000_000,
                Preference.MAINTAIN_RESOLUTION to 40_000_000,
                Preference.MAINTAIN_FRAMERATE to 5_000_000,
                Preference.LIBRARY to 12_000_000,
            ),
            seen,
        )
    }
}
