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
import java.util.concurrent.TimeUnit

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
                    if (r.code in 400..499) sesion.cerrar()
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

    private suspend fun leer(ruta: String): String = withContext(Dispatchers.IO) {
        cliente.newCall(Request.Builder().url("$base$ruta").build()).execute().use { r ->
            if (r.code == 401) {
                sesion.cerrar()
                throw ApiError("La sesión ha caducado. Vuelve a entrar.")
            }
            if (!r.isSuccessful) throw ApiError(mensaje(r), r.code)
            r.body!!.string()
        }
    }

    /** POST/PUT con cuerpo JSON; devuelve la respuesta en texto. */
    private suspend fun enviar(ruta: String, cuerpoJson: String, metodo: String = "POST"): String = withContext(Dispatchers.IO) {
        val peticion = Request.Builder().url("$base$ruta").method(metodo, cuerpoJson.toRequestBody(tipoJson)).build()
        cliente.newCall(peticion).execute().use { r ->
            if (r.code == 401) {
                sesion.cerrar()
                throw ApiError("La sesión ha caducado. Vuelve a entrar.")
            }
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

    /** El audio original, tal cual se descargo: el reproductor pide trozos
     *  (Range), asi que se puede saltar sin bajarlo entero. */
    fun urlAudio(trackId: Int) = "$base/tracks/$trackId/file"
}
