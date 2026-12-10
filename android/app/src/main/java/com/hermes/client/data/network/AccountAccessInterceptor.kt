package com.hermes.client.data.network

import com.hermes.client.data.auth.AccountSessionManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

internal data class AccountRequestLogin(val value: String)

/** One recovery attempt per request. Account refresh itself has no Authorization header. */
internal class AccountAccessInterceptor(
    private val sessions: () -> AccountSessionManager?,
    private val json: Json,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val authorization = request.header("Authorization")
        if (authorization == null || !authorization.startsWith("Bearer ")) return chain.proceed(request)
        val bearer = authorization.removePrefix("Bearer ")
        val manager = sessions() ?: return chain.proceed(request)
        val login = request.tag(AccountRequestLogin::class.java)?.value ?: manager.requestLogin(bearer)
        val response = chain.proceed(request)
        if (login == null || response.isSuccessful || chain.call().isCanceled()) return response
        val code = code(response)
        if (!isAccessRejection(response.code, code)) return response

        val recovered = try {
            runBlocking { manager.recoverAccessToken(login, bearer, code) }
        } catch (error: Exception) {
            if (!manager.isRequestLoginCurrent(login)) return response
            response.close()
            throw IOException("Account access recovery unavailable", error)
        }
        if (recovered == null || recovered == bearer || chain.call().isCanceled() ||
            request.method !in setOf("GET", "HEAD") || !manager.isRequestLoginCurrent(login)
        ) return response

        response.close()
        val retried = chain.proceed(request.newBuilder().header("Authorization", "Bearer $recovered").build())
        val retryCode = if (retried.isSuccessful) null else code(retried)
        if (retryCode == "HR-AUTH-004" || retryCode == "HR-AUTH-005") {
            runBlocking { manager.recoverAccessToken(login, recovered, retryCode) }
        }
        return retried
    }

    private fun code(response: Response): String? = runCatching {
        json.decodeFromString<AccountErrorEnvelopeDto>(response.peekBody(16L * 1_024L).string()).error.code
    }.getOrNull()

    private fun isAccessRejection(status: Int, code: String?): Boolean =
        code in setOf("HR-AUTH-003", "HR-AUTH-004", "HR-AUTH-005") ||
            (status == 401 && code == null)
}
