package com.photoorganizer.app

import android.app.Application
import com.photoorganizer.app.data.AppDatabase

class PhotoOrganizerApp : Application() {
    val db: AppDatabase by lazy { AppDatabase.get(this) }
}
