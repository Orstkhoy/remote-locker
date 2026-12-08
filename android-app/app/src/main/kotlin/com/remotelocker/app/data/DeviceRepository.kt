package com.remotelocker.app.data

import android.content.Context
import com.remotelocker.app.model.PairedPc
import org.json.JSONArray
import org.json.JSONObject

class DeviceRepository(context: Context) {
    private val prefs = context.getSharedPreferences("remotelocker_store_v1", Context.MODE_PRIVATE)

    fun loadDevices(): List<PairedPc> {
        val raw = prefs.getString("devices_json", "[]") ?: "[]"
        val list = mutableListOf<PairedPc>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    PairedPc(
                        id = obj.getString("id"),
                        name = obj.optString("name", "My PC"),
                        host = obj.optString("host", ""),
                        port = obj.optInt("port", 9847),
                        secret = obj.getString("secret"),
                        relayUrl = obj.optString("relayUrl", "")
                    )
                )
            }
        } catch (_: Exception) { }
        return list
    }

    fun saveDevices(devices: List<PairedPc>) {
        val arr = JSONArray()
        for (d in devices) {
            arr.put(JSONObject().apply {
                put("id", d.id)
                put("name", d.name)
                put("host", d.host)
                put("port", d.port)
                put("secret", d.secret)
                put("relayUrl", d.relayUrl)
            })
        }
        prefs.edit().putString("devices_json", arr.toString()).apply()
    }

    fun getSelectedDeviceId(): String? = prefs.getString("selected_device_id", null)

    fun setSelectedDeviceId(id: String?) {
        prefs.edit().putString("selected_device_id", id).apply()
    }

    fun isBiometricRequiredForUnlock(): Boolean = prefs.getBoolean("biometric_unlock", true)

    fun setBiometricRequiredForUnlock(enabled: Boolean) {
        prefs.edit().putBoolean("biometric_unlock", enabled).apply()
    }
}
