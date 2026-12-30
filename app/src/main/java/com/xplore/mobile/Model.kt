package com.xplore.mobile

data class DeviceConfig(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val passHash: String = ""
) {
    val baseUrl: String get() = "http://$host:$port"
}

data class XEntry(
    val name: String,
    val path: String,
    val type: Int,
    val size: Long = 0,
    val time: Long = 0,
    val mime: String? = null,
    val hidden: Boolean = false,
    val hasChildren: Boolean = false,
    val symLink: String? = null,
    val fs: String? = null,
    val spaceTotal: Long = 0,
    val spaceFree: Long = 0,
    val label: String? = null,
    val mount: String? = null
) {
    val isAudio: Boolean
        get() = type == 2 && (
            mime?.startsWith("audio/") == true ||
                name.substringAfterLast('.').lowercase() in
                setOf("mp3", "m4a", "wav", "ogg", "flac", "aac", "opus", "amr")
            )
}

data class ListResult(
    val entries: List<XEntry>,
    val readOnly: Boolean = false,
    val hasDon: Boolean = true,
    val deviceName: String = ""
)

data class TransferTask(
    val id: Long = System.currentTimeMillis(),
    val displayName: String,
    val remotePath: String,
    val direction: Int,
    val totalBytes: Long = 0,
    val doneBytes: Long = 0,
    val state: Int = STATE_DOING,
    val error: String? = null,
    val resumeSupported: Boolean = false
) {
    val progress: Int
        get() = if (totalBytes <= 0) 0 else (doneBytes * 100 / totalBytes).toInt().coerceIn(0, 100)

    companion object {
        const val UPLOAD = 0
        const val DOWNLOAD = 1
        const val STATE_DOING = 0
        const val STATE_DONE = 1
        const val STATE_ERROR = 2
        const val STATE_CANCELED = 3
    }
}
