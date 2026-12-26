package com.nlhaiuy.davnil

import android.app.Application
import com.nlhaiuy.davnil.data.Diagnostics

class DavnilApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}
