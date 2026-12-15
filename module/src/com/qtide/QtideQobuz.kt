package com.qtide

import com.mochyy.mochymusic.module.AccountState
import com.mochyy.mochymusic.module.DiagnosticStep
import com.mochyy.mochymusic.module.FieldKind
import com.mochyy.mochymusic.module.MatchedTrack
import com.mochyy.mochymusic.module.ModuleArt
import com.mochyy.mochymusic.module.ModuleChoice
import com.mochyy.mochymusic.module.ModuleField
import com.mochyy.mochymusic.module.ModuleFields
import com.mochyy.mochymusic.module.ModuleHost
import com.mochyy.mochymusic.module.ModuleInfo
import com.mochyy.mochymusic.module.ResolveResult
import com.mochyy.mochymusic.module.SignInSpec
import com.mochyy.mochymusic.module.SourceModule
import com.mochyy.mochymusic.module.SourceStream
import com.mochyy.mochymusic.module.StreamOption
import com.mochyy.mochymusic.module.TrackQuery

/**
 * Qobuz in Mochy, on your own account.
 *
 * Signing in happens on a Qtide page in Mochy's own browser: the login itself runs on Qobuz's own
 * page, and the one-time code comes back to the Qtide page, which trades it for the account token
 * and shows it to copy. The pasted token reaches the module through the `X-User-Auth-Token` field.
 * On phones whose in-app browser can't load Qobuz's login page, the page tells the user to finish
 * in their own browser and paste the token. The app id and signing secret are fixed in [Qobuz].
 *
 * Hi-Res asks for 24/192, then 24/96, then CD, and the label names the bit depth Qobuz actually
 * gave, so a 16/44.1 master under the Hi-Res chip reads as 16-bit rather than pretending.
 */
class QtideQobuz : SourceModule, ModuleFields, ModuleArt {

    override val info = ModuleInfo(
        id = "qtide-qobuz",
        name = "Qtide Qobuz",
        version = "1.8",
        description = "Qobuz: your own account, FLAC up to 24-bit on a Studio plan",
        sourceUrl = "https://github.com/ggottes/qtide",
        author = "geisselgottes",
    )

    private lateinit var host: ModuleHost

    override fun attach(host: ModuleHost) {
        this.host = host
    }

    // a link, not a path: there is no host yet when mochy asks, and no code source to read the apk from
    override val icon: String? get() = Art.icon("qobuz")
    override val banner: String? get() = Art.BANNER

    // the sign-in page logs in on Qobuz's own site (www.qobuz.com), gets the token back on the Qtide
    // page and shows it there to copy; the user pastes it into the token field below.
    override val signIn = SignInSpec(
        startUrl = "https://ggottes.github.io/qtide/qobuz.html",
        origins = listOf("https://ggottes.github.io", "https://www.qobuz.com"),
        sessionOrigins = setOf("https://ggottes.github.io"),
        desktopSite = false,
        title = "Sign in to Qobuz",
        subtitle = "Log in on Qobuz's own page, copy the token it shows, paste it into the token field",
    )

    override val fields = listOf(
        ModuleField(
            id = "userToken",
            label = "Qobuz user token",
            kind = FieldKind.Text,
            hint = "Paste the X-User-Auth-Token the sign-in page shows",
            description = "Tap Sign in, log in on Qobuz's page and copy the token it shows into this " +
                "field. If Qobuz asks for a 1024-pixel-wide screen, open the sign-in page in your " +
                "phone's browser instead and paste the token here.",
        ),
        ModuleField(
            id = "appPair",
            label = "Qobuz app id and secret (optional)",
            kind = FieldKind.Text,
            hint = "appId:secret",
            description = "Left empty, the fixed app id and secret our Qobuz code uses are kept.",
        ),
    )

    override fun onFields(values: Map<String, String>) {
        values["userToken"]?.trim()?.takeIf { it.isNotEmpty() }?.let { host.storage.set("userToken", it) }
        values["appPair"]?.trim()?.takeIf { it.isNotEmpty() }?.let { host.storage.set("appPair", it) }
    }

    override val choices = listOf(
        ModuleChoice(
            id = "quality",
            label = "Stream",
            options = listOf(
                StreamOption("hires", "Hi-Res", "Up to 24-bit on a Studio plan; CD where the track has no master"),
                StreamOption("lossless", "Lossless", "CD quality FLAC, 16-bit 44.1 kHz"),
            ),
        ),
    )

    private fun token() = host.storage.get("userToken")

    override fun accountState(): AccountState = when {
        token().isNullOrBlank() -> AccountState.SignedOut
        // whoever and whatever user/get named last, until the next check
        else -> AccountState.SignedIn(accountLabel("Qobuz", who(), plan(), country()))
    }

    private fun who() = host.storage.get("who")
    private fun plan() = host.storage.get("plan")
    private fun country() = host.storage.get("country")

    override suspend fun verifyAccount(): AccountState {
        val token = token()
        if (token.isNullOrBlank()) return AccountState.SignedOut
        // a fresh session, so a plan that changed since the last check shows
        signedIn = null
        val session = session()
            ?: return AccountState.Expired("Qobuz refused the saved sign-in")
        return AccountState.SignedIn(accountLabel("Qobuz", session.who, session.plan, session.country))
    }

    private var signedIn: Qobuz.Session? = null

    private fun session(): Qobuz.Session? {
        signedIn?.let { return it }
        val token = token() ?: return null
        val pair = host.storage.get("appPair").orEmpty().split(":", limit = 2)
        return Qobuz.login(host, token, pair.getOrNull(0).orEmpty(), pair.getOrNull(1).orEmpty())
            ?.also {
                signedIn = it
                host.storage.set("who", it.who)
                host.storage.set("plan", it.plan)
                host.storage.set("country", it.country)
            }
    }

    override fun signOut() {
        listOf("userToken", "appPair", "who", "plan", "country").forEach { host.storage.set(it, null) }
        signedIn = null
    }

    override suspend fun resolve(track: TrackQuery, picks: Map<String, String>): ResolveResult =
        diagnose(track, picks) {}

    override suspend fun diagnose(
        track: TrackQuery,
        picks: Map<String, String>,
        report: (DiagnosticStep) -> Unit,
    ): ResolveResult {
        val token = token()
        if (token.isNullOrBlank()) {
            report(DiagnosticStep("Account", false, "No user token on the module yet"))
            return ResolveResult.Unavailable("Not signed in")
        }

        val source = SourceRunner(
            host,
            Source.Qobuz(token, host.storage.get("appPair").orEmpty()),
            host::folder,
        )
        val found = source.find(track, picks["quality"] ?: "hires") { step ->
            report(DiagnosticStep(step.name, step.ok, step.detail))
        } ?: return ResolveResult.NotFound(source.problem())

        val stream = found.stream
        return ResolveResult.Found(
            SourceStream(
                url = stream.url.orEmpty(),
                format = stream.format,
                sourceLabel = "Qobuz",
                qualityLabel = stream.label,
                codec = stream.codec,
                sampleRateHz = stream.sampleRate,
                matched = MatchedTrack(
                    id = found.matched.track.id,
                    title = found.matched.track.title,
                    artist = found.matched.track.artist,
                    album = found.matched.track.album,
                    durationMs = found.matched.track.durationMs,
                    confidence = found.matched.score,
                ),
            ),
        )
    }
}
