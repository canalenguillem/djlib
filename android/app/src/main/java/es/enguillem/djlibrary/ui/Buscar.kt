package es.enguillem.djlibrary.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.api.ApiError
import es.enguillem.djlibrary.api.Candidato
import es.enguillem.djlibrary.api.Pista
import es.enguillem.djlibrary.api.PlaylistResumen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val VERSIONES = listOf(null to "Normal", "extended" to "Extended", "remix" to "Remix", "mashup" to "Mashup", "edit" to "DJ edit")

enum class ACola { NO, SIGUIENTE, FINAL }

/** Como sigue cada descarga pedida desde el buscador (por video de YouTube). */
data class EstadoBajada(val texto: String, val enCurso: Boolean, val error: Boolean = false, val pista: Pista? = null)

/** Lo del buscador que no se pierde al cambiar de pestaña: lo escrito, los
 *  resultados y las descargas en marcha (que siguen aunque se vaya a Playlists). */
class Buscador {
    var titulo by mutableStateOf("")
    var artista by mutableStateOf("")
    var version by mutableStateOf<String?>(null)
    var resultados by mutableStateOf<List<Candidato>?>(null)
    var aviso by mutableStateOf<String?>(null)
    val bajadas = mutableStateMapOf<String, EstadoBajada>()
    // Lo ultimo que se eligio, para no tener que repetirlo en cada cancion
    var ultimaPlaylist by mutableStateOf<Int?>(null)
    var ultimaCola by mutableStateOf(ACola.NO)

    /** Baja la cancion al servidor (si no estaba), la mete en la playlist y,
     *  cuando esta lista, en la cola. Sigue en marcha aunque se cambie de pestaña. */
    fun pedir(
        app: DjLibraryApp,
        mando: Mando,
        alcance: CoroutineScope,
        c: Candidato,
        playlistId: Int?,
        nuevaPlaylist: String?,
        cola: ACola,
    ) {
        ultimaCola = cola
        bajadas[c.videoId] = EstadoBajada("Preparando…", enCurso = true)
        alcance.launch {
            try {
                val destino = if (nuevaPlaylist != null) app.api.crearPlaylist(nuevaPlaylist).id else playlistId
                ultimaPlaylist = destino
                var pista: Pista
                val yaEsta = c.trackId
                if (yaEsta != null) {
                    if (destino != null) app.api.anadirAPlaylist(destino, yaEsta)
                    pista = app.api.pista(yaEsta)
                } else {
                    // Con la playlist en la peticion, el servidor la mete al terminar
                    pista = app.api.descargar(c.url, destino)
                    var fallos = 0
                    while (pista.status == "pending" || pista.status == "downloading") {
                        bajadas[c.videoId] = EstadoBajada(
                            if (pista.status == "pending") "En espera en el servidor…" else "Descargando en el servidor…",
                            enCurso = true,
                        )
                        delay(3000)
                        // Un corte de red no cancela nada: el servidor sigue
                        pista = try {
                            app.api.pista(pista.id).also { fallos = 0 }
                        } catch (e: Exception) {
                            if (++fallos > 20) throw e
                            pista
                        }
                    }
                    if (pista.status == "error") throw ApiError(pista.error ?: "No se ha podido descargar.")
                }
                if (cola != ACola.NO) mando.encolar(pista, siguiente = cola == ACola.SIGUIENTE)
                val donde = listOfNotNull(
                    if (destino != null) "en la playlist" else null,
                    when (cola) {
                        ACola.SIGUIENTE -> "suena a continuación"
                        ACola.FINAL -> "al final de la cola"
                        ACola.NO -> null
                    },
                )
                bajadas[c.videoId] = EstadoBajada(
                    "✓ Descargada" + if (donde.isEmpty()) "" else " · " + donde.joinToString(" · "),
                    enCurso = false,
                    pista = pista,
                )
            } catch (e: Exception) {
                bajadas[c.videoId] = EstadoBajada("✗ " + (e.message ?: "No se ha podido descargar."), enCurso = false, error = true)
            }
        }
    }
}

