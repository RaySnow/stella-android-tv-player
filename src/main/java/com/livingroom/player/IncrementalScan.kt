package com.livingroom.player

import android.net.Uri
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException

internal data class ScanFile(val name: String, val uri: Uri, val version: String?) {
    companion object {
        fun local(file: File) = ScanFile(file.name, Uri.fromFile(file), fileVersion(file.length(), file.lastModified()))
    }
}

internal fun fileVersion(size: Long, modified: Long): String? =
    if (size >= 0 && modified > 0) "$size:$modified" else null

internal class IncrementalScan(previous: List<LibraryItem>, private val cancelled: () -> Boolean) {
    private val saved = previous.associateBy(LibraryItem::id)
    private val smbIds = previous.filter { it.uri.scheme == "smb" }.associateBy { smbIdentity(it.uri) }
    val hasPrevious: Boolean get() = saved.isNotEmpty()
    var refreshed = 0
        private set
    var reused = 0
        private set

    fun checkpoint() {
        if (cancelled() || Thread.currentThread().isInterrupted) throw CancellationException("Media scan stopped")
    }

    fun resolve(item: LibraryItem, version: String?, metadataAvailable: () -> Boolean = { true },
                refresh: () -> LibraryItem): LibraryItem {
        checkpoint()
        val previous = saved[item.id] ?: if (item.uri.scheme == "smb") smbIds[smbIdentity(item.uri)] else null
        if (version != null && previous?.scanVersion == version) {
            reused++
            return previous.copy(sidecar = item.sidecar, localPath = item.localPath)
        }
        val updated = refresh()
        checkpoint()
        refreshed++
        val reliable = metadataAvailable()
        return updated.copy(uri = previous?.uri ?: updated.uri,
            metadata = if (reliable) updated.metadata else previous?.metadata ?: updated.metadata,
            scanVersion = version.takeIf { reliable })
    }

    private fun smbIdentity(uri: Uri) = Triple(uri.host?.lowercase(Locale.ROOT),
        uri.port.takeIf { it > 0 } ?: 445, uri.pathSegments)
}
