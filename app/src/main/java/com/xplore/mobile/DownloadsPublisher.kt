package com.xplore.mobile

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/**
 * Android 10+（API 29+）把下载完成的临时文件发布到公共 Download/Xplore/。
 *
 * 通过 MediaStore.Downloads 写入，不需要申请任何存储权限；写入过程先标记 IS_PENDING，
 * 全部字节写完后再置 0，避免文件管理器/相册看到半截文件。
 */
object DownloadsPublisher {
    const val SUB_DIR = "Xplore"

    fun publishToDownloads(displayName: String, mime: String?, source: File): Uri {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IOException("当前系统不支持 MediaStore 下载目录")
        }
        val resolver = App.instance.contentResolver
        val relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + SUB_DIR + "/"
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mime?.takeIf { it.isNotBlank() } ?: guessMime(displayName))
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
            put(MediaStore.Downloads.DATE_ADDED, now / 1000)
            put(MediaStore.Downloads.DATE_MODIFIED, now / 1000)
        }
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = resolver.insert(collection, values)
            ?: throw IOException("无法在 Download/$SUB_DIR 创建文件")
        try {
            val out = resolver.openOutputStream(uri, "w")
                ?: throw IOException("无法写入 Download/$SUB_DIR")
            out.use { os ->
                source.inputStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        os.write(buf, 0, n)
                    }
                    os.flush()
                }
            }
            val done = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
                put(MediaStore.Downloads.DATE_MODIFIED, System.currentTimeMillis() / 1000)
            }
            resolver.update(uri, done, null, null)
            return uri
        } catch (e: Throwable) {
            // 失败时删除挂起中的条目，避免公共目录留下 0 字节或半截文件
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
            if (e is IOException) throw e
            throw IOException("保存到 Download/$SUB_DIR 失败：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun guessMime(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return "application/octet-stream"
    }
}
