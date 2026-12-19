package app.grappin.analytics

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What happened to a batch: [OK] it is delivered; [RETRY] keep it and try later (network, 5xx, 429); [DROP] the server refuses it for good. */
enum class SendResult { OK, RETRY, DROP }

fun interface EventSender {
    /** Blocking: call it off the main thread. */
    fun send(events: List<QueuedEvent>): SendResult
}

/** The device facts Aptabase asks for with every event. No device id, no advertising id. */
data class SystemProps(
    val isDebug: Boolean, val osVersion: String, val locale: String, val appVersion: String, val appBuildNumber: String,
)

/** The region of an Aptabase app key (A-EU-..., A-US-...). Self-hosted keys (A-SH-...) and anything else are not supported. */
object AptabaseKey {
    /** "eu" or "us", null when the key is empty, malformed or self-hosted: analytics stay off. */
    fun region(key: String): String? {
        val m = Regex("A-(EU|US)-[0-9]{6,20}").matchEntire(key.trim()) ?: return null
        return m.groupValues[1].lowercase(Locale.ROOT)
    }

    fun endpoint(key: String): String? = region(key)?.let { "https://$it.aptabase.com/api/v0/events" }
}

/**
 * A minimal client of Aptabase's public ingestion API (POST /api/v0/events, header App-Key, JSON array of events), without the SDK.
 * [endpoint] is overridable for tests only.
 */
class AptabaseClient(
    private val key: String,
    private val http: OkHttpClient,
    private val system: SystemProps,
    val endpoint: String? = AptabaseKey.endpoint(key),
) : EventSender {
    private val json = "application/json".toMediaType()

    private fun iso(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    fun payload(events: List<QueuedEvent>): String = JSONArray().also { arr ->
        for (e in events) arr.put(
            JSONObject().apply {
                put("timestamp", iso(e.timestampMs))
                put("sessionId", e.sessionId)
                put("eventName", e.event.name)
                put(
                    "systemProps",
                    JSONObject().apply {
                        put("isDebug", system.isDebug)
                        put("osName", "Android")
                        put("osVersion", system.osVersion)
                        put("locale", system.locale)
                        put("appVersion", system.appVersion)
                        put("appBuildNumber", system.appBuildNumber)
                        put("sdkVersion", SDK_VERSION)
                    },
                )
                put("props", JSONObject().also { p -> e.event.props.forEach { (k, v) -> p.put(k, v) } })
            },
        )
    }.toString()

    override fun send(events: List<QueuedEvent>): SendResult {
        val url = endpoint ?: return SendResult.DROP
        if (events.isEmpty()) return SendResult.OK
        val req = Request.Builder().url(url).header("App-Key", key).post(payload(events).toRequestBody(json)).build()
        return try {
            http.newCall(req).execute().use { r ->
                when {
                    r.isSuccessful -> SendResult.OK
                    r.code == 429 || r.code == 408 || r.code >= 500 -> SendResult.RETRY
                    else -> SendResult.DROP
                }
            }
        } catch (e: java.io.IOException) {
            SendResult.RETRY
        }
    }

    companion object { const val SDK_VERSION = "grappin-aptabase@1" }
}
