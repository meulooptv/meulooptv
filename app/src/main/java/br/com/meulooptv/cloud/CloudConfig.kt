package br.com.meulooptv.cloud

import br.com.meulooptv.BuildConfig

/** Endereços da nuvem, definidos em cloud.properties na compilação. */
object CloudConfig {
    val url: String = BuildConfig.SUPABASE_URL.trimEnd('/')
    val key: String = BuildConfig.SUPABASE_KEY
    val painelUrl: String = BuildConfig.PAINEL_URL

    val isConfigured: Boolean get() = url.startsWith("https://") && key.isNotBlank()
}
