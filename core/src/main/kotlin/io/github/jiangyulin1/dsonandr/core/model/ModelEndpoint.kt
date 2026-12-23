package io.github.jiangyulin1.dsonandr.core.model

import java.net.URI

/** Credential boundary includes the scheme, host and effective port. */
object ModelEndpoint {
    fun origin(baseUrl: String): String {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrElse { throw IllegalArgumentException("服务地址无效") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "https" || scheme == "http") { "服务地址必须使用 http 或 https" }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.fragment == null && uri.rawQuery == null) { "服务地址不能包含凭据、查询参数或片段" }
        val port = if (uri.port >= 0) uri.port else if (scheme == "https") 443 else 80
        return "$scheme://${uri.host.lowercase()}:$port"
    }

    fun sameOrigin(first: String, second: String): Boolean = runCatching {
        origin(first) == origin(second)
    }.getOrDefault(false)

    fun retainedKey(key: String, previousUrl: String, nextUrl: String): String =
        if (sameOrigin(previousUrl, nextUrl)) key else ""
}
