package com.livingroom.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal class LocalMediaFiles(private val context: Context) {
    data class Volume(val id: String, val label: String, val root: File)

    fun volumes(): List<Volume> = context.getSystemService(StorageManager::class.java).storageVolumes
        .mapNotNull { volume ->
            val id = if (volume.isPrimary) PRIMARY else volume.uuid ?: return@mapNotNull null
            if (volume.state != Environment.MEDIA_MOUNTED && volume.state != Environment.MEDIA_MOUNTED_READ_ONLY) {
                return@mapNotNull null
            }
            val root = runCatching { volume.directory?.canonicalFile }.getOrNull() ?: return@mapNotNull null
            Volume(id, if (volume.isPrimary) "内部存储" else volume.getDescription(context), root)
        }.sortedBy { it.id != PRIMARY }

    fun root(volume: Volume): Uri = Uri.Builder().scheme(SCHEME).authority(volume.id).build()

    fun label(uri: Uri): String {
        val volume = volumes().firstOrNull { it.id == uri.authority }?.label ?: (uri.authority ?: "本地存储")
        return (listOf(volume) + uri.pathSegments).joinToString(" / ")
    }

    fun resolve(uri: Uri, mounted: List<Volume> = volumes()): File {
        require(uri.scheme == SCHEME && uri.query == null && uri.fragment == null)
        val volume = mounted.firstOrNull { it.id == uri.authority } ?: throw IOException("存储设备未连接")
        val path = uri.pathSegments
        if (path.any { it.isEmpty() || it == "." || it == ".." || '/' in it || '\\' in it } ||
            path.firstOrNull().equals("Android", true)) throw IOException("目录不可访问")
        val file = path.fold(volume.root, ::File)
        if (file.canonicalFile != file || !file.toPath().startsWith(volume.root.toPath())) {
            throw IOException("目录不可访问")
        }
        return file
    }

    fun location(path: File): Uri? = runCatching {
        val canonical = path.canonicalFile
        volumes().firstNotNullOfOrNull { volume ->
            if (!canonical.toPath().startsWith(volume.root.toPath())) return@firstNotNullOfOrNull null
            val relative = canonical.relativeTo(volume.root).invariantSeparatorsPath
            val parts = relative.split('/').filter(String::isNotEmpty)
            if (parts.firstOrNull().equals("Android", true)) return@firstNotNullOfOrNull null
            root(volume).buildUpon().apply { parts.forEach(::appendPath) }.build()
        }
    }.getOrNull()

    fun primaryFile(relativePath: String?, name: String, mounted: List<Volume>): File? = runCatching {
        val primary = mounted.firstOrNull { it.id == PRIMARY } ?: return@runCatching null
        val parts = relativePath.orEmpty().split('/').filter(String::isNotEmpty) + name
        resolve(root(primary).buildUpon().apply { parts.forEach(::appendPath) }.build(), mounted)
    }.getOrNull()

    fun children(uri: Uri, mounted: List<Volume> = volumes()): List<File> {
        val folder = resolve(uri, mounted)
        val entries = folder.listFiles() ?: throw IOException("无法读取此目录")
        return entries.filter { file ->
            !Files.isSymbolicLink(file.toPath()) &&
                !(uri.pathSegments.isEmpty() && file.name.equals("Android", ignoreCase = true))
        }.sortedWith(compareBy<File> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    companion object {
        const val SCHEME = "stella-local"
        private const val PRIMARY = "primary"
    }
}

internal fun Activity.pickLocalMedia(
    title: String,
    directory: Boolean = false,
    initialFile: File? = null,
    accept: (String) -> Boolean = ::playableExtension,
    onPick: (Uri) -> Unit
) {
    if (!Environment.isExternalStorageManager()) {
        AlertDialog.Builder(this).setTitle(title)
            .setMessage("此设备没有系统文件选择器。使用内置文件浏览器需要共享存储访问权限。")
            .setNegativeButton("关闭", null)
            .setPositiveButton("打开授权设置") { _, _ ->
                val request = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                val opened = runCatching { startActivity(request) }.isSuccess ||
                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }.isSuccess
                if (!opened) AlertDialog.Builder(this).setMessage("当前固件没有提供此授权入口。")
                    .setPositiveButton("确定", null).show()
            }.show()
        return
    }

    val local = LocalMediaFiles(this)
    fun browse(folder: Uri?) {
        if (folder == null) {
            val volumes = local.volumes()
            AlertDialog.Builder(this).setTitle(title)
                .setItems(volumes.map(LocalMediaFiles.Volume::label).toTypedArray()) { _, index -> browse(local.root(volumes[index])) }
                .setNegativeButton("取消", null).show()
            return
        }
        val entries = runCatching { local.children(folder) }.getOrElse {
            AlertDialog.Builder(this).setTitle(title).setMessage(it.message ?: "无法读取此目录")
                .setPositiveButton("返回存储列表") { _, _ -> browse(null) }.show()
            return
        }.filter { it.isDirectory || (!directory && it.isFile && accept(it.name)) }
        val labels = listOf("上一级") + (if (directory) listOf("选择当前目录") else emptyList()) +
            entries.map { if (it.isDirectory) "${it.name} /" else it.name }
        AlertDialog.Builder(this).setTitle(local.label(folder))
            .setItems(labels.toTypedArray()) { _, index ->
                when {
                    index == 0 -> browse(if (folder.pathSegments.isEmpty()) null else Uri.Builder()
                        .scheme(LocalMediaFiles.SCHEME).authority(folder.authority)
                        .apply { folder.pathSegments.dropLast(1).forEach(::appendPath) }.build())
                    directory && index == 1 -> onPick(folder)
                    else -> {
                        val file = entries[index - if (directory) 2 else 1]
                        val child = folder.buildUpon().appendPath(file.name).build()
                        if (file.isDirectory) browse(child)
                        else runCatching { onPick(Uri.fromFile(local.resolve(child))) }.onFailure {
                            AlertDialog.Builder(this).setMessage("文件暂时无法访问").setPositiveButton("确定", null).show()
                        }
                    }
                }
            }.setNegativeButton("取消", null).show()
    }
    browse(initialFile?.parentFile?.let(local::location))
}
