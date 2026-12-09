package com.muyun.yunyin.tv.update

import android.content.Context
import okhttp3.OkHttpClient
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * GitHub API 的 HTTPS 客户端。
 *
 * Android 4.4 的系统根证书库太旧，访问 api.github.com 会
 * `CertPathValidatorException: Trust anchor ... not found`。
 * 这里加载随 APK 打包的 Mozilla 根证书（assets/cacert.pem，来自 Node 的 rootCertificates），
 * 仅用于更新检查；中转后端仍使用系统信任链。
 */
object UpdateHttpClient {

    fun create(context: Context): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
        runCatching { applyBundledTrust(context, builder) }
        return builder.build()
    }

    private fun applyBundledTrust(context: Context, builder: OkHttpClient.Builder) {
        val certificates = context.assets.open("cacert.pem").use { input ->
            CertificateFactory.getInstance("X.509")
                .generateCertificates(input)
                .filterIsInstance<X509Certificate>()
        }
        if (certificates.isEmpty()) return

        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        certificates.forEachIndexed { index, certificate ->
            keyStore.setCertificateEntry("ca$index", certificate)
        }

        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(keyStore)
        val trustManager = factory.trustManagers
            .filterIsInstance<X509TrustManager>()
            .firstOrNull() ?: return

        val sslContext = runCatching { SSLContext.getInstance("TLS", "Conscrypt") }
            .getOrElse { SSLContext.getInstance("TLS") }
        sslContext.init(null, arrayOf<TrustManager>(trustManager), null)

        builder.sslSocketFactory(sslContext.socketFactory, trustManager)
    }
}
