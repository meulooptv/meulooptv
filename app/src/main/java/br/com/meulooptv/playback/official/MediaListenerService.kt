package br.com.meulooptv.playback.official

import android.service.notification.NotificationListenerService

/**
 * Componente exigido pelo Android para que um app comum (sem permissão de sistema
 * MEDIA_CONTENT_CONTROL) possa listar e controlar sessões de mídia de outros apps via
 * MediaSessionManager.getActiveSessions(componente).
 *
 * O aplicativo não lê, guarda nem envia o conteúdo das notificações.
 */
class MediaListenerService : NotificationListenerService()
