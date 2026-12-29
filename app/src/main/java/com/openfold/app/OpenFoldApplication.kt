package com.openfold.app

import android.app.Application
import com.openfold.app.data.MediaImporter
import com.openfold.app.data.MediaLibrary

class OpenFoldApplication : Application() {
    lateinit var library: MediaLibrary
        private set
    lateinit var importer: MediaImporter
        private set

    override fun onCreate() {
        super.onCreate()
        library = MediaLibrary(this)
        importer = MediaImporter(this, library)
    }
}
