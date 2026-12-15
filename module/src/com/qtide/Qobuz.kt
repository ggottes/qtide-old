package com.qtide

import com.mochyy.mochymusic.module.CatalogTrack
import com.mochyy.mochymusic.module.HttpRequest
import com.mochyy.mochymusic.module.ModuleHost
import com.mochyy.mochymusic.module.StreamFormat
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Qobuz: an account token plus the app id and secret their own web player ships.
 *
 * The token comes from the sign-in page (which logs in on Qobuz's own page and trades the one-time
 * code for a token) or from a paste; a stream is a plain signed URL to a FLAC file, so there is
 * nothing to stitch or decrypt, and the signature is the same md5 the web player makes (track id,
 * format, timestamp, secret).
 */
internal object Qobuz {

    private const val API = "https://www.qobuz.com/api.json/0.2"

    /** Qobuz's own web player app id and signing secret: fixed here, nothing is scraped */
    const val APP_ID = "798273057"
    private val SECRETS = listOf("abb21364945c0583309667d13ca3d93a")

    // Qobuz's own format ids: 27 is up to 24/192, 7 is 24/44.1-96, 6 is CD. A Studio master asked
    // for at 27 can come back at 7 (Qobuz negotiates down), and a track with no hi-res at all is
    // refused rather than downgraded, so the ladder does the stepping.
    private val RUNGS = mapOf(
        "hires" to listOf("27", "7", "6"),
        "lossless" to listOf("6"),
    )

    class Session(
        val userToken: String,
        val appId: String,
        val secrets: List<String>,
        val country: String,
        /** what user/get says about the account, for the page: display_name, email, subscription label */
        val who: String?,
        val plan: String?,
    )

    /** the last answer's status, for the page when a call comes back empty */
    private var lastCode: Int? = null

    /** what went wrong the last time [login] came back empty, as a sentence for the module's page */
    var lastRefusal = ""
        private set

    class Found(val url: String, val label: String, val codec: String, val sampleRate: Int)

    // ---- session --------------------------------------------------------------------------

    /**
     * [userToken] from the account, [appId]/[appSecret] optional. Without a pair the app id and the
     * signing secret are the fixed ones Qobuz's web player uses.
     */
    fun login(host: ModuleHost, userToken: String, appId: String, appSecret: String): Session? {
        lastRefusal = ""
        if (userToken.isBlank()) return null
        val id = appId.trim().ifBlank { APP_ID }
        val secrets = if (appSecret.isBlank()) SECRETS else listOf(appSecret.trim())

        val me = call(host, "user/get", mapOf("app_id" to id), userToken)
        if (me == null) {
            lastRefusal = "Qobuz answered user/get with ${lastCode ?: "nothing"} for app id $id"
            return null
        }
        // the same call the token is checked with also names the account and its plan
        val sub = Json.objOf(me["subscription"])
        val plan = Json.text(sub, "offer").orEmpty().ifBlank { Json.text(sub, "label").orEmpty() }.ifBlank { null }
        val who = Json.text(me, "display_name").orEmpty().ifBlank { Json.text(me, "login").orEmpty() }
            .ifBlank { Json.text(me, "email").orEmpty() }.ifBlank { null }
        return Session(userToken, id, secrets, Json.text(me, "country_code") ?: "US", who, plan)
    }

    // ---- search ---------------------------------------------------------------------------

    fun search(host: ModuleHost, session: Session, query: String, limit: Int): List<CatalogTrack> {
        val body = call(
            host, "track/search",
            mapOf("query" to query, "limit" to "$limit", "app_id" to session.appId),
            session.userToken,
        ) ?: return emptyList()
        val tracks = (Json.objOf(body["tracks"]))?.let { Json.list(it, "items") } ?: return emptyList()
        return tracks.mapNotNull { element ->
            val o = Json.objOf(element) ?: return@mapNotNull null
            val id = Json.text(o, "id") ?: return@mapNotNull null
            val performer = Json.text(Json.objOf(o["performer"]), "name")
                ?: Json.text(Json.objOf(Json.objOf(o["album"])?.get("artist")), "name")
            CatalogTrack(
                id = id,
                title = Json.text(o, "title").orEmpty(),
                artist = performer.orEmpty(),
                album = Json.text(Json.objOf(o["album"]), "title"),
                durationMs = Json.long(o, "duration")?.times(1000),
                isrc = Json.text(o, "isrc"),
            )
        }
    }

