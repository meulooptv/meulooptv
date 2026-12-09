package br.com.meulooptv.core

import android.util.Log

/** Log centralizado (filtrar no logcat por "MeuLoopTV"). */
object AppLog {
    private const val TAG = "MeuLoopTV"
    fun d(msg: String) { Log.d(TAG, msg) }
    fun w(msg: String, t: Throwable? = null) { Log.w(TAG, msg, t) }
    fun e(msg: String, t: Throwable? = null) { Log.e(TAG, msg, t) }
}