@Composable
fun PantallaBuscar(app: DjLibraryApp, mando: Mando, b: Buscador, alcance: CoroutineScope) {
    var buscando by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var elegido by remember { mutableStateOf<Candidato?>(null) }
    val scope = rememberCoroutineScope()
    val foco = LocalFocusManager.current

    fun buscar() {
        if (b.titulo.isBlank() && b.artista.isBlank()) return
        foco.clearFocus()
        buscando = true
        error = null
        scope.launch {
            try {
                val r = app.api.buscarEnYoutube(b.titulo, b.artista, b.version)
                b.resultados = r.candidates
                b.aviso = r.notice
            } catch (e: Exception) {
                error = e.message ?: "No se ha podido buscar."
            } finally {
                buscando = false
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp, 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    b.titulo, { b.titulo = it },
                    label = { Text("Título") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { buscar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    b.artista, { b.artista = it },
                    label = { Text("Artista o DJ") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { buscar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VERSIONES.forEach { (clave, nombre) ->
                        FilterChip(selected = b.version == clave, onClick = { b.version = clave }, label = { Text(nombre) })
                    }
                }
                Button(
                    enabled = !buscando && (b.titulo.isNotBlank() || b.artista.isNotBlank()),
                    onClick = { buscar() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (buscando) "Buscando en YouTube…" else "🔍  Buscar en YouTube") }
                error?.let { Text(it, color = Color(0xFFFFB4AE)) }
                b.aviso?.let { Text(it, color = Color(0xFFFFC56B), fontSize = 13.sp) }
            }
        }
        if (buscando) {
            item { Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() } }
        }
        val lista = b.resultados
        if (!buscando && lista != null && lista.isEmpty()) {
            item { Text("No ha salido nada. Prueba con otras palabras.", color = Apagado, modifier = Modifier.padding(16.dp)) }
        }
        if (!buscando && lista != null) {
            items(lista, key = { it.videoId }) { c ->
                FilaCandidato(c, b.bajadas[c.videoId], mando) { elegido = c }
                HorizontalDivider(color = Color(0xFF262D38))
            }
        }
    }

    elegido?.let { c ->
        DialogoDescargar(app, b, c, alCerrar = { elegido = null }) { playlistId, nueva, cola ->
            elegido = null
            b.pedir(app, mando, alcance, c, playlistId, nueva, cola)
        }
    }
}

@Composable
private fun FilaCandidato(c: Candidato, bajada: EstadoBajada?, mando: Mando, alPedir: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Portada(c.portada, 56)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(c.title, color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val datos = listOfNotNull(c.channel, c.duracion?.let { "%d:%02d".format(it / 60, it % 60) }).joinToString(" · ")
            Text(datos, color = Apagado, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val marcas = listOfNotNull(
                if (c.yaEsta) "Ya la tienes" else null,
                if (c.muyLarga) "Demasiado larga" else null,
                if (!c.esLaVersion) "Puede no ser esa versión" else null,
            )
            if (marcas.isNotEmpty()) Text(marcas.joinToString(" · "), color = Color(0xFFFFC56B), fontSize = 12.sp)
            bajada?.let {
                Text(
                    it.texto,
                    color = when {
                        it.error -> Color(0xFFFFB4AE)
                        it.enCurso -> MaterialTheme.colorScheme.primary
                        else -> Color(0xFF2EA86A)
                    },
                    fontSize = 13.sp,
                )
            }
        }
        when {
            bajada?.enCurso == true -> CircularProgressIndicator(Modifier.padding(8.dp).width(24.dp), strokeWidth = 2.dp)
            bajada?.pista != null -> MenuCola(mando, bajada.pista)
            c.muyLarga && !c.yaEsta -> {}
            else -> TextButton(onClick = alPedir) { Text(if (c.yaEsta) "Añadir" else "⬇ Bajar") }
        }
    }
}

/** Donde va la cancion: playlist (una existente, una nueva o ninguna) y cola. */
@Composable
private fun DialogoDescargar(
    app: DjLibraryApp,
    b: Buscador,
    c: Candidato,
    alCerrar: () -> Unit,
    alAceptar: (playlistId: Int?, nueva: String?, cola: ACola) -> Unit,
) {
    var playlists by remember { mutableStateOf<List<PlaylistResumen>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // -1: nueva; null: ninguna
    var playlist by remember { mutableStateOf(b.ultimaPlaylist) }
    var nombreNueva by remember { mutableStateOf("") }
    var cola by remember { mutableStateOf(b.ultimaCola) }
    val contexto = LocalContext.current
    LaunchedEffect(Unit) {
        try {
            playlists = app.api.playlists().also { lista ->
                if (playlist != null && lista.none { it.id == playlist }) playlist = null
            }
        } catch (e: Exception) {
            error = e.message
        }
    }

    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text(if (c.yaEsta) "Añadir" else "Descargar", maxLines = 1) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(c.title, color = Apagado, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.padding(4.dp))
                Text("Cola de reproducción", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                Opcion("No añadir a la cola", cola == ACola.NO) { cola = ACola.NO }
                Opcion("Reproducir a continuación", cola == ACola.SIGUIENTE) { cola = ACola.SIGUIENTE }
                Opcion("Al final de la cola", cola == ACola.FINAL) { cola = ACola.FINAL }
                if (!c.yaEsta && cola != ACola.NO) {
                    Text("Entra en la cola cuando el servidor la termine de bajar.", color = Apagado, fontSize = 12.sp)
                }
                Spacer(Modifier.padding(6.dp))
                Text("Playlist", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurface)
                var abierto by remember { mutableStateOf(false) }
                val nombre = when (playlist) {
                    null -> "Ninguna"
                    -1 -> "Nueva playlist…"
                    else -> playlists?.firstOrNull { it.id == playlist }?.name ?: "…"
                }
                Box {
                    OutlinedButton(onClick = { abierto = true }, enabled = playlists != null, modifier = Modifier.fillMaxWidth()) {
                        Text(nombre + "  ▾", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
                        DropdownMenuItem(text = { Text("Ninguna") }, onClick = { playlist = null; abierto = false })
                        DropdownMenuItem(text = { Text("➕ Nueva playlist…") }, onClick = { playlist = -1; abierto = false })
                        playlists?.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(if (p.esMia) p.name else "${p.name} (de ${p.dueno})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { playlist = p.id; abierto = false },
                            )
                        }
                    }
                }
                error?.let { Text(it, color = Color(0xFFFFB4AE), fontSize = 13.sp) }
                if (playlist == -1) {
                    OutlinedTextField(
                        nombreNueva, { nombreNueva = it },
                        label = { Text("Nombre de la playlist") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (playlist == -1 && nombreNueva.isBlank()) {
                    Toast.makeText(contexto, "Ponle nombre a la playlist", Toast.LENGTH_SHORT).show()
                } else if (playlist == null && cola == ACola.NO && c.yaEsta) {
                    Toast.makeText(contexto, "Ya la tienes: elige una playlist o la cola", Toast.LENGTH_SHORT).show()
                } else {
                    alAceptar(playlist?.takeIf { it != -1 }, nombreNueva.takeIf { playlist == -1 }, cola)
                }
            }) { Text(if (c.yaEsta) "Añadir" else "Descargar") }
        },
        dismissButton = { TextButton(onClick = alCerrar) { Text("Cancelar") } },
    )
}

@Composable
private fun Opcion(texto: String, elegida: Boolean, alElegir: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = alElegir), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = elegida, onClick = alElegir)
        Text(texto, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
