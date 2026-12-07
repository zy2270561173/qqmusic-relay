package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Converter
import retrofit2.Retrofit
import java.io.File
import java.lang.reflect.Type
import java.util.concurrent.TimeUnit

/**
 * 返回动态 QQ JSON，所以 Retrofit 只负责拼 URL / 解析 HTTP，
 * 响应统一转成 kotlinx.serialization 的 [JsonElement]，再交给 [QqJson] 容错解析。
 */
class JsonElementConverterFactory : Converter.Factory() {
    override fun responseBodyConverter(
        type: Type,
        annotations: Array<out Annotation>,
        retrofit: Retrofit
    ): Converter<ResponseBody, *>? {
        if (type != JsonElement::class.java) return null
        return Converter<ResponseBody, JsonElement> { body ->
            body.use { QqJson.json.parseToJsonElement(it.string()) }
        }
    }
}

/**
 * 把请求重写到用户配置的 baseUrl（设置页可改，含局域网自建中转），
 * 并自动带上 `X-API-Token`。
 */
private class BaseUrlAndTokenInterceptor(
    private val settings: () -> com.muyun.yunyin.android.data.AppSettings
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val config = settings()
        val original = chain.request()

        val base = config.baseUrl.trim().toHttpUrlOrNull()
        var request = original
        if (base != null) {
            val target = original.url
            val builder: HttpUrl.Builder = target.newBuilder()
                .scheme(base.scheme)
                .host(base.host)
                .port(base.port)
            // 支持 baseUrl 带路径前缀，例如 http://ip:10890/api
            val prefix = base.encodedPath.trimEnd('/')
            if (prefix.isNotEmpty()) {
                builder.encodedPath(prefix + target.encodedPath)
            }
            val newUrl = runCatching { builder.build() }.getOrNull()
            if (newUrl != null) request = original.newBuilder().url(newUrl).build()
        }

        // 优先 Token；没有 Token 时由 CookieJar 自动附带 qr_session。
        // 登录/换取 Token 等 /api/auth/* 接口不能带旧 Token，否则会被判无效。
        val isAuthEndpoint = request.url.encodedPath.startsWith("/api/auth")
        if (!isAuthEndpoint &&
            config.token.isNotBlank() &&
            request.header("X-API-Token") == null
        ) {
            request = request.newBuilder().header("X-API-Token", config.token).build()
        }

        return chain.proceed(request)
    }
}

object ApiClient {

    /** Retrofit 需要一个固定 baseUrl 占位，真实地址由拦截器重写。 */
    private const val PLACEHOLDER_BASE_URL = "https://qqmr.muysky.cn/"

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedApi: QqService? = null

    lateinit var okHttpClient: OkHttpClient
        private set

    fun init(cacheDir: File, settings: SettingsRepository, cookieJar: okhttp3.CookieJar) {
        val cache = Cache(File(cacheDir, "http_cache"), 32L * 1024 * 1024)

        val logging = HttpLoggingInterceptor().apply {
            level = if (com.muyun.yunyin.android.BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        okHttpClient = OkHttpClient.Builder()
            .cache(cache)
            .cookieJar(cookieJar)
            .addInterceptor(BaseUrlAndTokenInterceptor { settings.current })
            .addInterceptor(logging)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        cachedApi = build(okHttpClient)
    }

    private fun build(client: OkHttpClient): QqService = Retrofit.Builder()
        .baseUrl(PLACEHOLDER_BASE_URL)
        .client(client)
        .addConverterFactory(JsonElementConverterFactory())
        .build()
        .create(QqService::class.java)

    /**
     * 每次取用时检查 baseUrl/token 是否变化；Retrofit 本身与地址无关，
     * 但保留该入口便于将来按配置切换证书等。
     */
    fun api(settings: SettingsRepository): QqService {
        val key = settings.current.baseUrl + "|" + settings.current.token
        val existing = cachedApi
        if (existing != null && cachedKey == key) return existing
        cachedKey = key
        return existing ?: build(okHttpClient).also { cachedApi = it }
    }

    suspend fun rawGet(url: String, token: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = okhttp3.Request.Builder()
                .url(url)
                .apply { token?.takeIf { it.isNotBlank() }?.let { header("X-API-Token", it) } }
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                response.body?.string().orEmpty()
            }
        }
    }
}
