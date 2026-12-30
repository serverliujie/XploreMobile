package com.xplore.mobile

import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class AuthRequiredException : IOException("需要访问密码")

class HttpStatusException(val code: Int, message: String) : IOException(message)

class XploreApi(private val device: DeviceConfig) {
    private val client = sharedClient

    private fun encodePath(path: String): String =
        path.split('/').joinToString("/") { seg ->
            URLEncoder.encode(seg, "UTF-8").replace("+", "%20")
        }

    fun buildUrl(path: String, query: String): String {
        val base = device.baseUrl + encodePath(path) + "?" + query
        return if (device.passHash.isNotEmpty()) "$base&pass=${device.passHash}" else base
    }

    private fun emptyBody(): RequestBody = "".toRequestBody(null)

    fun quit() {
        val req = Request.Builder().url(buildUrl("/", "cmd=quit")).put(emptyBody()).build()
        execute(req).close()
    }

    private fun execute(request: Request): Response {
        val resp = client.newCall(request).execute()
        if (resp.code == 401) {
            resp.close()
            throw AuthRequiredException()
        }
        if (!resp.isSuccessful) {
            val code = resp.code
            val detail = try {
                val ct = resp.body?.contentType()?.toString() ?: ""
                if (ct.startsWith("text/plain") || ct.contains("json")) {
                    resp.body?.string()?.trim()?.take(120).orEmpty()
                } else ""
            } catch (_: Throwable) {
                ""
            }
            resp.close()
            throw HttpStatusException(code, httpMessage(code, detail))
        }
        return resp
    }

    private fun httpMessage(code: Int, detail: String): String {
        val known = when (code) {
            401 -> "需要访问密码"
            403 -> "没有访问权限（HTTP 403）"
            404 -> "文件不存在或无法访问（HTTP 404）"
            416 -> "断点续传位置无效（HTTP 416）"
            in 500..599 -> "服务端错误（HTTP $code）"
            else -> null
        }
        val clean = detail.replace('\n', ' ').trim()
        val extra = if (clean.isNotEmpty() && clean.length <= 80 && (known == null || code >= 500)) clean else ""
        return when {
            known != null && extra.isNotEmpty() -> "$known：$extra"
            known != null -> known
            extra.isNotEmpty() -> "请求失败（HTTP $code）：$extra"
            else -> "请求失败（HTTP $code）"
        }
    }

    private fun getJson(path: String, query: String): JSONObject {
        val req = Request.Builder().url(buildUrl(path, query)).get().build()
        execute(req).use { resp ->
            val text = resp.body?.string() ?: throw IOException("空响应")
            val obj = JSONObject(text)
            if (obj.has("err")) throw IOException(obj.getString("err"))
            return obj
        }
    }

    fun listRoot(): ListResult {
        val obj = getJson("/", "cmd=list_root&filter=dirs")
        return ListResult(
            entries = parseFiles(obj, "/"),
            hasDon = obj.optBoolean("hasDon", true),
            deviceName = obj.optString("device_name", "")
        )
    }

    fun list(path: String, dirsOnly: Boolean = false, fs: String? = null): ListResult {
        val q = StringBuilder("cmd=list")
        if (dirsOnly) q.append("&filter=dirs")
        if (!fs.isNullOrEmpty()) q.append("&fs=").append(URLEncoder.encode(fs, "UTF-8"))
        val obj = getJson(path, q.toString())
        return ListResult(
            entries = parseFiles(obj, path),
            readOnly = obj.optBoolean("read_only", false),
            hasDon = obj.optBoolean("hasDon", true)
        )
    }

    private fun parseFiles(obj: JSONObject, parent: String): List<XEntry> {
        val arr = obj.optJSONArray("files") ?: return emptyList()
        val prefix = if (parent == "/") "" else parent.trimEnd('/')
        val out = ArrayList<XEntry>()
        for (i in 0 until arr.length()) {
            val it = arr.getJSONObject(i)
            val name = it.optString("n", "")
            val t = it.optInt("t", 2)
            val fullPath = when {
                t == 0 -> it.optString("mount", "/")
                parent == "/" -> "/$name"
                else -> "$prefix/$name"
            }
            out.add(
                XEntry(
                    name = if (t == 0 && name.isEmpty()) "/" else name,
                    path = fullPath,
                    type = t,
                    size = it.optLong("size", 0),
                    time = it.optLong("time", 0),
                    mime = it.optString("mime", "").ifEmpty { null },
                    hidden = it.optBoolean("hidden", false),
                    hasChildren = it.optBoolean("has_children", false),
                    symLink = it.optString("sym_link", "").ifEmpty { null },
                    fs = it.optString("fs", "").ifEmpty { null },
                    spaceTotal = it.optLong("space_total", 0),
                    spaceFree = it.optLong("space_free", 0),
                    label = it.optString("label", "").ifEmpty { null },
                    mount = it.optString("mount", "").ifEmpty { null }
                )
            )
        }
        return out
    }

