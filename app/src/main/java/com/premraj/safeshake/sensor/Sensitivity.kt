package com.premraj.safeshake.sensor

enum class Sensitivity(
    val displayName: String,
    val thresholdMps2: Float,
) {
    LOW("Low", 6.5f),
    NORMAL("Normal", 4.5f),
    HIGH("High", 3.5f);

    // Torch motion is easier than SOS. SOS also requires five complete chops,
    // including their return strokes, rather than five independent impacts.
    val flashlightThresholdMps2: Float get() = when (this) {
        LOW -> 4.5f
        NORMAL -> 3.2f
        HIGH -> 2.2f
    }

    companion object {
        fun fromStoredValue(value: String?): Sensitivity =
            entries.firstOrNull { it.name == value } ?: NORMAL
    }
}
