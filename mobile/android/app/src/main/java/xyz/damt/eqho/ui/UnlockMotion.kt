package xyz.damt.eqho.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The timing of the unlock screen, in seconds.
 *
 * Opening: the buy sheet empties and grows to the full screen while the infinity sign rises. A
 * cancelled purchase plays it backwards. Ending: the sign ducks, springs up to its full size and
 * swings out, then the texts come in. After that it only breathes. Its shape never changes.
 */
internal object UnlockMotion {
    const val OPENING_S = 0.40f
    const val ENDING_S = 1.15f

    /** Time between the end of Google's window and the ending, so that it is seen from its start. */
    const val ENDING_DELAY_MS = 100L

    /** The moment the sign is at its biggest. */
    const val SIGN_LANDS_S = 0.34f

    private const val CALM = 0.30f

    /** How much of the way to its full size the sign grows before the purchase is done. */
    private const val WAITING = 0.25f

    private const val SPRING_FROM_S = 0.08f
    private const val SPRING_SPEED = 13.2f
    private const val SPRING_DAMPING = 0.42f
    private const val BREATH_S = 3.6f

    fun buyAlpha(opening: Float): Float = 1f - share(opening, 0f, 0.12f)

    /** 0 = as high as the buy content, 1 = full screen. */
    fun growth(opening: Float): Float = easeInOut(share(opening, 0f, 0.36f))

    /** 0 = in the middle of the picture, 1 = at its final place. */
    fun rise(opening: Float): Float = easeInOut(share(opening, 0f, OPENING_S))

    /**
     * [from] is the size of the sign on the buy screen, as a share of the one on the unlocked screen.
     * [clock] is the time of its light, which the breathing follows.
     */
    fun signScale(opening: Float, ending: Float, from: Float, clock: Float = 0f): Float {
        val waiting = from + (1f - from) * WAITING * easeInOut(share(opening, 0f, OPENING_S))
        val duck = 1f - 0.07f * sin(PI.toFloat() * share(ending, 0f, 0.17f))
        val breath = 1f + 0.018f * share(ending, 0.8f, ENDING_S) * sin(2f * PI.toFloat() * clock / BREATH_S)
        return (waiting + (1f - waiting) * spring(ending - SPRING_FROM_S)) * duck * breath
    }

    /** From 0 to 1 with one clear swing over it and a small one back. */
    private fun spring(t: Float): Float {
        if (t <= 0f) return 0f
        val swing = SPRING_SPEED * sqrt(1f - SPRING_DAMPING * SPRING_DAMPING)
        val left = exp(-SPRING_DAMPING * SPRING_SPEED * t) * (1f - share(t, 0.7f, ENDING_S - SPRING_FROM_S))
        return 1f - left * (cos(swing * t) + SPRING_DAMPING * SPRING_SPEED / swing * sin(swing * t))
    }

    fun energy(ending: Float): Float =
        CALM + 0.60f * (share(ending, 0f, 0.25f) - share(ending, 0.45f, ENDING_S))

    /** The light runs faster while there is energy in it. */
    fun lightSpeed(ending: Float): Float = 1f + 2.2f * (energy(ending) - CALM)

    /** Title, text and button come in one after the other: [step] 0, 1 and 2. */
    fun textIn(ending: Float, step: Int): Float {
        val from = 0.42f + 0.09f * step
        return easeOut(share(ending, from, from + 0.35f))
    }

    private fun share(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

    private fun easeOut(x: Float): Float = 1f - (1f - x) * (1f - x) * (1f - x)

    private fun easeInOut(x: Float): Float =
        if (x < 0.5f) 4f * x * x * x else 1f - (2f - 2f * x) * (2f - 2f * x) * (2f - 2f * x) / 2f
}
