package com.offlineradar.app

import android.app.Application
import android.os.Build
import com.offlineradar.app.core.database.OfflineRadarDatabase
import com.offlineradar.app.core.network.NearbyMeshManager

class OfflineRadarApp : Application() {
    lateinit var database: OfflineRadarDatabase
        private set

    lateinit var meshManager: NearbyMeshManager
        private set

    override fun onCreate() {
        super.onCreate()
        database = OfflineRadarDatabase.getInstance(this)
        val defaultName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        meshManager = NearbyMeshManager(
            context = this,
            database = database,
            localDeviceName = defaultName
        )
    }
}
