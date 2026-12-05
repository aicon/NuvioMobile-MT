package com.nuvio.app.features.player

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSUserDefaults
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

internal actual fun createContainerProbeHttpClient(): HttpClient = HttpClient(Darwin) {
    followRedirects = true
    expectSuccess = false
    install(HttpTimeout) {
        requestTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
        connectTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
        socketTimeoutMillis = CONTAINER_PROBE_TIMEOUT_MS
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun readLocalContainerPrefix(url: String): ByteArray? {
    if (!url.startsWith("file:")) return null
    val path = url.removePrefix("file://")
    val file = fopen(path, "rb") ?: return null
    return try {
        val buffer = ByteArray(CONTAINER_PROBE_BYTES)
        val read = buffer.usePinned { pinned ->
            fread(pinned.addressOf(0), 1u.convert(), CONTAINER_PROBE_BYTES.convert(), file).toInt()
        }
        if (read <= 0) null else buffer.copyOf(read)
    } finally {
        fclose(file)
    }
}

internal actual object ContainerProbeCacheStorage {
    private const val prefix = "nuvio_container_probe_"

    actual fun load(key: String): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(prefix + key)

    actual fun save(key: String, value: String) {
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = prefix + key)
    }

    actual fun remove(key: String) {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(prefix + key)
    }
}
