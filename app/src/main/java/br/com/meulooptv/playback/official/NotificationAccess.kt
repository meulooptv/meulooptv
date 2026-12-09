package br.com.meulooptv.playback.official

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/** Acesso a notificações: pré-requisito para controlar o YouTube oficial. */
object NotificationAccess {

    fun component(context: Context) = ComponentName(context, MediaListenerService::class.java)

    fun isEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Muitos aparelhos Android TV não exibem essa tela de configurações. */
    fun hasSettingsScreen(context: Context): Boolean =
        settingsIntent().resolveActivity(context.packageManager) != null

    /** Comando ADB alternativo (executado a partir de um computador na mesma rede). */
    fun adbCommand(context: Context): String =
        "adb shell cmd notification allow_listener ${component(context).flattenToString()}"
}
