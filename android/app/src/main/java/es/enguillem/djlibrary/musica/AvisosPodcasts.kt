package es.enguillem.djlibrary.musica

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.R
import es.enguillem.djlibrary.api.Episodio
import es.enguillem.djlibrary.ui.MainActivity
import java.util.concurrent.TimeUnit

/** El aviso de episodios nuevos. Cada media hora, aunque la app este cerrada,
 *  pregunta al servidor que ha salido en los canales que se siguen y pone una
 *  notificacion por cada episodio, una sola vez. */
class AvisosPodcasts(contexto: Context, parametros: WorkerParameters) : CoroutineWorker(contexto, parametros) {

    override suspend fun doWork(): Result {
        val app = applicationContext as DjLibraryApp
        if (!app.sesion.conectada.value) return Result.success()
        val novedades = try {
            app.api.novedades().episodes
        } catch (e: Exception) {
            // Sin red o el servidor caido: a la proxima
            return Result.success()
        }
        val memoria = applicationContext.getSharedPreferences("podcasts", Context.MODE_PRIVATE)
        val avisados = memoria.getStringSet("avisados", emptySet()).orEmpty()
        val (pendientes, recordar) = porAvisar(novedades, avisados)
        pendientes.forEach { avisar(it) }
        memoria.edit().putStringSet("avisados", recordar).apply()
        return Result.success()
    }

    private fun avisar(e: Episodio) {
        val contexto = applicationContext
        if (ContextCompat.checkSelfPermission(contexto, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val gestor = contexto.getSystemService(NotificationManager::class.java)
        gestor.createNotificationChannel(
            NotificationChannel(CANAL, contexto.getString(R.string.canal_podcasts), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val abrir = PendingIntent.getActivity(
            contexto,
            0,
            Intent(contexto, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val aviso = NotificationCompat.Builder(contexto, CANAL)
            .setSmallIcon(R.drawable.ic_musica)
            .setContentTitle("Nuevo episodio de ${e.canal}")
            .setContentText(e.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(e.title))
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build()
        // Un numero por episodio: asi no se pisan unos a otros
        gestor.notify(BASE + e.id, aviso)
    }

    companion object {
        private const val CANAL = "podcasts"
        private const val TRABAJO = "avisos-podcasts"
        private const val BASE = 10_000

        /** De las novedades, las que aun no se han avisado, y lo que hay que
         *  recordar para la proxima: solo las que siguen siendo novedad, para
         *  que la lista no crezca sin fin. */
        fun porAvisar(novedades: List<Episodio>, avisados: Set<String>): Pair<List<Episodio>, Set<String>> =
            novedades.filter { it.id.toString() !in avisados } to novedades.map { it.id.toString() }.toSet()

        /** Deja programada la ronda. Llamarlo varias veces no la duplica. */
        fun programar(contexto: Context) {
            val ronda = PeriodicWorkRequestBuilder<AvisosPodcasts>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(contexto).enqueueUniquePeriodicWork(TRABAJO, ExistingPeriodicWorkPolicy.KEEP, ronda)
        }
    }
}
