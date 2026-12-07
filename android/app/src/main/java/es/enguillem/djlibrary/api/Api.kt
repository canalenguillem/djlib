package es.enguillem.djlibrary.api

import es.enguillem.djlibrary.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

private fun aBase64(bytes: ByteArray): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

/** El reto que se manda al navegador: el SHA-256 del secreto, en base64 de URL. */
fun retoDe(secreto: String): String =
    aBase64(MessageDigest.getInstance("SHA-256").digest(secreto.toByteArray(Charsets.US_ASCII)))

class ApiError(mensaje: String, val codigo: Int = 0) : Exception(mensaje)

/** La API de DJ Library, la misma que usa la web. El cliente HTTP pone el
 *  token en cada peticion y, si caduca, lo renueva y repite la peticion: lo
 *  usan tambien el reproductor para bajar el audio. */
class Api(private val sesion: Sesion) {
    private val base = BuildConfig.API_BASE
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val tipoJson = "application/json".toMediaType()

    // Sin token: para entrar y para renovar
    private val simple = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    val cliente: OkHttpClient = simple.newBuilder()
        .addInterceptor { cadena ->
            val peticion = cadena.request()
            val token = sesion.acceso
            cadena.proceed(
                if (token != null && peticion.url.toString().startsWith(base)) {
                    peticion.newBuilder().header("Authorization", "Bearer $token").build()
                } else {
                    peticion
                },
            )
        }
        .authenticator { _, respuesta ->
            // 401: el token ha caducado. Se renueva una vez; si vuelve a fallar,
            // la sesion se ha cerrado
            if (respuesta.priorResponse != null) return@authenticator null
            val usado = respuesta.request.header("Authorization") ?: return@authenticator null
            val nuevo = renovar(usado) ?: return@authenticator null
            respuesta.request.newBuilder().header("Authorization", "Bearer $nuevo").build()
        }
        .build()

