package com.muyun.yunyin.tv.api

import com.muyun.yunyin.tv.BuildConfig
import com.muyun.yunyin.tv.data.AppSettings
import com.muyun.yunyin.tv.data.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.Cache
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Converter
import retrofit2.Retrofit
import java.io.File
import java.lang.reflect.Type
import java.util.concurrent.TimeUnit

/** 动态 QQ JSON → kotlinx JsonElement。 */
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
    private val settings: () -> AppSettings
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val config = settings()
        val original = chain.request()

        val base = HttpUrl.parse(config.baseUrl.trim())
        var request = original
        if (base != null) {
            val target = original.url()
            val builder: HttpUrl.Builder = target.newBuilder()
                .scheme(base.scheme())
                .host(base.host())
                .port(base.port())
            val prefix = base.encodedPath().trimEnd('/')
            if (prefix.isNotEmpty()) {
                builder.encodedPath(prefix + target.encodedPath())
            }
            runCatching { builder.build() }.getOrNull()?.let { newUrl ->
                request = original.newBuilder().url(newUrl).build()
            }
        }

        // /api/auth/* 不能带旧 Token，否则会被判无效
        val isAuthEndpoint = request.url().encodedPath().startsWith("/api/auth")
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

    private const val PLACEHOLDER_BASE_URL = "https://qqmr.muysky.cn/"

    @Volatile
    private var cachedApi: QqService? = null

    lateinit var okHttpClient: OkHttpClient
        private set

    fun init(cacheDir: File, settings: SettingsRepository, cookieJar: okhttp3.CookieJar) {
        val cache = Cache(File(cacheDir, "http_cache"), 32L * 1024 * 1024)

        val logging = HttpLoggingInterceptor().apply {
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
        }

        okHttpClient = OkHttpClient.Builder()
            .cache(cache)
            .connectionSpecs(
                listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT)
            )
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
     * 真实地址由拦截器按设置重写；这里只保证 ApiClient 已初始化。
     */
    fun api(@Suppress("UNUSED_PARAMETER") settings: SettingsRepository): QqService {
        val existing = cachedApi
        if (existing != null) return existing
        return synchronized(this) {
            cachedApi ?: build(okHttpClient).also { cachedApi = it }
        }
    }

    suspend fun rawGet(url: String, token: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .apply {
                        token?.takeIf { it.isNotBlank() }?.let { header("X-API-Token", it) }
                    }
                    .build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) error("HTTP ${response.code()}")
                    response.body()?.string().orEmpty()
                }
            }
        }
}
