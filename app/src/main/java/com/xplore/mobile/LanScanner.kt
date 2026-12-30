package com.xplore.mobile

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class ScanResult(
    val host: String,
    val port: Int,
    val deviceName: String = "",
    val needPassword: Boolean = false
)

/** 一个待扫描的局域网网段 */
data class LanSubnet(val label: String, val hosts: List<String>)

object LanScanner {
    /** 手机多网络（蜂窝、VPN、虚拟网卡）时只扫描常见局域网私网网段 */
    private val skipInterfacePrefixes = listOf(
        "rmnet", "ccmni", "pdp", "tun", "tap", "ppp", "dummy", "sit", "ip6tnl",
        "gre", "wg", "zt", "p2p", "v4-", "bridge", "ifb"
    )

    // 实测 X-plore 的 list_root 偶发 3~4 秒才返回（设备休眠/刚唤醒时），故把读超时放宽，
    // 而不可达主机在 connect 阶段就会被 800ms 超时快速淘汰，不影响整体扫描速度。
    private val scanClient = OkHttpClient.Builder()
        .connectTimeout(800, TimeUnit.MILLISECONDS)
        .readTimeout(5000, TimeUnit.MILLISECONDS)
        .callTimeout(5500, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .connectionPool(ConnectionPool(16, 1, TimeUnit.SECONDS))
        .build()

    /**
     * 枚举本机所有处于 UP 状态的私网 IPv4 接口（10/8、172.16/12、192.168/16），
     * 生成待扫描的主机列表。网段大于 /22 时（如 /16）只扫描本机所在 /24，避免扫描量过大。
     */
    fun discover(): List<LanSubnet> {
        val out = ArrayList<LanSubnet>()
        val seenHosts = HashSet<String>()
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        } catch (_: Throwable) {
            emptyList()
        }
        for (ni in interfaces) {
            try {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual || ni.isPointToPoint) continue
                val name = ni.name.lowercase()
                if (skipInterfacePrefixes.any { name.startsWith(it) }) continue
                for (ia in ni.interfaceAddresses) {
                    val addr = ia.address as? Inet4Address ?: continue
                    if (addr.isLoopbackAddress || addr.isLinkLocalAddress) continue
                    if (!addr.isSiteLocalAddress) continue  // 仅保留 10/8、172.16/12、192.168/16
                    val ip = addr.hostAddress ?: continue
                    val prefix = ia.networkPrefixLength.toInt().let { if (it in 1..32) it else 24 }
                    val scanPrefix = if (prefix < 22) 24 else prefix
                    if (scanPrefix > 30) continue
                    val ipInt = ipToInt(ip)
                    val mask = -1 shl (32 - scanPrefix)
                    val network = ipInt and mask
                    val networkLong = network.toLong() and 0xFFFFFFFFL
                    val broadcastLong = (network or mask.inv()).toLong() and 0xFFFFFFFFL
                    val hosts = ArrayList<String>()
                    var h = networkLong + 1
                    while (h < broadcastLong && hosts.size < 1022) {
                        val hostIp = intToIp(h.toInt())
                        if (hostIp != ip && seenHosts.add(hostIp)) hosts.add(hostIp)
                        h++
                    }
                    if (hosts.isNotEmpty()) {
                        out.add(LanSubnet("${intToIp(network)}/$scanPrefix · ${ni.name}", hosts))
                    }
                }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    /** 探测单个地址是否为 X-plore WiFi 服务（GET /?cmd=list_root，不依赖 HEAD/OPTIONS） */
    suspend fun probe(host: String, port: Int): ScanResult? = suspendCancellableCoroutine { cont ->
        val request = try {
            Request.Builder().url("http://$host:$port/?cmd=list_root").header("Connection", "close").get().build()
        } catch (_: Throwable) {
            if (cont.isActive) cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val call = scanClient.newCall(request)
        val done = AtomicBoolean(false)
        fun finish(result: ScanResult?) {
            if (done.compareAndSet(false, true) && cont.isActive) cont.resume(result)
        }
        cont.invokeOnCancellation { try { call.cancel() } catch (_: Throwable) {} }
        try {
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    finish(null)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { r ->
                            if (r.code == 401) {
                                finish(ScanResult(host, port, "", true))
                                return
                            }
                            if (!r.isSuccessful) {
                                finish(null)
                                return
                            }
                            val text = r.body?.string().orEmpty()
                            val obj = try {
                                JSONObject(text)
                            } catch (_: Throwable) {
                                null
                            }
                            if (obj == null || (!obj.has("files") && !obj.has("device_name"))) {
                                finish(null)
                                return
                            }
                            finish(ScanResult(host, port, obj.optString("device_name", ""), false))
                        }
                    } catch (_: Throwable) {
                        finish(null)
                    }
                }
            })
        } catch (_: Throwable) {
            finish(null)
        }
    }

    fun ipToLong(ip: String): Long {
        val parts = ip.split('.')
        return ipToInt(ip).toLong() and 0xFFFFFFFFL
    }

    private fun ipToInt(ip: String): Int {
        val p = ip.split('.').map { it.toIntOrNull() ?: 0 }
        if (p.size < 4) return 0
        return (p[0] shl 24) or (p[1] shl 16) or (p[2] shl 8) or p[3]
    }

    private fun intToIp(v: Int): String =
        "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"
}
