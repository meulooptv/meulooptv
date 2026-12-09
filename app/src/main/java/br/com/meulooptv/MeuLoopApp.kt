package br.com.meulooptv

import android.app.Application
import br.com.meulooptv.cloud.CloudSync

class MeuLoopApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CloudSync.init(this)
    }
}
