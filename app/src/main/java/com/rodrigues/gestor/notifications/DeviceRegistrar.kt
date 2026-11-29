package com.rodrigues.gestor.notifications

import android.os.Build
import com.google.firebase.messaging.FirebaseMessaging
import com.rodrigues.gestor.BuildConfig
import com.rodrigues.gestor.data.GestorCredentials
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object DeviceRegistrar {
    private const val ENDPOINT = "https://fdqqwdplprzpqufpgdrm.supabase.co/functions/v1/gestor-device-register-v2"

    fun register(token: String) {
        val session = GestorCredentials.session
        if (token.isBlank() || session.isBlank()) return
        // Use the session-bound device registry; never subscribe to a public order topic.
        FirebaseMessaging.getInstance().unsubscribeFromTopic("gestor-pedidos")
        thread(name = "GestorDeviceRegister") {
            runCatching {
                val payload = JSONObject().put("token", token).put("session_token", session)
                    .put("package", "com.rodrigues.gestor").put("model", Build.MANUFACTURER + " " + Build.MODEL)
                    .put("sdk", Build.VERSION.SDK_INT).put("app_version", BuildConfig.VERSION_NAME)
                val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 8_000; readTimeout = 8_000
                    doOutput = true; useCaches = false
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                try {
                    if (GestorCredentials.session != session) return@runCatching
                    connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    connection.responseCode
                } finally { connection.disconnect() }
            }
        }
    }
}
