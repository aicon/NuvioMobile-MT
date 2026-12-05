package com.nuvio.app.features.player

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.io.File
import java.io.FileInputStream

internal actual fun createContainerProbeHttpClient(): HttpClient = HttpClient(OkHttp) {
    followRedirects = true
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
        connectTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
        socketTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
    }
    engine {
        config {
            followRedirects(true)
            followSslRedirects(true)
            retryOnConnectionFailure(false)
        }
    }
}

internal actual fun readLocalContainerPrefix(url: String): ByteArray? {
    val uri = Uri.parse(url)
    val stream = when (uri.scheme?.lowercase()) {
        "file" -> uri.path?.let { path -> FileInputStream(File(path)) }
        "content" -> PlayerSettingsStorage.applicationContext()
            ?.contentResolver
            ?.openInputStream(uri)
        else -> null
    } ?: return null
    return stream.use { input ->
        val buffer = ByteArray(CONTAINER_PROBE_BYTES)
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count < 0) break
            offset += count
        }
        if (offset == 0) null else buffer.copyOf(offset)
    }
}

internal actual object ContainerProbeCacheStorage {
    private const val preferencesName = "nuvio_container_probe_cache"
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.applicationContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun load(key: String): String? = preferences?.getString(key, null)

    actual fun save(key: String, value: String) {
        preferences?.edit()?.putString(key, value)?.apply()
    }

    actual fun remove(key: String) {
        preferences?.edit()?.remove(key)?.apply()
    }
}
