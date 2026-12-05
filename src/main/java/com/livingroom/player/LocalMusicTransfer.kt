package com.livingroom.player

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import java.io.FileNotFoundException

private const val TRANSFER_MIME = "application/vnd.stallanet.local-music+json"
private const val TRANSFER_PATH = "/local-library"

internal fun openLocalMusicTransfer(activity: Activity) {
    val uri = Uri.parse("content://${activity.packageName}.music-transfer$TRANSFER_PATH")
    val intent = Intent(Intent.ACTION_VIEW).setPackage("ai.stallanet.music").setDataAndType(uri, TRANSFER_MIME)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        activity.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(activity, "请先安装支持音乐数据迁移的 Stella 音乐", Toast.LENGTH_LONG).show()
    }
}

class LocalMusicTransferProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String? = TRANSFER_MIME.takeIf { uri.encodedPath == TRANSFER_PATH }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r" || uri.encodedPath != TRANSFER_PATH) throw FileNotFoundException()
        val library = MediaLibrary(requireNotNull(context))
        return openPipeHelper(uri, TRANSFER_MIME, null, library) { descriptor, _, _, _, source ->
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output ->
                output.write(requireNotNull(source).legacyMusicTransfer().toByteArray(Charsets.UTF_8))
            }
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
