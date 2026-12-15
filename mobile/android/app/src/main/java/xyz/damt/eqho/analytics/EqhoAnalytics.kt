package xyz.damt.eqho.analytics

import xyz.damt.eqho.BuildConfig
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Default GDPR-friendly PostHog EU Cloud ingest host.
 * Strictly matches desktop rust/crates/damt-app/src/analytics.rs.
 */
const val DEFAULT_POSTHOG_EU_HOST = "https://eu.i.posthog.com"

sealed class AnalyticsProp {
    data class Str(val value: String) : AnalyticsProp()
    data class IntVal(val value: Long) : AnalyticsProp()
    data class Bool(val value: Boolean) : AnalyticsProp()

    companion object {
        fun from(v: String): AnalyticsProp = Str(v)
        fun from(v: Long): AnalyticsProp = IntVal(v)
        fun from(v: Int): AnalyticsProp = IntVal(v.toLong())
        fun from(v: Boolean): AnalyticsProp = Bool(v)
    }
}

data class AnalyticsConfig(
    val apiKey: String? = null,
    val host: String = DEFAULT_POSTHOG_EU_HOST,
    val appName: String = "eqho",
    val appVersion: String = BuildConfig.VERSION_NAME,
    val edition: String = "direct",
    val hardwareTier: String = "unknown",
    val enabled: Boolean = false,
    val distinctId: String = ""
)

data class CaptureTarget(
    val host: String,
    val port: Int,
    val path: String
) {
    val fullUrl: String
        get() = if (port == 443) "https://$host$path" else "https://$host:$port$path"
}

/**
 * Generate a random RFC 4122 UUID v4 without hardware or user identity inputs.
 */
fun generateAnonymousId(): String = UUID.randomUUID().toString().lowercase()

/**
 * Validate that [raw] is a public HTTPS base URL and return host, port, and capture path.
 *
 * Rejects plain HTTP, userinfo credentials, whitespace/control chars, loopback addresses,
 * and RFC 1918 / link-local private IPv4 hosts.
 */
fun parseHttpsCaptureTarget(raw: String): CaptureTarget? {
    val trimmed = raw.trim().trimEnd('/')
    if (!trimmed.startsWith("https://")) {
        return null
    }
    val rest = trimmed.substring("https://".length)
    if (rest.isEmpty() || rest.contains('@') || rest.any { it.isWhitespace() || it.isISOControl() }) {
        return null
    }

    val slashIdx = rest.indexOf('/')
    val authority = if (slashIdx >= 0) rest.substring(0, slashIdx) else rest
    val basePath = if (slashIdx >= 0) rest.substring(slashIdx) else ""

    if (authority.isEmpty() || authority.startsWith('[')) {
        return null
    }

    val colonIdx = authority.lastIndexOf(':')
    val (hostRaw, port) = if (colonIdx >= 0) {
        val h = authority.substring(0, colonIdx)
        val p = authority.substring(colonIdx + 1).toIntOrNull() ?: return null
        h to p
    } else {
        authority to 443
    }

    val host = hostRaw.lowercase()
    if (host.isEmpty() || !host.contains('.') || isDisallowedHost(host)) {
        return null
    }

    val cleanBase = basePath.trimEnd('/')
    return CaptureTarget(host = host, port = port, path = "$cleanBase/capture/")
}

private fun isDisallowedHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
        return true
    }
    val parts = host.split('.')
    if (parts.size == 4) {
        val a = parts[0].toIntOrNull()
        val b = parts[1].toIntOrNull()
        val c = parts[2].toIntOrNull()
        val d = parts[3].toIntOrNull()
        if (a != null && b != null && c != null && d != null &&
            a in 0..255 && b in 0..255 && c in 0..255 && d in 0..255
        ) {
            return a == 0 ||
                a == 10 ||
                a == 127 ||
                (a == 169 && b == 254) ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168)
        }
    }
    return false
}

