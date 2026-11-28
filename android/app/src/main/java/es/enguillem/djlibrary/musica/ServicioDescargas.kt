package es.enguillem.djlibrary.musica

import android.app.Notification
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.R

/** Las descargas siguen aunque se cierre la app, con su notificacion. */
@androidx.annotation.OptIn(UnstableApi::class)
class ServicioDescargas : DownloadService(
    NOTIFICACION,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CANAL,
    R.string.canal_descargas,
    0,
) {
    private val ayudante by lazy { DownloadNotificationHelper(this, CANAL) }

    override fun getDownloadManager(): DownloadManager = (application as DjLibraryApp).descargas.gestor

    // Sin programador: si se corta la wifi, sigue al volver a abrir la app
    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
        ayudante.buildProgressNotification(
            this,
            R.drawable.ic_descarga,
            null,
            if (notMetRequirements != 0) "Esperando a una red wifi" else "Descargando para escuchar sin conexión",
            downloads,
            notMetRequirements,
        )

    private companion object {
        const val NOTIFICACION = 2
        const val CANAL = "descargas"
    }
}
