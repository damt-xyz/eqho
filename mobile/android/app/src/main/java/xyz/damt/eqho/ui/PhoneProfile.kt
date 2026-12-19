package xyz.damt.eqho.ui

import xyz.damt.eqho.engine.SherpaOnnxCatalog
import java.io.File
import java.util.Locale

/**
 * What this phone can do, for the spec-based "slow on this phone" block of the Language tab.
 * [cpuCores] and [maxCpuMhz] are 0 when unknown (a failed read); unknown means allowed.
 */
data class PhoneProfile(val soldRamGb: Int, val cpuCores: Int, val maxCpuMhz: Int)

/** What a model needs from the CPU. 0 means "no requirement". */
data class ModelSpeedRequirement(val minCores: Int, val minMaxCpuMhz: Int)

private const val NO_REQUIREMENT = 0

// The Turbo models need a fast phone. The lead calibrates these numbers from measurements on
// real phones: change them here (this is the ONLY place the speed requirements live).
private const val TURBO_MIN_CPU_CORES = 6
private const val TURBO_MIN_CPU_MHZ = 1800

/** The one table of speed requirements, by model key. A model missing from the table has none. */
val MODEL_SPEED_REQUIREMENTS: Map<String, ModelSpeedRequirement> = mapOf(
    SherpaOnnxCatalog.PARAKEET_110M_EN to ModelSpeedRequirement(NO_REQUIREMENT, NO_REQUIREMENT),
    "small-q5" to ModelSpeedRequirement(NO_REQUIREMENT, NO_REQUIREMENT),
    SherpaOnnxCatalog.PARAKEET_TDT_V2 to ModelSpeedRequirement(TURBO_MIN_CPU_CORES, TURBO_MIN_CPU_MHZ),
    SherpaOnnxCatalog.PARAKEET_TDT_V3 to ModelSpeedRequirement(TURBO_MIN_CPU_CORES, TURBO_MIN_CPU_MHZ)
)

/**
 * True when the phone is below a model's speed requirements. A reading that is unknown (0) is
 * never held against the phone. RAM is checked separately (and first) by the caller.
 */
fun isModelTooSlowForPhone(modelKey: String, profile: PhoneProfile): Boolean {
    val need = MODEL_SPEED_REQUIREMENTS[modelKey.trim().lowercase(Locale.ROOT)] ?: return false
    val coresTooFew = profile.cpuCores > 0 && profile.cpuCores < need.minCores
    val clockTooLow = profile.maxCpuMhz > 0 && profile.maxCpuMhz < need.minMaxCpuMhz
    return coresTooFew || clockTooLow
}

/** The largest `cpuinfo_max_freq` value (kHz text per CPU) in MHz; 0 when none can be read. */
fun maxCpuMhzFromKhz(kHzValues: List<String>): Int {
    val largest = kHzValues.mapNotNull { it.trim().toLongOrNull() }.maxOrNull() ?: return 0
    return if (largest > 0L) (largest / 1000L).toInt() else 0
}

/**
 * Reads this phone's profile: the sold memory size (never the raw reading), the number of CPU
 * cores and the highest CPU clock. Any read failure gives 0 (unknown), which counts as allowed.
 */
fun readPhoneProfile(deviceRamMb: Long): PhoneProfile {
    val cores = runCatching { Runtime.getRuntime().availableProcessors() }.getOrDefault(0)
    val khz = runCatching {
        File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu\\d+")) }
            ?.mapNotNull { cpu ->
                runCatching { File(cpu, "cpufreq/cpuinfo_max_freq").readText() }.getOrNull()
            }
            .orEmpty()
    }.getOrDefault(emptyList())
    return PhoneProfile(
        soldRamGb = soldMemoryGb(deviceRamMb),
        cpuCores = cores.coerceAtLeast(0),
        maxCpuMhz = maxCpuMhzFromKhz(khz)
    )
}