private fun escapeJsonString(s: String): String {
    val sb = StringBuilder(s.length + 8)
    sb.append('"')
    for (ch in s) {
        when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> {
                if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
    }
    sb.append('"')
    return sb.toString()
}

/**
 * Build the PostHog /capture/ JSON payload with stateless, IP-free privacy flags.
 * Caller cannot override mandatory "$process_person_profile": false, "$ip": null and "$geoip_disable": true
 * (same flags as desktop rust/crates/damt-app/src/analytics.rs).
 */
fun buildCapturePayload(
    apiKey: String,
    distinctId: String,
    event: String,
    props: List<Pair<String, AnalyticsProp>>
): String {
    val sb = StringBuilder(256)
    sb.append("{\"api_key\":").append(escapeJsonString(apiKey))
    sb.append(",\"event\":").append(escapeJsonString(event))
    sb.append(",\"distinct_id\":").append(escapeJsonString(distinctId))
    sb.append(",\"properties\":{\"\$process_person_profile\":false,\"\$geoip_disable\":true,\"\$ip\":null")

    for ((k, v) in props) {
        if (k == "\$process_person_profile" || k == "\$ip" || k == "\$geoip_disable") {
            continue
        }
        sb.append(',')
        sb.append(escapeJsonString(k))
        sb.append(':')
        when (v) {
            is AnalyticsProp.Str -> sb.append(escapeJsonString(v.value))
            is AnalyticsProp.IntVal -> sb.append(v.value)
            is AnalyticsProp.Bool -> sb.append(if (v.value) "true" else "false")
        }
    }
    sb.append("}}")
    return sb.toString()
}

/**
 * Thread-safe, non-blocking, strictly opt-in PostHog EU analytics client.
 * Inert (spawns 0 background threads) when disabled or when apiKey is absent/blank.
 */
class EqhoAnalyticsClient(
    config: AnalyticsConfig
) {
    val apiKey: String? = config.apiKey?.trim()?.takeIf { it.isNotEmpty() }
    val endpoint: CaptureTarget? = parseHttpsCaptureTarget(config.host)
    val appName: String = config.appName
    val appVersion: String = config.appVersion
    val edition: String = config.edition
    val hardwareTier: String = config.hardwareTier

    private val enabled = AtomicBoolean(config.enabled)
    @Volatile
    private var distinctId: String = if (config.enabled && config.distinctId.isNotBlank()) {
        config.distinctId
    } else if (config.enabled) {
        generateAnonymousId()
    } else {
        ""
    }

    private val lock = Any()
    @Volatile
    private var executor: ExecutorService? = null

    init {
        if (config.enabled) {
            ensureWorkerStarted()
        }
    }

    fun isConfigured(): Boolean = !apiKey.isNullOrBlank() && endpoint != null

    fun isActive(): Boolean = isConfigured() && enabled.get()

    fun getDistinctId(): String = distinctId

    fun setOptIn(optIn: Boolean, customDistinctId: String? = null) {
        enabled.set(optIn)
        synchronized(lock) {
            if (customDistinctId != null) {
                distinctId = customDistinctId
            } else if (optIn && distinctId.isBlank()) {
                distinctId = generateAnonymousId()
            } else if (!optIn) {
                distinctId = ""
            }
        }
        if (optIn) {
            ensureWorkerStarted()
        }
    }

    fun capture(event: String, extraProps: List<Pair<String, AnalyticsProp>> = emptyList()) {
        if (!isActive() || event.isBlank()) {
            return
        }
        val key = apiKey ?: return
        val currentTarget = endpoint ?: return

        val currentId = synchronized(lock) {
            if (distinctId.isBlank()) {
                distinctId = generateAnonymousId()
            }
            distinctId
        }

        val baseProps = listOf(
            "app" to AnalyticsProp.from(appName),
            "app_version" to AnalyticsProp.from(appVersion),
            "edition" to AnalyticsProp.from(edition),
            "os" to AnalyticsProp.from("android"),
            "arch" to AnalyticsProp.from(System.getProperty("os.arch") ?: "unknown"),
            "hardware_tier" to AnalyticsProp.from(hardwareTier)
        )

        val allProps = baseProps + extraProps
        val payload = buildCapturePayload(key, currentId, event, allProps)

        ensureWorkerStarted()
        executor?.execute {
            if (!enabled.get()) return@execute
            postJsonBestEffort(currentTarget, payload)
        }
    }

    private fun ensureWorkerStarted() {
        if (!isConfigured()) return
        if (executor == null) {
            synchronized(lock) {
                if (executor == null) {
                    executor = Executors.newSingleThreadExecutor { runnable ->
                        Thread(runnable, "eqho-analytics-worker").apply {
                            isDaemon = true
                        }
                    }
                }
            }
        }
    }

    private fun postJsonBestEffort(target: CaptureTarget, jsonPayload: String) {
        try {
            val url = URL(target.fullUrl)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5000
                readTimeout = 5000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "eqho-android/$appVersion")
            }
            conn.outputStream.use { os ->
                OutputStreamWriter(os, Charsets.UTF_8).use { writer ->
                    writer.write(jsonPayload)
                    writer.flush()
                }
            }
            conn.responseCode // Consume response
            conn.disconnect()
        } catch (_: Throwable) {
            // Silently drop - analytics is strictly non-blocking & best-effort
        }
    }

    companion object {
        fun disabled(): EqhoAnalyticsClient = EqhoAnalyticsClient(
            AnalyticsConfig(
                apiKey = null,
                appName = "eqho",
                appVersion = BuildConfig.VERSION_NAME,
                edition = "direct",
                enabled = false
            )
        )
    }
}
