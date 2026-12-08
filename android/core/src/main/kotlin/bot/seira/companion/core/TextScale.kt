package bot.seira.companion.core

/** The in-app text size steps, in percent. 100 is the phone's own size. */
object TextScale {
    val STEPS: List<Int> = listOf(90, 100, 110, 125, 150)
    const val DEFAULT: Int = 100

    /** A stored percent that is not a step reads as the default. */
    fun fromStored(percent: Int?): Int = percent?.takeIf { it in STEPS } ?: DEFAULT

    /** Simple mode keeps the phone's own size, whatever Advanced mode chose. */
    fun effectivePercent(advancedMode: Boolean, percent: Int): Int =
        if (advancedMode) fromStored(percent) else DEFAULT

    fun factor(percent: Int): Float = percent / 100f
}
