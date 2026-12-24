package com.glasstv.launcher

import android.app.Application
import com.glasstv.launcher.data.CrashLog

/** Only here so a crash anywhere (the home screen, the media listener, the Home button) is written down first. */
class GlassTvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