    fun exists(path: String): Boolean {
        val obj = getJson(path, "cmd=exists")
        return obj.optBoolean("exists", false)
    }

    fun dirSize(path: String): Long {
        val obj = getJson(path, "cmd=dir_size")
        return obj.optLong("size", 0)
    }

    fun delete(path: String, fs: String? = null) {
        val q = StringBuilder("cmd=delete")
        if (!fs.isNullOrEmpty()) q.append("&fs=").append(URLEncoder.encode(fs, "UTF-8"))
        val req = Request.Builder().url(buildUrl(path, q.toString())).delete().build()
        execute(req).use { resp ->
            val obj = JSONObject(resp.body?.string() ?: "{}")
            if (obj.has("err")) throw IOException(obj.getString("err"))
            if (obj.has("ok") && !obj.getBoolean("ok")) throw IOException("删除失败")
        }
    }

    fun newDir(path: String, fs: String? = null) {
        val q = StringBuilder("cmd=new_dir")
        if (!fs.isNullOrEmpty()) q.append("&fs=").append(URLEncoder.encode(fs, "UTF-8"))
        val req = Request.Builder().url(buildUrl(path, q.toString())).put(emptyBody()).build()
        execute(req).use { resp ->
            val obj = JSONObject(resp.body?.string() ?: "{}")
            if (obj.has("err")) throw IOException(obj.getString("err"))
            if (obj.has("ok") && !obj.getBoolean("ok")) throw IOException("新建文件夹失败（目录不存在或无写入权限）")
        }
    }

    fun upload(
        targetPath: String,
        file: File,
        fs: String? = null,
        onProgress: (Long) -> Unit = {}
    ): Long {
        val q = StringBuilder("cmd=file&size=").append(file.length())
        if (!fs.isNullOrEmpty()) q.append("&fs=").append(URLEncoder.encode(fs, "UTF-8"))
        val body = object : RequestBody() {
            override fun contentType(): MediaType? = "application/octet-stream".toMediaTypeOrNull()
            override fun contentLength(): Long = file.length()
            override fun writeTo(sink: BufferedSink) {
                file.inputStream().use { input ->
                    val buf = ByteArray(16384)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        sink.write(buf, 0, n)
                        total += n
                        onProgress(total)
                    }
                }
            }
        }
        val req = Request.Builder().url(buildUrl(targetPath, q.toString())).post(body).build()
        execute(req).use { resp ->
            val text = resp.body?.string() ?: "{}"
            val obj = JSONObject(text)
            if (obj.has("err")) throw IOException(obj.getString("err"))
            return obj.optLong("length", file.length())
        }
    }

    fun downloadToFile(
        entry: XEntry,
        dest: File,
        startAt: Long,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val q = StringBuilder("cmd=file")
        if (!entry.fs.isNullOrEmpty()) q.append("&fs=").append(URLEncoder.encode(entry.fs, "UTF-8"))
        val builder = Request.Builder().url(buildUrl(entry.path, q.toString())).get()
        if (startAt > 0) builder.header("Range", "bytes=$startAt-")
        execute(builder.build()).use { resp ->
            val body = resp.body ?: throw IOException("无响应体")
            val append = resp.code == 206 && startAt > 0
            var total = if (append) startAt else 0L
            val expected = if (body.contentLength() > 0) startAt + body.contentLength() else entry.size
            dest.parentFile?.mkdirs()
            FileOutputStream(dest, append).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        total += n
                        onProgress(total, expected)
                    }
                }
            }
            return total
        }
    }

    fun fileUrl(entry: XEntry): String =
        buildUrl(entry.path, "cmd=file" + (entry.fs?.let { "&fs=" + URLEncoder.encode(it, "UTF-8") } ?: ""))

    companion object {
        private val sharedClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .writeTimeout(0, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

        fun computePassHash(password: String): String {
            val md5 = MessageDigest.getInstance("MD5").digest(password.toByteArray(Charsets.UTF_8))
            val out = ByteArray(6)
            for (i in 0..5) out[i] = (md5[i].toInt() xor md5[i + 6].toInt()).toByte()
            return out.joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
