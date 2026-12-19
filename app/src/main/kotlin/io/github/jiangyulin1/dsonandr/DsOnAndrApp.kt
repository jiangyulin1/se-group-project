package io.github.jiangyulin1.dsonandr

import android.app.Application
import io.github.jiangyulin1.dsonandr.runtime.AppContainer

class DsOnAndrApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }
}
