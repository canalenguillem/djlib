package es.enguillem.djlibrary.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginIn(val username: String, val password: String)

@Serializable
data class RefreshIn(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class EntradaAppIn(val code: String, val verifier: String)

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
    @SerialName("error_message") val error: String? = null,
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

/** Buscar en YouTube por titulo y/o artista, como en la web. */
@Serializable
data class BusquedaIn(
    val title: String? = null,
    val artist: String? = null,
    // "extended", "remix", "mashup", "edit"; null para la normal
    val version: String? = null,
)

/** Un resultado de YouTube. Si ya esta en la biblioteca trae su id. */
@Serializable
data class Candidato(
    @SerialName("video_id") val videoId: String,
    val title: String,
    val channel: String? = null,
    @SerialName("duration_seconds") val duracion: Int? = null,
    val url: String,
    @SerialName("thumbnail_url") val portada: String? = null,
    @SerialName("already_in_library") val yaEsta: Boolean = false,
    @SerialName("too_long") val muyLarga: Boolean = false,
    @SerialName("matches_version") val esLaVersion: Boolean = true,
    @SerialName("track_id") val trackId: Int? = null,
)

@Serializable
data class Resultados(val candidates: List<Candidato> = emptyList(), val notice: String? = null)

/** Bajar al servidor; con playlist, entra en ella al terminar. */
@Serializable
data class DescargaIn(val url: String, @SerialName("crate_id") val crateId: Int? = null)

@Serializable
data class NuevaPlaylistIn(val name: String)

@Serializable
data class AnadirIn(@SerialName("track_id") val trackId: Int)

/** Un video de un canal que se sigue como podcast. */
@Serializable
data class Episodio(
    val id: Int,
    @SerialName("channel_id") val canalId: Int = 0,
    @SerialName("channel_title") val canal: String = "",
    val title: String,
    @SerialName("duration_seconds") val duracion: Int? = null,
    @SerialName("thumbnail_url") val portada: String? = null,
    @SerialName("published_at") val publicado: String? = null,
    // none | pending | downloading | ready | error
    val status: String = "none",
    @SerialName("error_message") val error: String? = null,
    @SerialName("position_seconds") val posicion: Double = 0.0,
    val listened: Boolean = false,
    @SerialName("is_new") val nuevo: Boolean = false,
)

/** Un canal de YouTube seguido. En la lista viene sin episodios. */
@Serializable
data class Canal(
    val id: Int,
    val title: String,
    val url: String = "",
    @SerialName("avatar_url") val foto: String? = null,
    @SerialName("auto_download") val bajarSolos: Boolean = true,
    @SerialName("episodes_count") val cuantos: Int = 0,
    @SerialName("unheard_count") val sinEscuchar: Int = 0,
    @SerialName("new_count") val nuevos: Int = 0,
    val episodes: List<Episodio> = emptyList(),
)

@Serializable
data class CanalIn(val url: String)

@Serializable
data class MasEpisodios(val added: Int = 0, val channel: Canal)

@Serializable
data class ProgresoIn(
    @SerialName("position_seconds") val posicion: Double,
    @SerialName("duration_seconds") val duracion: Double? = null,
)

@Serializable
data class EscuchadoIn(val listened: Boolean)

@Serializable
data class BajarSolosIn(@SerialName("auto_download") val bajarSolos: Boolean)

@Serializable
data class Novedades(val count: Int = 0, val episodes: List<Episodio> = emptyList())

@Serializable
data class ErrorApi(val detail: kotlinx.serialization.json.JsonElement? = null)