    @Synchronized
    private fun renovar(usado: String): String? {
        // Si otra peticion ya lo ha renovado mientras tanto, vale ese
        sesion.acceso?.let { if ("Bearer $it" != usado) return it }
        val refresh = sesion.renovacion ?: return null
        val cuerpo = json.encodeToString(RefreshIn.serializer(), RefreshIn(refresh)).toRequestBody(tipoJson)
        return try {
            simple.newCall(Request.Builder().url("$base/auth/refresh").post(cuerpo).build()).execute().use { r ->
                if (!r.isSuccessful) {
                    // Solo el 401 dice que la sesion ya no vale; otro fallo es pasajero
                    if (r.code == 401) sesion.cerrar()
                    return null
                }
                val par = json.decodeFromString(TokenPair.serializer(), r.body!!.string())
                sesion.guardar(par)
                par.accessToken
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Un 401 que no se ha podido arreglar renovando. La sesion solo se da por
     *  cerrada si el servidor ha rechazado la renovacion: si no se ha podido
     *  renovar por la red, se sigue dentro y se reintenta en la siguiente. */
    private fun sinSesion(): ApiError =
        if (sesion.conectada.value) {
            ApiError("No se ha podido renovar la sesión. Comprueba la conexión.", 401)
        } else {
            ApiError("La sesión ha caducado. Vuelve a entrar.", 401)
        }

    private fun mensaje(r: Response): String {
        val texto = r.body?.string().orEmpty()
        val detalle = runCatching { json.decodeFromString(ErrorApi.serializer(), texto).detail }.getOrNull()
        return (detalle as? JsonPrimitive)?.content ?: "El servidor ha respondido ${r.code}."
    }

    suspend fun entrar(usuario: String, clave: String) = withContext(Dispatchers.IO) {
        val cuerpo = json.encodeToString(LoginIn.serializer(), LoginIn(usuario, clave)).toRequestBody(tipoJson)
        simple.newCall(Request.Builder().url("$base/auth/login").post(cuerpo).build()).execute().use { r ->
            if (r.code == 401) throw ApiError("Usuario o contraseña incorrectos.")
            if (!r.isSuccessful) throw ApiError(mensaje(r))
            sesion.guardar(json.decodeFromString(TokenPair.serializer(), r.body!!.string()), usuario)
        }
    }

    /** Primer paso de entrar con Google: la direccion que hay que abrir en el
     *  navegador. Lleva el hash de un secreto recien creado; el secreto se
     *  queda aqui y hara falta para canjear el codigo que vuelva. */
    fun urlEntrarConGoogle(): String {
        val secreto = aBase64(ByteArray(32).also { SecureRandom().nextBytes(it) })
        sesion.secretoGoogle = secreto
        return "${base.removeSuffix("/api")}/entrar-app?reto=${retoDe(secreto)}"
    }

    /** Segundo paso: el navegador ha vuelto a la app con el codigo. */
    suspend fun entrarConCodigo(codigo: String) = withContext(Dispatchers.IO) {
        val secreto = sesion.secretoGoogle ?: throw ApiError("Vuelve a pulsar Entrar con Google.")
        val cuerpo = json.encodeToString(EntradaAppIn.serializer(), EntradaAppIn(codigo, secreto)).toRequestBody(tipoJson)
        simple.newCall(Request.Builder().url("$base/auth/app").post(cuerpo).build()).execute().use { r ->
            if (!r.isSuccessful) throw ApiError(mensaje(r), r.code)
            sesion.secretoGoogle = null
            sesion.guardar(json.decodeFromString(TokenPair.serializer(), r.body!!.string()))
        }
    }

    private suspend fun leer(ruta: String): String = withContext(Dispatchers.IO) {
        cliente.newCall(Request.Builder().url("$base$ruta").build()).execute().use { r ->
            if (r.code == 401) throw sinSesion()
            if (!r.isSuccessful) throw ApiError(mensaje(r), r.code)
            r.body!!.string()
        }
    }

    /** POST/PUT con cuerpo JSON; devuelve la respuesta en texto. */
    private suspend fun enviar(ruta: String, cuerpoJson: String, metodo: String = "POST"): String = withContext(Dispatchers.IO) {
        val peticion = Request.Builder().url("$base$ruta").method(metodo, cuerpoJson.toRequestBody(tipoJson)).build()
        cliente.newCall(peticion).execute().use { r ->
            if (r.code == 401) throw sinSesion()
            if (!r.isSuccessful) throw ApiError(mensaje(r), r.code)
            r.body?.string().orEmpty()
        }
    }

    /** Candidatos de YouTube para un titulo y/o artista (tarda unos segundos). */
    suspend fun buscarEnYoutube(titulo: String, artista: String, version: String?): Resultados {
        val cuerpo = BusquedaIn(titulo.trim().ifEmpty { null }, artista.trim().ifEmpty { null }, version)
        return json.decodeFromString(Resultados.serializer(), enviar("/tracks/search/preview", json.encodeToString(BusquedaIn.serializer(), cuerpo)))
    }

    /** Encarga la descarga al servidor. Vuelve enseguida, con la cancion pendiente. */
    suspend fun descargar(url: String, playlistId: Int?): Pista =
        json.decodeFromString(Pista.serializer(), enviar("/tracks/from-url", json.encodeToString(DescargaIn.serializer(), DescargaIn(url, playlistId))))

    suspend fun pista(id: Int): Pista = json.decodeFromString(Pista.serializer(), leer("/tracks/$id"))

    suspend fun crearPlaylist(nombre: String): Playlist =
        json.decodeFromString(Playlist.serializer(), enviar("/crates", json.encodeToString(NuevaPlaylistIn.serializer(), NuevaPlaylistIn(nombre.trim()))))

    /** Mete una cancion ya descargada en una playlist; si ya estaba, nada. */
    suspend fun anadirAPlaylist(playlistId: Int, trackId: Int) {
        try {
            enviar("/crates/$playlistId/tracks", json.encodeToString(AnadirIn.serializer(), AnadirIn(trackId)))
        } catch (e: ApiError) {
            if (e.codigo != 409) throw e
        }
    }

    suspend fun playlists(): List<PlaylistResumen> =
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(PlaylistResumen.serializer()), leer("/crates"))

    suspend fun playlist(id: Int): Playlist = json.decodeFromString(Playlist.serializer(), leer("/crates/$id"))

    /** Lo ultimo que se ha descargado. */
    suspend fun recientes(cuantas: Int = 50): List<Pista> =
        json.decodeFromString(Pagina.serializer(), leer("/tracks?status=ready&sort=recent&limit=$cuantas")).items

    /** Los tops del dia cruzados, como "Lo que suena" en la web. */
    suspend fun tops(fuentes: List<String>, cuantas: Int = 100): List<TemaTop> {
        val q = fuentes.joinToString("&") { "source=" + java.net.URLEncoder.encode(it, "UTF-8") }
        return json.decodeFromString(Tops.serializer(), leer("/charts/combined?$q&limit=$cuantas")).items
    }

    /** Canciones de la biblioteca que coinciden con el texto (titulo o artista). */
    suspend fun buscar(texto: String, cuantas: Int = 50): List<Pista> {
        val q = java.net.URLEncoder.encode(texto, "UTF-8")
        val pagina = json.decodeFromString(Pagina.serializer(), leer("/tracks?search=$q&status=ready&sort=title&limit=$cuantas"))
        return pagina.items
    }

    /** Donde se quedo el reproductor (en la web o en la app); null si nada. */
    suspend fun estado(): EstadoGuardado? {
        val texto = leer("/me/player")
        return if (texto.trim() == "null") null else json.decodeFromString(EstadoGuardado.serializer(), texto)
    }

    suspend fun guardarEstado(estado: EstadoParaGuardar) = withContext(Dispatchers.IO) {
        val cuerpo = json.encodeToString(EstadoParaGuardar.serializer(), estado).toRequestBody(tipoJson)
        cliente.newCall(Request.Builder().url("$base/me/player").put(cuerpo).build()).execute().close()
    }

    suspend fun salir() = withContext(Dispatchers.IO) {
        sesion.renovacion?.let { refresh ->
            val cuerpo = json.encodeToString(RefreshIn.serializer(), RefreshIn(refresh)).toRequestBody(tipoJson)
            runCatching { simple.newCall(Request.Builder().url("$base/auth/logout").post(cuerpo).build()).execute().close() }
        }
        sesion.cerrar()
    }

    // --- Podcasts ---------------------------------------------------------

    suspend fun canales(): List<Canal> =
        json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(Canal.serializer()), leer("/podcasts/channels"))

    /** Da de alta un canal de YouTube; el servidor baja los mas nuevos. */
    suspend fun anadirCanal(url: String): Canal =
        json.decodeFromString(Canal.serializer(), enviar("/podcasts/channels", json.encodeToString(CanalIn.serializer(), CanalIn(url.trim()))))

    suspend fun canal(id: Int): Canal = json.decodeFromString(Canal.serializer(), leer("/podcasts/channels/$id"))

    suspend fun borrarCanal(id: Int) {
        enviar("/podcasts/channels/$id", "{}", "DELETE")
    }

    suspend fun bajarSolos(id: Int, valor: Boolean): Canal =
        json.decodeFromString(Canal.serializer(), enviar("/podcasts/channels/$id", json.encodeToString(BajarSolosIn.serializer(), BajarSolosIn(valor)), "PATCH"))

    /** Lista episodios mas viejos, sin bajarlos. */
    suspend fun masEpisodios(id: Int): MasEpisodios =
        json.decodeFromString(MasEpisodios.serializer(), enviar("/podcasts/channels/$id/more", "{}"))

    /** Mira ahora si el canal ha publicado algo. */
    suspend fun mirarNuevos(id: Int): Canal =
        json.decodeFromString(Canal.serializer(), enviar("/podcasts/channels/$id/refresh", "{}"))

    suspend fun episodio(id: Int): Episodio = json.decodeFromString(Episodio.serializer(), leer("/podcasts/episodes/$id"))

    suspend fun bajarEpisodio(id: Int): Episodio =
        json.decodeFromString(Episodio.serializer(), enviar("/podcasts/episodes/$id/download", "{}"))

    suspend fun quitarEpisodio(id: Int): Episodio =
        json.decodeFromString(Episodio.serializer(), enviar("/podcasts/episodes/$id/download", "{}", "DELETE"))

    suspend fun marcarEscuchado(id: Int, escuchado: Boolean): Episodio =
        json.decodeFromString(Episodio.serializer(), enviar("/podcasts/episodes/$id", json.encodeToString(EscuchadoIn.serializer(), EscuchadoIn(escuchado)), "PATCH"))

    /** Por donde va un episodio, en segundos. */
    suspend fun guardarProgreso(id: Int, posicion: Double, duracion: Double?) {
        enviar("/podcasts/episodes/$id/progress", json.encodeToString(ProgresoIn.serializer(), ProgresoIn(posicion, duracion)), "PUT")
    }

    /** Los episodios que han salido y aun no se han visto. */
    suspend fun novedades(): Novedades = json.decodeFromString(Novedades.serializer(), leer("/podcasts/news"))

    suspend fun novedadesVistas(canalId: Int) {
        enviar("/podcasts/news/seen?channel_id=$canalId", "{}")
    }

    fun urlPodcast(episodioId: Int) = "$base/podcasts/episodes/$episodioId/audio"

    /** El audio original, tal cual se descargo: el reproductor pide trozos
     *  (Range), asi que se puede saltar sin bajarlo entero. */
    fun urlAudio(trackId: Int) = "$base/tracks/$trackId/file"
}
