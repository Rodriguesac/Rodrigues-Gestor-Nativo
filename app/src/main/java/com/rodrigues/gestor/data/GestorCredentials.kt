package com.rodrigues.gestor.data

import android.content.Context

object GestorCredentials {
    private const val PREFS = "rodrigues_gestor_secure"
    private const val KEY_PIN = "operator_pin"
    private const val KEY_SESSION = "app_session_token"
    @Volatile var session: String = ""; private set

    @Volatile
    var pin: String = ""
        private set

    private var appContext: Context? = null

    fun load(context: Context): String {
        appContext = context.applicationContext
        session = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SESSION, "").orEmpty()
        pin = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PIN, "")
            .orEmpty()
            .filter { it.isDigit() }
            .take(6)
        return pin
    }

    fun save(context: Context, value: String) {
        appContext = context.applicationContext
        pin = value.filter { it.isDigit() }.take(6)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PIN, pin)
            .apply()
    }

    fun saveSession(context: Context, token: String) {
        appContext = context.applicationContext
        session = token.trim().takeIf { it.matches(Regex("[A-Za-z0-9_-]{40,80}")) }.orEmpty()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SESSION, session).apply()
    }

    fun clear() {
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.edit()
            ?.remove(KEY_PIN)
            ?.remove(KEY_SESSION)
            ?.apply()
        pin = ""
        session = ""
    }
}
