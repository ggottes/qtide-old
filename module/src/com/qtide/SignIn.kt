package com.qtide

/**
 * The one channel a sign-in page has back to its module: Mochy's sign-in browser hands the request
 * headers its own pages make (and calls they make to `MochyCapture.onHeader`) to
 * [com.mochyy.mochymusic.module.MochyModule.onSignInHeader].
 */
internal object SignIn {

    /** a token the page sent as `authorization: Bearer …`, or null for another header */
    fun bearer(name: String, value: String): String? {
        if (!name.equals("authorization", ignoreCase = true)) return null
        val trimmed = value.trim()
        if (!trimmed.startsWith("Bearer", ignoreCase = true)) return null
        return trimmed.substring("Bearer".length).trim().takeIf { it.isNotEmpty() }
    }

    /** an email and password a page sent as `authorization: Basic base64(email:password)`, or null */
    fun basic(name: String, value: String): Pair<String, String>? {
        if (!name.equals("authorization", ignoreCase = true)) return null
        val trimmed = value.trim()
        if (!trimmed.startsWith("Basic", ignoreCase = true)) return null
        val encoded = trimmed.substring("Basic".length).trim()
        val decoded = runCatching {
            String(java.util.Base64.getDecoder().decode(encoded), Charsets.UTF_8)
        }.getOrNull() ?: return null
        val colon = decoded.indexOf(':')
        if (colon <= 0) return null
        val email = decoded.substring(0, colon).trim()
        val password = decoded.substring(colon + 1)
        if (email.isEmpty() || password.isEmpty()) return null
        return email to password
    }
}
