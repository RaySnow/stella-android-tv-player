package com.livingroom.player

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.share.DiskShare
import org.json.JSONArray
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.interfaces.IMedia
import java.io.InputStream
import java.security.KeyStore
import java.util.ArrayDeque
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class SmbCredentials(private val context: Context) {
    data class Account(val user: String, val password: String, val domain: String)
    private val prefs = context.getSharedPreferences("smb_credentials", Context.MODE_PRIVATE)
    private val alias = "StellaPlayerSmb"

    fun save(source: Uri, user: String, password: String) {
        if (user.isBlank()) {
            remove(source)
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(source.toString().toByteArray())
        val bytes = JSONArray(listOf(user, password)).toString().toByteArray()
        val encrypted = Base64.encodeToString(cipher.iv + cipher.doFinal(bytes), Base64.NO_WRAP)
        prefs.edit().putString(source.toString(), encrypted).apply()
    }

    fun apply(source: Uri, media: Media) {
        val account = load(source) ?: return
        if (account.domain.isNotEmpty()) media.addOption(":smb-domain=${account.domain}")
        media.addOption(":smb-user=${account.user}")
        media.addOption(":smb-pwd=${account.password}")
    }

    fun load(source: Uri): Account? {
        val token = prefs.getString(source.toString(), null) ?: return null
        val bytes = Base64.decode(token, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        cipher.updateAAD(source.toString().toByteArray())
        val details = JSONArray(cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8))
        val account = details.getString(0)
        return Account(account.substringAfter('\\'), details.getString(1), account.substringBefore('\\', ""))
    }

    fun remove(source: Uri) {
        prefs.edit().remove(source.toString()).apply()
    }

    private fun key(): SecretKey = synchronized(SmbCredentials::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
}

internal fun smbSource(address: String): Uri {
    val input = address.trim()
    val uri = Uri.parse(if (input.startsWith("smb://", true)) "smb://" + input.substring(6) else "smb://$input")
    require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.pathSegments.isNotEmpty() &&
        uri.query == null && uri.fragment == null && uri.pathSegments.none { it == "." || it == ".." }) {
        "请输入 smb://主机/共享目录，账号和密码请分别填写"
    }
    return uri.buildUpon().path(uri.path.orEmpty().trimEnd('/') + "/").build()
}

private data class SmbEntry(val uri: Uri, val directory: Boolean, val version: String? = null)

internal fun <T> readSmbCompanion(context: Context, source: Uri, file: Uri, read: (InputStream) -> T): T {
    requireSmbFile(source, file)
    return withSmbShare(context, source) { share -> share.readFile(file, read) }
}

internal fun findSmbLyrics(context: Context, source: Uri, file: Uri, trackTitle: String): Uri? {
    requireSmbFile(source, file)
    val directory = file.pathSegments.dropLast(1)
    return withSmbShare(context, source) { share ->
        val matches = share.list(directory.drop(1).joinToString("\\")).mapNotNull { info ->
            val name = info.fileName
            if (!name.endsWith(".lrc", ignoreCase = true) || '/' in name || '\\' in name ||
                info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L) return@mapNotNull null
            val uri = file.buildUpon().path(null).apply { directory.forEach(::appendPath) }.appendPath(name).build()
            name to uri
        }
        findSidecar(file.lastPathSegment.orEmpty(), true, matches) ?: findSidecar("$trackTitle.audio", true, matches)
    }
}

internal fun readSmbVideoTitle(context: Context, source: Uri, file: Uri, stopped: () -> Boolean): String? =
    readSmbMediaAt(context, source, file) { size, read -> readVideoTitle(size, stopped, read) }

internal fun <T> readSmbMediaAt(context: Context, source: Uri, file: Uri,
    inspect: (Long, (Long, ByteArray, Int, Int) -> Int) -> T): T {
    requireSmbFile(source, file)
    return withSmbShare(context, source) { share ->
        share.openReadableFile(file, setOf(AccessMask.FILE_READ_DATA, AccessMask.FILE_READ_ATTRIBUTES)).use { entry ->
            val size = entry.getFileInformation(com.hierynomus.msfscc.fileinformation.FileStandardInformation::class.java).endOfFile
            inspect(size) { position, buffer, offset, length -> entry.read(buffer, position, offset, length) }
        }
    }
}

private fun requireSmbFile(source: Uri, file: Uri) {
    val segments = file.pathSegments
    val directory = source.pathSegments
    require(source.scheme == "smb" && file.scheme == "smb" && source.host.equals(file.host, true) &&
        source.port == file.port && file.userInfo == null && directory.isNotEmpty() &&
        segments.size > directory.size && segments.take(directory.size) == directory &&
        segments.none { it == "." || it == ".." || '\\' in it || '/' in it }) { "文件不在共享目录内" }
}

private fun <T> withSmbShare(context: Context, source: Uri, use: (DiskShare) -> T): T {
    val host = source.host ?: error("共享地址无效")
    val config = SmbConfig.builder().withTimeout(8, TimeUnit.SECONDS)
        .withSoTimeout(8, TimeUnit.SECONDS).withReadBufferSize(64 * 1024).build()
    val account = SmbCredentials(context).load(source)
    val auth = if (account == null) AuthenticationContext.anonymous()
    else AuthenticationContext(account.user, account.password.toCharArray(), account.domain)
    return SMBClient(config).use { client ->
        client.connect(host, source.port.takeIf { it > 0 } ?: 445).use { connection ->
            (connection.authenticate(auth).connectShare(source.pathSegments.first()) as DiskShare).use(use)
        }
    }
}

private fun <T> DiskShare.readFile(file: Uri, read: (InputStream) -> T): T =
    openReadableFile(file, setOf(AccessMask.FILE_READ_DATA)).use { entry -> entry.inputStream.use(read) }

private fun DiskShare.openReadableFile(file: Uri, access: Set<AccessMask>) =
    openFile(file.pathSegments.drop(1).joinToString("\\"), access, null, SMB2ShareAccess.ALL,
        SMB2CreateDisposition.FILE_OPEN, setOf(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE))

internal fun scanSmb(context: Context, source: Uri, scan: IncrementalScan): List<LibraryItem> {
    try {
        return withSmbShare(context, source) { share ->
            walkSmb(context, source, scan, readMetadata = { file -> share.readFile(file) { it.readLimited(256 * 1024) } }) { parent ->
                share.list(parent.pathSegments.drop(1).joinToString("\\")).mapNotNull { info ->
                    val name = info.fileName
                    if (name.isBlank() || name == "." || name == ".." || '/' in name || '\\' in name) return@mapNotNull null
                    val directory = info.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L
                    val uri = parent.buildUpon().appendPath(name).build()
                    SmbEntry(uri, directory, fileVersion(info.endOfFile, info.lastWriteTime.toEpochMillis()))
                }
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        scan.checkpoint()
    }
    // Older or unusual servers may still be browsable by LibVLC without exposing file versions.
    val vlc = LibVLC(context, arrayListOf("--ignore-filetypes=", "--no-sub-autodetect-file"))
    val credentials = SmbCredentials(context)
    return try {
        walkSmb(context, source, scan, readMetadata = { file ->
            readSmbCompanion(context, source, file) { it.readLimited(256 * 1024) }
        }) { parent -> smbChildren(vlc, credentials, source, parent) }.also {
            check(it.isNotEmpty() || !scan.hasPrevious) { "无法确认 SMB 目录为空" }
        }
    } finally {
        vlc.release()
    }
}

private fun walkSmb(
    context: Context,
    source: Uri,
    scan: IncrementalScan,
    readMetadata: (Uri) -> ByteArray,
    list: (Uri) -> List<SmbEntry>
): List<LibraryItem> {
    val queue = ArrayDeque<VideoFolder<Uri>>()
    val visited = HashSet<Uri>()
    val result = ArrayList<LibraryItem>()
    queue.add(VideoFolder(source, source.lastPathSegment.orEmpty()))
    while (queue.isNotEmpty()) {
            scan.checkpoint()
            val folder = queue.removeFirst()
            val parent = folder.address
            if (!visited.add(parent)) continue
            val entries = list(parent)
                .filter { it.uri.host.equals(source.host, true) && it.uri.port == source.port && it.uri.userInfo == null &&
                    it.uri.path.orEmpty().startsWith(source.path.orEmpty()) && it.uri != parent }
            val files = entries.filterNot(SmbEntry::directory).map { ScanFile(it.uri.lastPathSegment.orEmpty(), it.uri, it.version) }
            val nearby = files.map { it.name to it.uri }
            val catalog = VideoDirectory(context, files, source.toString(), folder.name, folder.parent, readMetadata)
            for (entry in entries) {
                if (entry.directory) {
                    queue.add(VideoFolder(entry.uri, entry.uri.lastPathSegment.orEmpty(), catalog))
                } else {
                    val filename = entry.uri.lastPathSegment.orEmpty()
                    if (!playableExtension(filename)) continue
                    val filenameBase = mediaName(filename)
                    val audio = isAudio(entry.uri)
                    val sidecar = findSidecar(filename, audio, nearby)
                    val item = LibraryItem(entry.uri, filenameBase, audio, sidecar = sidecar, source = source.toString())
                    result += scan.resolve(item, if (audio) entry.version else catalog.scanVersion(filename, entry.version),
                        catalog::metadataAvailable) {
                        if (audio) item else catalog.identify(item, filename)
                    }
                }
            }
    }
    return result
}

private fun smbChildren(vlc: LibVLC, credentials: SmbCredentials, source: Uri, parent: Uri): List<SmbEntry> {
    val media = Media(vlc, parent)
    try {
        credentials.apply(source, media)
        val finished = CountDownLatch(1)
        var status = 0
        media.setEventListener { event ->
            if (event.type == IMedia.Event.ParsedChanged) {
                status = event.parsedStatus
                finished.countDown()
            }
        }
        check(media.parseAsync(IMedia.Parse.ParseNetwork, 8000) && finished.await(10, TimeUnit.SECONDS) &&
            status == IMedia.ParsedStatus.Done) { "无法读取 SMB 目录" }
        val children = media.subItems()
        return try {
            (0 until children.count).mapNotNull { index ->
                children.getMediaAt(index)?.let {
                    try {
                        SmbEntry(it.uri, it.type == IMedia.Type.Directory ||
                            it.uri.encodedPath.orEmpty().endsWith('/'))
                    } finally {
                        it.release()
                    }
                }
            }
        } finally {
            children.release()
        }
    } finally {
        media.setEventListener(null)
        media.release()
    }
}
