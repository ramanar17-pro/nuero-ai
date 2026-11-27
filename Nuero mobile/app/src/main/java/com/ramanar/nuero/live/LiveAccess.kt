package com.ramanar.nuero.live

import com.ramanar.nuero.Edition
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.settings.Settings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Where a conversation connects. The owner's build (and Play without a server) uses the Gemini key kept
 * on the phone. Play with Nuero's token server asks it for a short-lived, single-use token, so no key is
 * ever inside the app (launch plan #6). Checked against the real API from the laptop, 27 Nov.
 */
object LiveAccess {
    private const val TOKEN_SOCKET =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1alpha.GenerativeService." +
            "BidiGenerateContentConstrained?access_token="

    sealed class Result {
        data class Ready(val url: String) : Result()
        data class Refused(val say: String) : Result()
    }

    /** Blocks for the token server (up to 10 s): call it off the main thread. */
    fun connect(settings: Settings): Result {
        if (!Edition.usesTokenServer) return Result.Ready(LiveProtocol.url(settings.apiKey))
        return try {
            val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()
            val body = JSONObject().put("install", settings.installId).toString()
                .toRequestBody("application/json".toMediaType())
            http.newCall(Request.Builder().url(Edition.tokenUrl.trimEnd('/') + "/token").post(body).build()).execute().use {
                parse(it.code, it.body?.string() ?: "")
            }.also { http.dispatcher.executorService.shutdown() }
        } catch (e: Exception) {
            NueroLog.info("Token server failed: ${e.javaClass.simpleName}")
            Result.Refused("I can't reach Nuero's server. Check the internet and try again.")
        }
    }

    /** The token server's answer (plain, so GitHub tests it). */
    fun parse(code: Int, body: String): Result {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val token = json?.optString("token").orEmpty()
        if (code == 200 && token.startsWith("auth_tokens/")) {
            return Result.Ready(TOKEN_SOCKET + token)  // as sent in the laptop test
        }
        NueroLog.info("Token server said $code")
        return Result.Refused(json?.optString("say")?.takeIf { it.isNotBlank() }
            ?: "Nuero's server isn't answering right now. Try again in a minute.")
    }
}
