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
 * Deezer in Mochy, on your own account.
 *
 * Signing in happens on a Qtide page in Mochy's own browser: the page takes the Deezer email and
 * password and sends them to this module as `authorization: Basic …`; the module posts them to
 * connect.deezer.com's own sign-in endpoints and gets the account's `arl` cookie back, so the user
 * never copies a cookie. An `arl` pasted into the field still works too.
 *
 * Deezer answers with a file whose every third 2048-byte slice is Blowfish-encrypted, so the module
 * decrypts it and saves one plain flac/mp3 in its own folder. Only a full file is ever played: an
 * account that can't be given one gets a sentence saying which call refused, never the 30-second
 * preview.
 */
class QtideDeezer : SourceModule, ModuleFields, ModuleArt {

    override val info = ModuleInfo(
        id = "qtide-deezer",
        name = "Qtide Deezer",
        version = "1.7",
        description = "Deezer: your own account, FLAC on a HiFi plan",
        sourceUrl = "https://github.com/ggottes/qtide",
        author = "geisselgottes",
    )

    private lateinit var host: ModuleHost

    override fun attach(host: ModuleHost) {
        this.host = host
    }

    // a link, not a path: there is no host yet when mochy asks, and no code source to read the apk from
    override val icon: String? get() = Art.icon("deezer")
    override val banner: String? get() = Art.BANNER

    // The page asks for the Deezer email and password and hands them to the module through the
    // authorization header; the module makes the sign-in calls and saves the arl, so the sheet
    // closes itself once the account is in.
    override val signIn = SignInSpec(
        startUrl = "https://ggottes.github.io/qtide/deezer.html",
        origins = listOf("https://ggottes.github.io"),
        sessionOrigins = setOf("https://ggottes.github.io"),
        desktopSite = false,
        title = "Sign in to Deezer",
        subtitle = "Use your Deezer email and password; the arl key is fetched for you",
    )

    override val fields = listOf(
        ModuleField(
            id = "arl",
            label = "Deezer ARL",
            kind = FieldKind.Text,
            hint = "Filled by Sign in, or paste the arl cookie of a signed-in deezer.com",
            description = "Tap Sign in and log in with your Deezer email and password. Or on a computer: " +
                "deezer.com → F12 → Application → Cookies → copy the arl value into here.",
        ),
    )

    override fun onFields(values: Map<String, String>) {
        val fresh = values["arl"]?.trim().orEmpty()
        // a new cookie means the old session (and its licence) is for another account
        if (fresh.isNotEmpty() && fresh != host.storage.get("arl")) {
            Deezer.reset()
            host.storage.set("who", null)
            host.storage.set("plan", null)
            host.storage.set("arl", fresh)
            host.storage.set("signin_error", null)
        }
    }

    /**
     * The sign-in page's email and password: exchange them for the account's arl on Deezer.
     *
     * Always true for a real Basic attempt (even a refused one): Mochy then closes the sheet and
     * shows [verifyAccount]'s answer as a toast, which is the only way the reason reaches the user.
     */
    override fun onSignInHeader(name: String, value: String, url: String): Boolean {
        val (email, password) = SignIn.basic(name, value) ?: return false
        val attempt = runCatching { Deezer.login(host, email, password) }
        val arl = attempt.getOrNull()
        if (arl.isNullOrBlank()) {
            val reason = attempt.exceptionOrNull()?.let { it.message?.takeIf(String::isNotBlank) ?: it.javaClass.simpleName }
                ?: Deezer.lastReason.ifBlank { "Deezer refused the sign-in" }
            host.storage.set("signin_error", reason)
            runCatching { host.log("Deezer sign-in failed: $reason") }
            return true
        }
        host.storage.set("signin_error", null)
        Deezer.reset()
        host.storage.set("arl", arl)
        host.storage.set("who", null)
        host.storage.set("plan", null)
        return true
    }

    override val choices = listOf(
        ModuleChoice(
            id = "quality",
            label = "Stream",
            options = listOf(
                StreamOption("lossless", "Lossless", "FLAC on a HiFi plan; MP3 where Deezer has no FLAC"),
                StreamOption("high", "High", "MP3 320"),
                StreamOption("low", "Data saver", "MP3 128"),
            ),
        ),
    )

    private fun arl() = host.storage.get("arl")

    override fun accountState(): AccountState =
        if (arl().isNullOrBlank()) AccountState.SignedOut
        else AccountState.SignedIn(accountLabel("Deezer", host.storage.get("who"), host.storage.get("plan")))

    /** asks Deezer which account the cookie is for; the anonymous answer counts as signed out */
    override suspend fun verifyAccount(): AccountState {
        // a sign-in attempt that failed leaves its reason here for the one verify that follows it
        val failure = host.storage.get("signin_error")
        if (!failure.isNullOrBlank()) {
            host.storage.set("signin_error", null)
            return AccountState.Expired(failure)
        }
        val arl = arl()
        if (arl.isNullOrBlank()) return AccountState.SignedOut
        // the plan is the useful part: Free answers user 0, which is the whole Deezer problem in one line
        val plan = Deezer.check(host, arl)
            ?: return AccountState.Expired(Deezer.lastReason.ifBlank { "Deezer refused the ARL" })
        host.storage.set("plan", plan)
        Deezer.lastWho.takeIf { it.isNotBlank() }?.let { host.storage.set("who", it) }
        return AccountState.SignedIn(accountLabel("Deezer", host.storage.get("who"), plan))
    }

    override fun signOut() {
        listOf("arl", "who", "plan", "signin_error").forEach { host.storage.set(it, null) }
        Deezer.reset()
    }

    override suspend fun resolve(track: TrackQuery, picks: Map<String, String>): ResolveResult =
        diagnose(track, picks) {}

    override suspend fun diagnose(
        track: TrackQuery,
        picks: Map<String, String>,
        report: (DiagnosticStep) -> Unit,
    ): ResolveResult {
        val arl = arl()
        if (arl.isNullOrBlank()) {
            report(DiagnosticStep("Account", false, "No ARL on the module yet"))
            return ResolveResult.Unavailable("Not signed in")
        }

        val deezer = Source.Deezer(arl)
        val source = SourceRunner(host, deezer, host::folder)
        val found = source.find(track, picks["quality"] ?: "lossless") { step ->
            report(DiagnosticStep(step.name, step.ok, step.detail))
        } ?: return if (deezer.signedOut()) {
            ResolveResult.Unavailable(source.problem())
        } else {
            ResolveResult.NotFound(source.problem())
        }

        val stream = found.stream
        return ResolveResult.Found(
            SourceStream(
                url = stream.url.orEmpty(),
                format = stream.format,
                sourceLabel = "Deezer",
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
