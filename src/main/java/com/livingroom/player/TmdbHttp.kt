package com.livingroom.player

import android.net.InetAddresses
import android.os.SystemClock
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal const val TMDB_API_HOST = "api.themoviedb.org"

internal object TmdbHttp {
    private val standard by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .callTimeout(9, TimeUnit.SECONDS)
            .build()
    }
    private val dnsHttp by lazy { standard.newBuilder().callTimeout(4, TimeUnit.SECONDS).build() }
    private val official by lazy {
        standard.newBuilder().dns { host ->
            if (host == TMDB_API_HOST) resolveOfficial() else Dns.SYSTEM.lookup(host)
        }.build()
    }

    private data class DnsAnswer(val addresses: List<InetAddress>, val expiresAt: Long)
    private var dnsAnswer: DnsAnswer? = null

    fun execute(request: Request): Response {
        if (request.url.host == TMDB_API_HOST) {
            try {
                return official.newCall(request).execute()
            } catch (failure: IOException) {
                if (failure is SSLException || Thread.currentThread().isInterrupted) throw failure
            }
        }
        return standard.newCall(request).execute()
    }

    @Synchronized
    private fun resolveOfficial(): List<InetAddress> {
        dnsAnswer?.takeIf { it.expiresAt > SystemClock.elapsedRealtime() }?.let { return it.addresses }
        // The resolver receives a hostname. The request URL and TLS identity remain the TMDB API hostname.
        val query = Request.Builder()
            .url("https://doh.pub/dns-query?name=$TMDB_API_HOST&type=A")
            .header("Accept", "application/dns-json")
            .build()
        val values = try {
            dnsHttp.newCall(query).execute().use { response ->
                if (!response.isSuccessful) throw IOException("DNS lookup failed")
                val json = response.body.byteStream().use { JSONObject(it.readLimited(16_384).toString(Charsets.UTF_8)) }
                if (json.optInt("Status", -1) != 0) throw IOException("DNS lookup failed")
                json.optJSONArray("Answer").objects().mapNotNull { answer ->
                    if (answer.optInt("type") != 1) return@mapNotNull null
                    val ip = runCatching { InetAddresses.parseNumericAddress(answer.getString("data")) }.getOrNull()
                    ip?.takeIf {
                        it is Inet4Address && !it.isAnyLocalAddress && !it.isLoopbackAddress &&
                            !it.isLinkLocalAddress && !it.isSiteLocalAddress && !it.isMulticastAddress
                    }?.let { it to answer.optLong("TTL", 60).coerceIn(0, 300) }
                }
            }
        } catch (failure: Exception) {
            throw UnknownHostException(TMDB_API_HOST).apply { initCause(failure) }
        }
        if (values.isEmpty()) throw UnknownHostException(TMDB_API_HOST)
        val addresses = values.map { it.first }.distinct()
        dnsAnswer = DnsAnswer(addresses, SystemClock.elapsedRealtime() + values.minOf { it.second } * 1_000)
        return addresses
    }
}
