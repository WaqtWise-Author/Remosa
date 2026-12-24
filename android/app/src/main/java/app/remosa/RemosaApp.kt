package app.remosa

import android.app.Application
import app.remosa.service.RemosaConnectionService

/**
 * Application class. Eagerly creates the foreground service notification
 * channel so it exists before any connect() call.
 */
class RemosaApp : Application() {

    companion object {
        @Volatile
        lateinit var instance: RemosaApp
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        RemosaConnectionService.ensureNotificationChannel(this)
    }
}
