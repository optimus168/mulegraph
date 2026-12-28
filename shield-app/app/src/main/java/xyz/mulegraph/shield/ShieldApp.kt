package xyz.mulegraph.shield

import android.app.Application
import android.content.Context
import xyz.mulegraph.shield.data.Repo
import xyz.mulegraph.shield.device.Notifier

class ShieldApp : Application() {
    val repo: Repo by lazy { Repo(this) }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannel(this)
        repo
    }
}

val Context.repo: Repo get() = (applicationContext as ShieldApp).repo