    // ---- stream ---------------------------------------------------------------------------

    /** quality: "lossless" (16/44.1) or "hires" (up to 24/192, falling back to 24/96 and then CD) */
    fun stream(host: ModuleHost, session: Session, trackId: String, quality: String): Found? {
        // the tier is the outer loop: a secret that signs 27 badly would otherwise cost the account
        // its CD copy too, because the ladder never gets a second secret at the same tier
        for (format in Ladder.steps(quality, RUNGS)) {
            for (secret in session.secrets) {
                one(host, session, secret, trackId, format.toInt())?.let { return it }
                // a bad app id or a missing parameter fails for every secret and tier alike, so it is
                // the one thing worth stopping on; a bad signature just means try the next secret
                if (lastRefusal.contains("app_id", ignoreCase = true)) {
                    lastRefusal = "Qobuz refused the request: " + lastRefusal
                    return null
                }
            }
        }
        return null
    }

    private fun one(host: ModuleHost, session: Session, secret: String, trackId: String, format: Int): Found? {
        val ts = System.currentTimeMillis() / 1000
        val signed = "trackgetFileUrlformat_id${format}intentstreamtrack_id$trackId$ts"
        val sig = md5(signed + secret)
        lastRefusal = ""
        val body = call(
            host, "track/getFileUrl",
            mapOf(
                // getFileUrl wants the app id in the query as well as in the header: without it the
                // gateway answers 400 "Invalid or missing app_id parameter" and no key is ever made,
                // which the ladder then spends every secret and tier on
                "app_id" to session.appId,
                "request_ts" to "$ts",
                "request_sig" to sig,
                "track_id" to trackId,
                "format_id" to "$format",
                "intent" to "stream",
            ),
            session.userToken,
        ) ?: return null
        val url = Json.text(body, "url") ?: return null
        lastRefusal = ""
        // the depth is a hint the API may leave out; the tier that answered says which it is
        val bits = Json.long(body, "bit_depth")?.toInt()?.takeIf { it > 0 } ?: if (format == 6) 16 else 24
        // qobuz answers in kHz ("44.1"), not Hz: a 44.1 read as Hz became "0 kHz"
        val raw = Json.long(body, "sampling_rate")?.toInt() ?: if (format == 6) 44 else 96
        val rate = if (raw < 1000) raw * 1000 else raw
        // 44.1 and 88.2 are real rates and integer division rounded them down to "44" and "88"
        val khz = if (rate % 1000 == 0) "${rate / 1000}" else String.format(java.util.Locale.US, "%.1f", rate / 1000.0)
        return Found(url, "$bits-bit · $khz kHz · FLAC", "FLAC", rate)
    }

    // ---- plumbing -------------------------------------------------------------------------

    private fun call(host: ModuleHost, endpoint: String, params: Map<String, String>, token: String): Map<String, Any?>? {
        val qs = params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val headers = mutableMapOf("X-User-Auth-Token" to token)
        params["app_id"]?.let { headers["X-App-Id"] = it }
        val response = host.http(HttpRequest("$API/$endpoint?$qs", headers = headers))
        lastCode = response.code
        if (!response.ok) {
            // qobuz's reason travels in the body, and "Invalid signature" vs "not in your plan" are
            // worth telling apart on the page
            lastRefusal = response.text.take(160).split(" ").joinToString(" ")
            return null
        }
        return Json.obj(response.text)
    }

    private fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}
