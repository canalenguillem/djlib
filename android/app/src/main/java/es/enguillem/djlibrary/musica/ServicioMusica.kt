package es.enguillem.djlibrary.musica

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.R
import es.enguillem.djlibrary.api.Episodio
import es.enguillem.djlibrary.api.EstadoGuardado
import es.enguillem.djlibrary.api.EstadoParaGuardar
import es.enguillem.djlibrary.api.Pista
import es.enguillem.djlibrary.api.Playlist
import es.enguillem.djlibrary.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

/** El reproductor de la app. Suena aqui y no en la pantalla, asi que sigue con
 *  la app cerrada, y es lo que ven Android Auto, la pantalla de bloqueo, la
 *  notificacion y los botones del volante o de los auriculares.
 *
 *  Para Android Auto ofrece un catalogo: "Sonando" (la cola) y "Playlists"
 *  (las del usuario y las que le comparten), y dentro de cada playlist sus
 *  canciones. Al elegir una, suena la playlist entera desde ella.
 *
 *  La cola es la misma que la de la web: se recupera del servidor al empezar
 *  y se guarda mientras suena, asi se sigue donde se dejo en cualquier sitio.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ServicioMusica : MediaLibraryService() {

    private lateinit var player: ExoPlayer
    private lateinit var sesionMedia: MediaLibrarySession
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as DjLibraryApp
    private val api get() = app.api

    // De donde sale lo que suena ("Que cabron", "Cola"...), para guardarlo
    private var origen: String? = null
    private val playlists = mutableMapOf<Int, Playlist>()

    private lateinit var aleatorio: Aleatorio
    private val comandoAleatorio = SessionCommand(ACCION_ALEATORIO, Bundle.EMPTY)

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            // El audio se pide con el token, por el mismo cliente que la API
            // Lo descargado se lee del movil; el resto, de la red con el token
            .setMediaSourceFactory(DefaultMediaSourceFactory(app.descargas.fuente))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                // Se calla si entra una llamada o el navegador del coche habla
                true,
            )
            // Al quitar los auriculares o desconectar el Bluetooth, pausa
            .setHandleAudioBecomingNoisy(true)
            // Para los podcasts: los botones de saltar del coche y del reloj
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(30_000)
            .build()

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // La velocidad es cosa de los podcasts: la musica, a la suya
                if (mediaItem != null && podcastId(mediaItem.mediaId) == null && player.playbackParameters.speed != 1f) {
                    player.setPlaybackSpeed(1f)
                }
                guardar()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) guardar()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                // Un podcast que llega al final queda como escuchado
                if (playbackState == Player.STATE_ENDED) guardar()
            }

        })
        aleatorio = Aleatorio(player) {
            if (::sesionMedia.isInitialized) sesionMedia.setCustomLayout(ImmutableList.of(botonAleatorio()))
            guardar()
        }

        val abrirApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        sesionMedia = MediaLibrarySession.Builder(this, player, Catalogo())
            .setSessionActivity(abrirApp)
            .build()

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().also { it.setSmallIcon(R.drawable.ic_musica) },
        )

        // Por donde va, cada 15 segundos mientras suena
        scope.launch {
            while (isActive) {
                delay(15_000)
                if (player.isPlaying) guardar()
            }
        }
        scope.launch { restaurar() }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = sesionMedia

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Si no suena nada al cerrar la app, el servicio tampoco tiene que seguir
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        guardar()
        scope.cancel()
        sesionMedia.release()
        player.release()
        super.onDestroy()
    }

    // --- Aleatorio -----------------------------------------------------------

    private fun botonAleatorio(): CommandButton = CommandButton.Builder()
        .setDisplayName(if (player.shuffleModeEnabled) "Quitar aleatorio" else "Aleatorio")
        .setIconResId(if (player.shuffleModeEnabled) R.drawable.ic_aleatorio_activo else R.drawable.ic_aleatorio)
        .setSessionCommand(comandoAleatorio)
        .build()

    // --- Cola compartida con la web -----------------------------------------

    private fun hayPodcast(): Boolean =
        (0 until player.mediaItemCount).any { podcastId(player.getMediaItemAt(it).mediaId) != null }

    /** Por donde va el episodio que suena. Lo guarda el servidor, asi que se
     *  sigue en el mismo punto desde la web. */
    private fun guardarPodcast() {
        val id = player.currentMediaItem?.mediaId?.let { podcastId(it) } ?: return
        val estado = player.playbackState
        // Mientras carga, la posicion aun no es de fiar
        if (estado != Player.STATE_READY && estado != Player.STATE_ENDED) return
        val dura = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        val posicion = if (estado == Player.STATE_ENDED && dura != null) dura else player.currentPosition.coerceAtLeast(0)
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { api.guardarProgreso(id, posicion / 1000.0, dura?.let { it / 1000.0 }) }
        }
    }

    private fun guardar() {
        if (!app.sesion.conectada.value || player.mediaItemCount == 0) return
        // Un podcast no es la cola de musica: esa se queda como estaba
        if (hayPodcast()) {
            guardarPodcast()
            return
        }
        val ids = (0 until player.mediaItemCount).mapNotNull { trackId(player.getMediaItemAt(it).mediaId) }
        if (ids.size != player.mediaItemCount) return
        val orden = aleatorio.ordenQueSuena()
        if (orden.size != ids.size) return
        val estado = EstadoParaGuardar(
            trackIds = ids,
            orden = orden,
            puesto = orden.indexOf(player.currentMediaItemIndex).takeIf { it >= 0 },
            posicion = player.currentPosition.coerceAtLeast(0) / 1000.0,
            origen = origen,
            aleatorio = player.shuffleModeEnabled,
        )
        // Fuera del scope del servicio: al cerrarse tambien tiene que llegar
        CoroutineScope(Dispatchers.IO).launch { runCatching { api.guardarEstado(estado) } }
        // Y una copia en el movil, para seguir sin conexion
        val copia = EstadoGuardado(
            tracks = (0 until player.mediaItemCount).map { i ->
                val m = player.getMediaItemAt(i)
                Pista(
                    id = ids[i],
                    title = m.mediaMetadata.title?.toString() ?: "",
                    artista = m.mediaMetadata.artist?.toString(),
                    portada = Portadas.original(m.mediaMetadata.artworkUri),
                )
            },
            orden = orden,
            puesto = estado.puesto,
            posicion = estado.posicion,
            origen = origen,
            aleatorio = estado.aleatorio,
        )
        getSharedPreferences("cola", MODE_PRIVATE).edit()
            .putString("estado", jsonLocal.encodeToString(EstadoGuardado.serializer(), copia)).apply()
    }

    private val jsonLocal = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private fun colaLocal(): EstadoGuardado? =
        getSharedPreferences("cola", MODE_PRIVATE).getString("estado", null)?.let {
            runCatching { jsonLocal.decodeFromString(EstadoGuardado.serializer(), it) }.getOrNull()
        }

    /** La cola guardada (en la web o aqui), lista para darle a play. */
    private suspend fun colaGuardada(): MediaSession.MediaItemsWithStartPosition? {
        if (!app.sesion.conectada.value) return null
        // Sin conexion, la copia que se guardo en el movil
        val estado = runCatching { api.estado() }.getOrNull() ?: colaLocal() ?: return null
        val lista = estado.tracks
        if (lista.isEmpty() || estado.orden.size != lista.size) return null
        origen = estado.origen
        // La lista en su orden original; si estaba barajada, el orden
        // aleatorio se pone en cuanto entre (onTimelineChanged)
        aleatorio.ordenPendiente = if (estado.aleatorio) estado.orden else null
        val sonaba = estado.puesto?.let { estado.orden.getOrNull(it) } ?: estado.orden.first()
        return MediaSession.MediaItemsWithStartPosition(
            lista.map { item(it, "t:${it.id}") },
            sonaba.coerceIn(0, lista.size - 1),
            (estado.posicion * 1000).toLong(),
        )
    }

    private suspend fun restaurar() {
        if (player.mediaItemCount > 0) return
        val guardada = colaGuardada() ?: return
        if (player.mediaItemCount > 0) return
        player.setMediaItems(guardada.mediaItems, guardada.startIndex, guardada.startPositionMs)
        player.prepare()
    }

    // --- Catalogo para Android Auto ---------------------------------------------

    private fun item(pista: Pista, mediaId: String): MediaItem = MediaItem.Builder()
        .setMediaId(mediaId)
        .setUri(api.urlAudio(pista.id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(pista.title)
                .setArtist(pista.artista)
                // Para el coche, la copia local: no carga imagenes de internet
                .setArtworkUri(Portadas.uri(pista.portada) ?: pista.portada?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build(),
        )
        .build()

    private fun itemPodcast(e: Episodio, subtitulo: String? = null): MediaItem = MediaItem.Builder()
        .setMediaId("pod:${e.id}")
        .setUri(api.urlPodcast(e.id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(e.title)
                .setArtist(subtitulo ?: e.canal)
                .setArtworkUri(Portadas.uri(e.portada) ?: e.portada?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                .build(),
        )
        .build()

    /** Donde empezar un episodio: donde se dejo, o desde el principio si ya
     *  se habia oido o quedaba menos de un minuto. */
    private fun dondeSeguir(e: Episodio): Long {
        val casiAlFinal = e.duracion != null && e.posicion > e.duracion - 60
        return if (e.listened || casiAlFinal) 0L else (e.posicion * 1000).toLong()
    }

    private fun resumenEpisodio(e: Episodio): String = when {
        e.listened -> "Escuchado"
        e.posicion > 5 && e.duracion != null -> "Quedan ${((e.duracion - e.posicion) / 60).toInt().coerceAtLeast(1)} min"
        e.duracion != null -> "${e.duracion / 60} min"
        else -> e.canal
    }

    /** Lo que llega de la pantalla o del coche: se le pone la direccion del
     *  audio y, para el coche, la caratula local en vez de la de internet. */
    private fun completar(m: MediaItem): MediaItem? {
        val portada = Portadas.uri(m.mediaMetadata.artworkUri?.toString())
        val datos = if (portada != null) m.mediaMetadata.buildUpon().setArtworkUri(portada).build() else m.mediaMetadata
        podcastId(m.mediaId)?.let { return m.buildUpon().setUri(api.urlPodcast(it)).setMediaMetadata(datos).build() }
        val id = trackId(m.mediaId) ?: return null
        return m.buildUpon().setUri(api.urlAudio(id)).setMediaMetadata(datos).build()
    }

    private fun carpeta(id: String, titulo: String, subtitulo: String? = null): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(titulo)
                .setSubtitle(subtitulo)
                .setIsPlayable(false)
                .setIsBrowsable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                .build(),
        )
        .build()

    private fun aviso(texto: String): MediaItem = MediaItem.Builder()
        .setMediaId("aviso")
        .setMediaMetadata(MediaMetadata.Builder().setTitle(texto).setIsPlayable(false).setIsBrowsable(false).build())
        .build()

    /** La primera fila de una lista en el coche: la pone a sonar entera en
     *  aleatorio, como el boton de Spotify. */
    private fun filaAleatorio(que: String, cuantas: Int): MediaItem = MediaItem.Builder()
        .setMediaId("ale:$que")
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("Reproducir en aleatorio")
                .setArtist("$cuantas canciones")
                .setArtworkUri("android.resource://$packageName/${R.drawable.ic_aleatorio}".toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                .build(),
        )
        .build()

    private fun conAleatorio(que: String, items: List<MediaItem>): List<MediaItem> =
        if (items.size > 1) listOf(filaAleatorio(que, items.size)) + items else items

    /** Las canciones de la playlist que pueden sonar ahora: sin conexion,
     *  solo las descargadas. */
    private fun sonables(lista: Playlist): List<Pista> {
        val sinRed = !hayRed()
        val enMovil = app.descargas.estado.value.completas
        return lista.tracks.filter { it.status == "ready" && (!sinRed || it.id in enMovil) }
    }

    /** La playlist del servidor; sin conexion, la ficha descargada. Si esta
     *  descargada y tiene canciones nuevas, se bajan. */
    private suspend fun playlist(id: Int): Playlist {
        playlists[id]?.let { return it }
        val p = try {
            api.playlist(id).also { app.descargas.sincronizar(it) }
        } catch (e: Exception) {
            app.descargas.guardada(id) ?: throw e
        }
        playlists[id] = p
        return p
    }

    private val busquedas = mutableMapOf<String, List<MediaItem>>()
    // Recientes y los tops tal como se vieron en el coche: nombre y canciones
    private val listas = mutableMapOf<String, Pair<String, List<Pista>>>()

    private fun hayRed(): Boolean {
        val red = getSystemService(android.net.ConnectivityManager::class.java)
        val capacidades = red.getNetworkCapabilities(red.activeNetwork) ?: return false
        return capacidades.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun normal(texto: String) =
        java.text.Normalizer.normalize(texto, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().trim()

    /** Lo que se busca con la lupa: primero las playlists cuyo nombre lo
     *  contiene, despues las canciones. */
    private suspend fun buscarCatalogo(texto: String): List<MediaItem> {
        val q = normal(texto)
        val listas = api.playlists().filter { normal(it.name).contains(q) }.map { carpeta("crate:${it.id}", it.name) }
        val pistas = api.buscar(texto).map { item(it, "t:${it.id}") }
        return listas + pistas
    }

    /** Lo que se pide por voz: una playlist si su nombre coincide; si no, las
     *  canciones de la biblioteca que coinciden. Sin texto ("pon musica"), la
     *  cola guardada. */
    private suspend fun porVoz(texto: String): Pair<String?, List<Pista>> {
        val q = normal(texto)
        if (q.isEmpty()) {
            val guardado = runCatching { api.estado() }.getOrNull()
            return guardado?.origen to (guardado?.let { e -> e.orden.mapNotNull { e.tracks.getOrNull(it) } } ?: emptyList())
        }
        val resumenes = api.playlists()
        val lista = resumenes.firstOrNull { normal(it.name) == q } ?: resumenes.firstOrNull { normal(it.name).contains(q) }
        if (lista != null) {
            val p = playlist(lista.id)
            return p.name to p.tracks.filter { it.status == "ready" }
        }
        return "Búsqueda: $texto" to api.buscar(texto)
    }

    private suspend fun hijos(padre: String): List<MediaItem> {
        if (!app.sesion.conectada.value) return listOf(aviso("Abre DJ Library en el móvil e inicia sesión"))
        return when {
            padre == RAIZ -> listOf(
                carpeta(COLA, "Sonando"),
                carpeta(PLAYLISTS, "Playlists"),
                carpeta(RECIENTES, "Recientes"),
                carpeta(LO_QUE_SUENA, "Lo que suena"),
                carpeta(PODCASTS, "Podcasts"),
            )
            padre == PODCASTS -> try {
                api.canales().map { c ->
                    carpeta("canal:${c.id}", c.title, if (c.sinEscuchar > 0) "${c.sinEscuchar} sin escuchar" else "Al día")
                }.ifEmpty { listOf(aviso("Todavía no sigues ningún canal: añádelo en la app")) }
            } catch (e: Exception) {
                listOf(aviso("Sin conexión"))
            }
            padre.startsWith("canal:") -> try {
                // Solo los que ya estan bajados en el servidor: los demas no sonarian
                api.canal(padre.removePrefix("canal:").toInt()).episodes
                    .filter { it.status == "ready" }
                    .map { itemPodcast(it, resumenEpisodio(it)) }
                    .ifEmpty { listOf(aviso("No hay episodios descargados")) }
            } catch (e: Exception) {
                listOf(aviso("Sin conexión"))
            }
            padre == RECIENTES -> try {
                val pistas = api.recientes()
                listas["recientes"] = "Recientes" to pistas
                conAleatorio("l:recientes", pistas.map { item(it, "l:recientes:${it.id}") })
                    .ifEmpty { listOf(aviso("Todavía no has descargado nada")) }
            } catch (e: Exception) {
                listOf(aviso("Sin conexión"))
            }
            padre == LO_QUE_SUENA -> SESIONES.map { carpeta("top:${it.id}", it.nombre, it.descripcion) }
            padre.startsWith("top:") -> {
                val sesion = SESIONES.first { it.id == padre.removePrefix("top:") }
                try {
                    // Solo se pueden poner las que ya tienes en la biblioteca
                    val pistas = api.tops(sesion.fuentes)
                        .mapNotNull { t -> t.enBiblioteca?.let { Pista(it, t.title, t.artist, portada = t.imagen) } }
                        .distinctBy { it.id }
                    listas["top-${sesion.id}"] = sesion.nombre to pistas
                    conAleatorio("l:top-${sesion.id}", pistas.map { item(it, "l:top-${sesion.id}:${it.id}") })
                        .ifEmpty { listOf(aviso("No tienes ninguna todavía: descárgalas desde la web")) }
                } catch (e: Exception) {
                    listOf(aviso("Sin conexión"))
                }
            }
            padre == COLA -> (0 until player.mediaItemCount).map { i ->
                val actual = player.getMediaItemAt(i)
                actual.buildUpon().setMediaId("c:$i:${trackId(actual.mediaId)}").build()
            }.ifEmpty { listOf(aviso("No suena nada. Elige una playlist.")) }
            padre == PLAYLISTS -> {
                // Se vuelven a pedir: puede haber nuevas o con mas canciones
                playlists.clear()
                val enMovil = "· en el móvil"
                try {
                    api.playlists().map { p ->
                        val cuantas = "${p.canciones} ${if (p.canciones == 1) "canción" else "canciones"}"
                        val de = if (p.esMia) cuantas else "$cuantas · de ${p.dueno}"
                        carpeta("crate:${p.id}", p.name, if (app.descargas.estaGuardada(p.id)) "$de $enMovil" else de)
                    }.ifEmpty { listOf(aviso("Todavía no tienes playlists")) }
                } catch (e: Exception) {
                    // Sin conexion: solo las descargadas
                    app.descargas.guardadas().map { p ->
                        carpeta("crate:${p.id}", p.name, "${p.tracks.size} canciones $enMovil")
                    }.ifEmpty { listOf(aviso("Sin conexión y sin playlists descargadas")) }
                }
            }
            padre.startsWith("crate:") -> {
                val id = padre.removePrefix("crate:").toInt()
                conAleatorio("crate:$id", sonables(playlist(id)).map { item(it, "p:$id:${it.id}") })
            }
            else -> emptyList()
        }
    }

    private inner class Catalogo : MediaLibrarySession.Callback {
        /** A todos (la app, el coche, la notificacion) se les ofrece tambien
         *  el boton de aleatorio. */
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val base = super.onConnect(session, controller)
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(base.availableSessionCommands.buildUpon().add(comandoAleatorio).build())
                .setAvailablePlayerCommands(base.availablePlayerCommands)
                .setCustomLayout(ImmutableList.of(botonAleatorio()))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACCION_ALEATORIO) {
                player.shuffleModeEnabled = !player.shuffleModeEnabled
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(carpeta(RAIZ, "DJ Library"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            try {
                val todos = hijos(parentId)
                val desde = (page * pageSize).coerceAtMost(todos.size)
                val hasta = (desde + pageSize).coerceAtMost(todos.size)
                LibraryResult.ofItemList(ImmutableList.copyOf(todos.subList(desde, hasta)), params)
            } catch (e: Exception) {
                LibraryResult.ofError(SessionError.ERROR_IO)
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            when (mediaId) {
                RAIZ -> LibraryResult.ofItem(carpeta(RAIZ, "DJ Library"), null)
                COLA -> LibraryResult.ofItem(carpeta(COLA, "Sonando"), null)
                PLAYLISTS -> LibraryResult.ofItem(carpeta(PLAYLISTS, "Playlists"), null)
                else -> LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
        }

        /** Lo que llega de fuera (la pantalla, Android Auto) viene sin la
         *  direccion del audio: se le pone aqui. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.mapNotNull { completar(it) }.toMutableList(),
        )

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val unico = mediaItems.singleOrNull()?.mediaId
            val inicio = if (startPositionMs == C.TIME_UNSET) 0L else startPositionMs
            val pedido = mediaItems.singleOrNull()?.requestMetadata?.searchQuery
            when {
                // Por voz: "pon Que cabron" o "pon Bad Gyal"
                pedido != null -> {
                    val (titulo, pistas) = porVoz(pedido)
                    origen = titulo
                    MediaSession.MediaItemsWithStartPosition(pistas.map { item(it, "t:${it.id}") }, 0, 0)
                }
                // Un episodio de un podcast: suena solo, desde donde se dejo. Se
                // pregunta al servidor, que sabe si se siguio oyendo en la web
                unico != null && podcastId(unico) != null -> {
                    val episodio = runCatching { api.episodio(podcastId(unico)!!) }.getOrNull()
                    if (episodio != null) {
                        MediaSession.MediaItemsWithStartPosition(listOf(itemPodcast(episodio)), 0, dondeSeguir(episodio))
                    } else {
                        MediaSession.MediaItemsWithStartPosition(mediaItems.mapNotNull { completar(it) }, 0, inicio)
                    }
                }
                // Una cancion de una playlist en Android Auto: suena la playlist
                // entera desde ella
                unico != null && unico.startsWith("p:") -> {
                    val (crateId, trackId) = unico.removePrefix("p:").split(":").map { it.toInt() }
                    val lista = playlist(crateId)
                    origen = lista.name
                    val items = sonables(lista).map { item(it, "p:$crateId:${it.id}") }
                    val desde = items.indexOfFirst { trackId(it.mediaId) == trackId }.coerceAtLeast(0)
                    MediaSession.MediaItemsWithStartPosition(items, desde, inicio)
                }
                // "Reproducir en aleatorio": la lista entera, barajada, desde
                // una cualquiera
                unico != null && unico.startsWith("ale:") -> {
                    val que = unico.removePrefix("ale:")
                    val items = if (que.startsWith("crate:")) {
                        val crateId = que.removePrefix("crate:").toInt()
                        val lista = playlist(crateId)
                        origen = lista.name
                        sonables(lista).map { item(it, "p:$crateId:${it.id}") }
                    } else {
                        val clave = que.removePrefix("l:")
                        val (nombre, pistas) = listas[clave] ?: ("Recientes" to api.recientes())
                        origen = nombre
                        pistas.map { item(it, "l:$clave:${it.id}") }
                    }
                    if (items.isEmpty()) {
                        MediaSession.MediaItemsWithStartPosition(items, 0, 0)
                    } else {
                        val desde = items.indices.random()
                        aleatorio.ordenPendiente = listOf(desde) + items.indices.filter { it != desde }.shuffled()
                        MediaSession.MediaItemsWithStartPosition(items, desde, 0)
                    }
                }
                // Una de Recientes o de un top: suena esa lista desde ella
                unico != null && unico.startsWith("l:") -> {
                    val clave = unico.split(":")[1]
                    val elegida = trackId(unico)
                    val (nombre, pistas) = listas[clave] ?: ("Recientes" to api.recientes())
                    origen = nombre
                    val items = pistas.map { item(it, "l:$clave:${it.id}") }
                    val desde = items.indexOfFirst { trackId(it.mediaId) == elegida }.coerceAtLeast(0)
                    MediaSession.MediaItemsWithStartPosition(items, desde, inicio)
                }
                // Una de "Sonando": se salta a ella sin tocar la cola
                unico != null && unico.startsWith("c:") -> {
                    val puesto = unico.split(":")[1].toInt()
                    val cola = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                    MediaSession.MediaItemsWithStartPosition(cola, puesto.coerceIn(0, cola.size - 1), inicio)
                }
                else -> {
                    origen = mediaItems.firstOrNull()?.mediaMetadata?.extras?.getString(EXTRA_ORIGEN) ?: origen
                    val items = mediaItems.mapNotNull { completar(it) }
                    // Desde la voz o el sistema el indice puede venir sin definir
                    val desde = if (startIndex == C.INDEX_UNSET) 0 else startIndex
                    MediaSession.MediaItemsWithStartPosition(items, desde.coerceIn(0, (items.size - 1).coerceAtLeast(0)), inicio)
                }
            }
        }

        /** La lupa de Android Auto: playlists y canciones que coinciden. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val encontrados = runCatching { buscarCatalogo(query) }.getOrDefault(emptyList())
            busquedas[query] = encontrados
            session.notifySearchResultChanged(browser, query, encontrados.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val todos = busquedas[query] ?: runCatching { buscarCatalogo(query) }.getOrDefault(emptyList())
            val desde = (page * pageSize).coerceAtMost(todos.size)
            val hasta = (desde + pageSize).coerceAtMost(todos.size)
            LibraryResult.ofItemList(ImmutableList.copyOf(todos.subList(desde, hasta)), params)
        }

        /** Al subir al coche (o pulsar play en los auriculares) sin que la app
         *  este abierta: sigue con la cola guardada. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            colaGuardada() ?: throw UnsupportedOperationException("No hay nada guardado")
        }
    }

    companion object {
        const val RAIZ = "raiz"
        const val COLA = "cola"
        const val PLAYLISTS = "playlists"
        const val RECIENTES = "recientes"
        const val LO_QUE_SUENA = "lo-que-suena"
        const val PODCASTS = "podcasts"

        /** Los tipos de sesion de "Lo que suena", los mismos que en la web
         *  (frontend/src/pages/Charts.tsx): que tops cruza cada uno. */
        data class Sesion(val id: String, val nombre: String, val descripcion: String, val fuentes: List<String>)

        val SESIONES = listOf(
            Sesion("comercial", "Comercial", "Los éxitos que canta todo el mundo", listOf("deezer:es", "deezer:world", "deezer:uk", "deezer:de")),
            Sesion("perreo", "Reggaeton y latino", "Lo que se baila en las discotecas latinas", listOf("deezer:perreo", "deezer:fuego-latino", "deezer:reggaeton-hits", "deezer:es")),
            Sesion("beach", "Beach club", "Afro, organic, melodic y deep house", listOf("beatport:89", "beatport:93", "beatport:90", "beatport:12")),
            Sesion("club", "Club de noche", "Tech house y house para la noche", listOf("beatport:top", "beatport:11", "beatport:5", "deezer:es")),
        )
        const val EXTRA_ORIGEN = "origen"
        const val ACCION_ALEATORIO = "es.enguillem.djlibrary.ALEATORIO"

        /** El id de la cancion en cualquiera de los ids del catalogo:
         *  "t:12", "p:3:12", "c:0:12". */
        fun trackId(mediaId: String): Int? = mediaId.substringAfterLast(':').toIntOrNull()

        /** El id del episodio si es un podcast ("pod:7"); si no, null. */
        fun podcastId(mediaId: String): Int? =
            if (mediaId.startsWith("pod:")) mediaId.removePrefix("pod:").toIntOrNull() else null

        fun extrasOrigen(origen: String) = Bundle().apply { putString(EXTRA_ORIGEN, origen) }
    }
}
