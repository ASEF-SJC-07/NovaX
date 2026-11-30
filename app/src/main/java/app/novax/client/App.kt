package app.novax.client

import android.app.Application
import app.novax.client.data.Store

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
    }
}
