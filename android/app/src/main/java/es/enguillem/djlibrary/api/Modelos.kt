package es.enguillem.djlibrary.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginIn(val username: String, val password: String)

@Serializable
data class RefreshIn(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokenPair(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
data class Pista(
    val id: Int,
    val title: String,
    @SerialName("artist_text") val artista: String? = null,
    @SerialName("duration_seconds") val duracion: Int? = null,
    @SerialName("thumbnail_url") val portada: String? = null,
    val status: String = "ready",
)

@Serializable
data class Pagina(val items: List<Pista> = emptyList())

/** Un tema de los tops del dia ("Lo que suena" en la web). */
@Serializable
data class TemaTop(
    val title: String,
    val artist: String,
    @SerialName("image_url") val imagen: String? = null,
    @SerialName("library_track_id") val enBiblioteca: Int? = null,
)

@Serializable
data class Tops(val items: List<TemaTop> = emptyList())

@Serializable
data class PlaylistResumen(
    val id: Int,
    val name: String,
    @SerialName("track_count") val canciones: Int = 0,
    @SerialName("owner_username") val dueno: String? = null,
    @SerialName("is_owner") val esMia: Boolean = true,
)

@Serializable
data class Playlist(
    val id: Int,
    val name: String,
    val tracks: List<Pista> = emptyList(),
)

/** Lo que guarda el servidor de donde se quedo el reproductor (la web y la
 *  app comparten el mismo). */
@Serializable
data class EstadoGuardado(
    val tracks: List<Pista>,
    val orden: List<Int>,
    val puesto: Int? = null,
    val posicion: Double = 0.0,
    val origen: String? = null,
    val aleatorio: Boolean = false,
)

@Serializable
data class EstadoParaGuardar(
    @SerialName("track_ids") val trackIds: List<Int>,
    val orden: List<Int>,
    val puesto: Int?,
    val posicion: Double,
    val origen: String?,
    val aleatorio: Boolean,
)

@Serializable
data class ErrorApi(val detail: kotlinx.serialization.json.JsonElement? = null)
