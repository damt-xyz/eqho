package xyz.damt.eqho.ui

import kotlin.math.PI
import kotlin.math.sin

/**
 * The timing of the unlock screen, in seconds.
 *
 * Opening: the buy sheet empties and grows to the full screen while the pill rises out of the
 * picture. A cancelled purchase plays it backwards. Ending: the pill gets livelier, opens into the
 * infinity sign, then the texts come in.
 */
internal object UnlockMotion {
    const val OPENING_S = 0.64f
    const val ENDING_S = 1.75f

    /** Time between the end of Google's window and the ending, so that it is seen from its start. */
    const val ENDING_DELAY_MS = 250L

    /** The moment the two holes of the sign are open. */
    const val SIGN_OPEN_S = 1.0f

    private const val CALM = 0.30f

    fun buyAlpha(opening: Float): Float = 1f - share(opening, 0f, 0.18f)

    /** 0 = as high as the buy content, 1 = full screen. */
    fun growth(opening: Float): Float = easeInOut(share(opening, 0.02f, 0.52f))

    fun signAlpha(opening: Float): Float = share(opening, 0.10f, 0.27f)

    /** 0 = in the middle of the picture, 1 = at its final place. */
    fun rise(opening: Float): Float = easeInOut(share(opening, 0.10f, OPENING_S))

    fun signScale(opening: Float, ending: Float): Float {
        val arrived = 0.30f + 0.70f * easeOut(share(opening, 0.10f, OPENING_S))
        return arrived * (1f + 0.05f * sin(PI.toFloat() * share(ending, 0.05f, 0.40f)))
    }

    /** 0 = pill, 1 = infinity sign. Swings a little over 1 before it settles. */
    fun morph(ending: Float): Float {
        val open = easeInOut(share(ending, 0.20f, 1.40f))
        val swing = if (ending > 1.0f) sin(PI.toFloat() * share(ending, 1.0f, 1.70f)) else 0f
        return open + 0.055f * swing
    }

    fun energy(ending: Float): Float =
        CALM + 0.60f * (share(ending, 0f, 0.35f) - share(ending, 0.85f, ENDING_S))

    /** The light runs faster while there is energy in it. */
    fun lightSpeed(ending: Float): Float = 1f + 2.2f * (energy(ending) - CALM)

    /** Title, text and button come in one after the other: [step] 0, 1 and 2. */
    fun textIn(ending: Float, step: Int): Float {
        val from = 1.0f + 0.13f * step
        return easeOut(share(ending, from, from + 0.45f))
    }

    private fun share(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

    private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x) * (1f - x)

    private fun easeInOut(x: Float): Float =
        if (x < 0.5f) 4f * x * x * x else 1f - (2f - 2f * x) * (2f - 2f * x) * (2f - 2f * x) / 2f
}
