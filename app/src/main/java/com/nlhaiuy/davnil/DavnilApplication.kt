package com.nlhaiuy.davnil

import android.app.Application
import com.nlhaiuy.davnil.data.Diagnostics
import com.nlhaiuy.davnil.update.AutoUpdate

class DavnilApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
        AutoUpdate.schedulePeriodic(this)
    }
}
