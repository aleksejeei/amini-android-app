package com.aleksejeei.amini.core.network

import com.aleksejeei.amini.core.security.ServerConfigStore
import com.aleksejeei.amini.core.security.SessionPersistence
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

class DynamicBaseUrlInterceptor(
    private val serverConfigStore: ServerConfigStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val configured = serverConfigStore.serverUrl.value
            ?: throw IOException("Сервер не настроен")
        val base = configured.toHttpUrl()
        val original = chain.request()
        val rewrittenUrl = original.url.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .build()
        return chain.proceed(original.newBuilder().url(rewrittenUrl).build())
    }
}

class BearerAuthInterceptor(
    private val sessionManager: SessionManager,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        if (isPublicPath(original.url.encodedPath)) return chain.proceed(original)
        val token = runBlocking { sessionManager.validAccessToken() }
        val request = if (token.isNullOrBlank()) {
            original
        } else {
            original.newBuilder().header("Authorization", "Bearer $token").build()
        }
        return chain.proceed(request)
    }

    companion object {
        fun isPublicPath(path: String): Boolean = path in setOf(
            "/register",
            "/login",
            "/auth/refresh",
            "/healthz",
            "/readyz",
        )
    }
}

class TokenAuthenticator(
    private val sessionManager: SessionManager,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val path = response.request.url.encodedPath
        if (responseCount(response) >= 2 || BearerAuthInterceptor.isPublicPath(path)) return null
        val previousToken = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.takeIf { it.isNotBlank() }
        val newToken = runBlocking { sessionManager.refreshIfNeeded(previousToken) } ?: return null
        return response.request.newBuilder()
            .header("Authorization", "Bearer $newToken")
            .build()
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var current = response.priorResponse
        while (current != null) {
            count += 1
            current = current.priorResponse
        }
        return count
    }
}

class RefreshCookieJar(
    private val sessionStore: SessionPersistence,
) : CookieJar {
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        cookies.filter { it.name == REFRESH_COOKIE_NAME }.forEach { cookie ->
            if (cookie.expiresAt <= System.currentTimeMillis() || cookie.value.isEmpty()) {
                sessionStore.clearRefreshCookie()
            } else {
                sessionStore.saveRefreshCookie(cookie.value, cookie.expiresAt)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (url.encodedPath != "/auth/refresh") return emptyList()
        val value = sessionStore.loadRefreshCookie() ?: return emptyList()
        val builder = Cookie.Builder()
            .name(REFRESH_COOKIE_NAME)
            .value(value)
            .domain(url.host)
            .path("/auth/refresh")
            .httpOnly()
        if (url.isHttps) builder.secure()
        return listOf(builder.build())
    }

    companion object {
        const val REFRESH_COOKIE_NAME = "amini_refresh"
    }
}
