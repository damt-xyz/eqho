package xyz.damt.eqho.ui

/** Memory sizes (GB) that phones are sold with. */
val SOLD_MEMORY_SIZES_GB: List<Int> = listOf(1, 2, 3, 4, 6, 8, 12, 16, 24, 32)

/**
 * Lowest share of the sold size a phone may report. The task asked for 0.85, but its own
 * real readings (1,700 MB as 2 GB, 5,222 MB as 6 GB) sit below 85 percent, so 0.83 is used.
 */
private const val SOLD_MEMORY_MIN_FRACTION = 0.83

/**
 * Maps the memory the system reports (always below the sold size, e.g. a 12 GB phone
 * reports 11,510 MB) to the size the phone was sold with: the largest size S in
 * [SOLD_MEMORY_SIZES_GB] with `reportedMb >= S * 1024 * SOLD_MEMORY_MIN_FRACTION`. Returns 0 below the
 * smallest size. A non-positive reading is unknown and falls back to 4.
 */
fun soldMemoryGb(reportedMb: Long): Int {
    if (reportedMb <= 0L) return 4
    return SOLD_MEMORY_SIZES_GB.lastOrNull { reportedMb >= it * 1024 * SOLD_MEMORY_MIN_FRACTION } ?: 0
}

fun soldMemoryMb(reportedMb: Long): Long = soldMemoryGb(reportedMb) * 1024L
