package dev.esharp.camera.data

import okhttp3.OkHttpClient
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object Http {
    fun client(allowSelfSigned: Boolean): OkHttpClient.Builder {
        val builder = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        if (allowSelfSigned) {
            // 検証環境は自己署名の証明書。開発用ビルドでだけ有効にできる（要件 §5）
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), SecureRandom()) }
            builder.sslSocketFactory(context.socketFactory, trustAll).hostnameVerifier { _, _ -> true }
        }
        return builder
    }
}
