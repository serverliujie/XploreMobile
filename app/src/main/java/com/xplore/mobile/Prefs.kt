package com.xplore.mobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("xplore_mobile", Context.MODE_PRIVATE)

    fun devices(): List<DeviceConfig> {
        val raw = sp.getString("devices", "") ?: ""
        if (raw.isEmpty()) return listOf(defaultDevice())
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DeviceConfig(
                    id = o.optString("id", "dev_default"),
                    name = o.optString("name", "设备"),
                    host = o.optString("host", "192.168.136.22"),
                    port = o.optInt("port", 1111),
                    passHash = o.optString("passHash", "")
                )
            }
        } catch (_: Exception) {
            listOf(defaultDevice())
        }
    }

    fun saveDevices(list: List<DeviceConfig>) {
        val arr = JSONArray()
        list.forEach { d ->
            val o = JSONObject()
            o.put("id", d.id)
            o.put("name", d.name)
            o.put("host", d.host)
            o.put("port", d.port)
            o.put("passHash", d.passHash)
            arr.put(o)
        }
        sp.edit().putString("devices", arr.toString()).apply()
    }

    fun currentDevice(): DeviceConfig {
        val id = sp.getString("current_id", "dev_default") ?: "dev_default"
        return devices().firstOrNull { it.id == id } ?: devices().first()
    }

    fun setCurrent(id: String) {
        sp.edit().putString("current_id", id).apply()
    }

    fun addOrUpdate(device: DeviceConfig) {
        val list = devices().toMutableList()
        val idx = list.indexOfFirst { it.id == device.id }
        if (idx >= 0) list[idx] = device else list.add(device)
        saveDevices(list)
    }

    fun remove(id: String): Boolean {
        val all = devices()
        val list = all.filter { it.id != id }
        if (list.isEmpty() || list.size == all.size) return false
        saveDevices(list)
        if (sp.getString("current_id", "dev_default") == id) setCurrent(list.first().id)
        return true
    }

    companion object {
        fun defaultDevice() = DeviceConfig(
            id = "dev_default",
            name = "rockchip MS-R4D-by1997mtnh",
            host = "192.168.1.18",
            port = 1111,
            passHash = ""
        )
    }
}
