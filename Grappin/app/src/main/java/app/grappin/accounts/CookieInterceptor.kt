package app.grappin.accounts

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Network interceptor: adds a Cookie header to the requests whose host (and path, and scheme for "secure" cookies) match a
 * stored site, redirect hops included, so cookies never follow a redirect to another site. A request that already has a
 * Cookie header (a site module's own) is left alone.
 */
class CookieInterceptor(private val header: (host: String, path: String, https: Boolean) -> String?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        if (req.header("Cookie") != null) return chain.proceed(req)
        val value = runCatching { header(req.url.host, req.url.encodedPath, req.url.isHttps) }.getOrNull()
        return chain.proceed(if (value == null) req else req.newBuilder().header("Cookie", value).build())
    }
}
