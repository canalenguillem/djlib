package es.enguillem.djlibrary.musica

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Requirements
import es.enguillem.djlibrary.api.Api
import es.enguillem.djlibrary.api.Playlist
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.Executors

/** Que canciones estan en el movil y cuales se estan bajando. */
data class EstadoDescargas(
    val completas: Set<Int> = emptySet(),
    val enCurso: Set<Int> = emptySet(),
    val esperandoWifi: Boolean = false,
)

/** Playlists guardadas en el movil para escucharlas sin conexion: en el
 *  coche, en el avion o donde no haya cobertura.
 *
 *  El audio lo baja el gestor de descargas de Media3 a una cache propia que
 *  no se vacia sola; el reproductor lee siempre de ella primero, asi que una
 *  cancion descargada no gasta datos aunque haya conexion. Se baja solo con
 *  wifi: un wav puede pesar 40 MB.
 *
 *  Ademas se guarda la ficha de cada playlist (nombre y canciones), para
 *  poder mostrarla sin conexion. */
@androidx.annotation.OptIn(UnstableApi::class)
class Descargas(private val context: Context, private val api: Api) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val baseDatos = StandaloneDatabaseProvider(context)
    private val cache = SimpleCache(File(context.filesDir, "descargas"), NoOpCacheEvictor(), baseDatos)
    private val red = OkHttpDataSource.Factory(api.cliente)
    private val fichas = File(context.filesDir, "playlists").apply { mkdirs() }

    val gestor: DownloadManager = DownloadManager(context, baseDatos, cache, red, Executors.newFixedThreadPool(2)).apply {
        maxParallelDownloads = 2
        requirements = Requirements(Requirements.NETWORK_UNMETERED)
    }

    /** De donde lee el reproductor: lo descargado y, si no esta, la red (sin
     *  guardar lo que suena: la cache es solo para lo que se descarga). */
    val fuente: CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(red)
        .setCacheWriteDataSinkFactory(null)

    private val _estado = MutableStateFlow(EstadoDescargas())
    val estado: StateFlow<EstadoDescargas> = _estado

    init {
        gestor.addListener(object : DownloadManager.Listener {
            override fun onInitialized(downloadManager: DownloadManager) = refrescar()
            override fun onDownloadChanged(downloadManager: DownloadManager, download: Download, finalException: Exception?) = refrescar()
            override fun onDownloadRemoved(downloadManager: DownloadManager, download: Download) = refrescar()
            override fun onRequirementsStateChanged(downloadManager: DownloadManager, requirements: Requirements, notMetRequirements: Int) = refrescar()
        })
    }

    private fun refrescar() {
        val completas = mutableSetOf<Int>()
        val enCurso = mutableSetOf<Int>()
        gestor.downloadIndex.getDownloads().use { c ->
            while (c.moveToNext()) {
                val d = c.download
                val id = ServicioMusica.trackId(d.request.id) ?: continue
                when (d.state) {
                    Download.STATE_COMPLETED -> completas += id
                    Download.STATE_QUEUED, Download.STATE_DOWNLOADING, Download.STATE_RESTARTING -> enCurso += id
                }
            }
        }
        _estado.value = EstadoDescargas(completas, enCurso, enCurso.isNotEmpty() && gestor.notMetRequirements != 0)
    }

    fun guardadas(): List<Playlist> =
        fichas.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { runCatching { json.decodeFromString(Playlist.serializer(), it.readText()) }.getOrNull() }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    fun guardada(id: Int): Playlist? =
        File(fichas, "$id.json").takeIf { it.exists() }?.let {
            runCatching { json.decodeFromString(Playlist.serializer(), it.readText()) }.getOrNull()
        }

    fun estaGuardada(id: Int) = File(fichas, "$id.json").exists()

    /** Descarga la playlist (o baja las canciones nuevas si ya lo estaba). */
    fun descargar(playlist: Playlist) {
        File(fichas, "${playlist.id}.json").writeText(json.encodeToString(Playlist.serializer(), playlist))
        for (pista in playlist.tracks.filter { it.status == "ready" }) {
            val peticion = DownloadRequest.Builder("t:${pista.id}", Uri.parse(api.urlAudio(pista.id))).build()
            DownloadService.sendAddDownload(context, ServicioDescargas::class.java, peticion, false)
        }
    }

    /** Si la playlist esta descargada y le han añadido canciones, se bajan
     *  (y se actualiza su ficha). */
    fun sincronizar(playlist: Playlist) {
        if (!estaGuardada(playlist.id)) return
        val ya = estado.value.completas + estado.value.enCurso
        val faltan = playlist.tracks.any { it.status == "ready" && it.id !in ya }
        val ficha = guardada(playlist.id)
        if (faltan || ficha != playlist) descargar(playlist)
    }

    /** Quita la playlist del movil; las canciones que esten tambien en otra
     *  descargada se quedan. */
    fun quitar(id: Int) {
        val playlist = guardada(id) ?: return
        File(fichas, "$id.json").delete()
        val enOtras = guardadas().flatMap { p -> p.tracks.map { it.id } }.toSet()
        for (pista in playlist.tracks.filter { it.id !in enOtras }) {
            DownloadService.sendRemoveDownload(context, ServicioDescargas::class.java, "t:${pista.id}", false)
        }
    }

    /** Lo que ocupa en el movil, en MB. */
    fun megas(): Long = cache.cacheSpace / (1024 * 1024)
}
