package es.enguillem.djlibrary.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.api.Canal
import es.enguillem.djlibrary.api.Episodio
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Lo que recuerda la pestaña de podcasts mientras se cambia a otra: el canal
 *  abierto y cuantos episodios nuevos hay. */
class Podcasts {
    var abierto by mutableStateOf<Canal?>(null)
    var nuevos by mutableStateOf(0)
}

private val Rojo = Color(0xFFFFB4AE)
private val MESES = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")

/** "2026-11-28T10:00:00" -> "28 nov 2026". */
internal fun fechaCorta(iso: String?): String? {
    val partes = iso?.take(10)?.split("-") ?: return null
    if (partes.size != 3) return null
    val mes = MESES.getOrNull((partes[1].toIntOrNull() ?: return null) - 1) ?: return null
    return "${partes[2].toIntOrNull() ?: return null} $mes ${partes[0]}"
}

/** Lo que se dice de un episodio debajo del titulo. */
internal fun resumen(e: Episodio, posicionMs: Long? = null): String {
    val trozos = mutableListOf<String>()
    fechaCorta(e.publicado)?.let { trozos.add(it) }
    e.duracion?.let { trozos.add(reloj(it * 1000L)) }
    val posicion = posicionMs ?: (e.posicion * 1000).toLong()
    when {
        e.status == "pending" -> trozos.add("en cola")
        e.status == "downloading" -> trozos.add("⬇ descargando…")
        e.status == "error" -> trozos.add("falló la descarga")
        e.status == "none" -> trozos.add("sin descargar")
        e.listened -> trozos.add("✓ escuchado")
        posicion > 5000 -> trozos.add("vas por ${reloj(posicion)}")
    }
    return trozos.joinToString(" · ")
}

@Composable
fun PantallaPodcasts(app: DjLibraryApp, mando: Mando, estado: Podcasts) {
    val abierto = estado.abierto
    if (abierto == null) ListaCanales(app, estado) else DetalleCanal(app, mando, estado, abierto)
}

@Composable
private fun Foto(url: String?, tamano: Int) {
    val forma = Modifier.size(tamano.dp).clip(CircleShape).background(Color(0xFF161B22))
    if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = forma) else Box(forma)
}

@Composable
private fun ListaCanales(app: DjLibraryApp, estado: Podcasts) {
    var canales by remember { mutableStateOf<List<Canal>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf("") }
    var anadiendo by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        try {
            val lista = app.api.canales()
            canales = lista
            estado.nuevos = lista.sumOf { it.nuevos }
        } catch (e: Exception) {
            error = e.message ?: "No se pudieron cargar los podcasts."
        }
    }

    LazyColumn {
        item {
            Column(Modifier.padding(16.dp, 12.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Canal de YouTube") },
                    placeholder = { Text("https://www.youtube.com/@nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = !anadiendo && url.trim().length > 1,
                        onClick = {
                            anadiendo = true
                            error = null
                            scope.launch {
                                try {
                                    estado.abierto = app.api.anadirCanal(url)
                                    url = ""
                                } catch (e: Exception) {
                                    error = e.message ?: "No se pudo añadir el canal."
                                } finally {
                                    anadiendo = false
                                }
                            }
                        },
                    ) { Text(if (anadiendo) "Buscando el canal…" else "Añadir canal") }
                }
                Text(
                    "Se bajan sus 5 episodios más nuevos, solo el audio. Los demás, los que tú pidas.",
                    color = Apagado,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
                error?.let { Text(it, color = Rojo, modifier = Modifier.padding(top = 8.dp)) }
            }
            HorizontalDivider(color = Color(0xFF262D38))
        }
        val lista = canales
        if (lista != null && lista.isEmpty()) {
            item { Text("Todavía no sigues ningún canal.", color = Apagado, modifier = Modifier.padding(16.dp)) }
        }
        items(lista ?: emptyList(), key = { it.id }) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { estado.abierto = c }.padding(16.dp, 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Foto(c.foto, 48)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.title, color = MaterialTheme.colorScheme.onBackground, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (c.sinEscuchar > 0) "${c.sinEscuchar} sin escuchar" else "Al día") + " · ${c.cuantos} episodios",
                        color = Apagado,
                        fontSize = 13.sp,
                    )
                }
                if (c.nuevos > 0) {
                    Text(
                        "${c.nuevos} ${if (c.nuevos == 1) "nuevo" else "nuevos"}",
                        color = Color.White,
                        fontSize = 12.sp,
                        modifier = Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)).padding(8.dp, 2.dp),
                    )
                }
            }
            HorizontalDivider(color = Color(0xFF262D38))
        }
    }
}

@Composable
private fun DetalleCanal(app: DjLibraryApp, mando: Mando, estado: Podcasts, resumen: Canal) {
    var canal by remember(resumen.id) { mutableStateOf<Canal?>(resumen.takeIf { it.episodes.isNotEmpty() }) }
    var error by remember { mutableStateOf<String?>(null) }
    var ocupado by remember { mutableStateOf<String?>(null) }
    var noHayMas by remember(resumen.id) { mutableStateOf(false) }
    var confirmarBorrar by remember { mutableStateOf(false) }
    // Los "nuevo" se ven al entrar; despues ya cuentan como vistos
    var nuevosAlEntrar by remember(resumen.id) { mutableStateOf<Set<Int>?>(null) }
    val sonando by mando.estado.collectAsState()
    val scope = rememberCoroutineScope()
    val contexto = LocalContext.current

    suspend fun cargar() {
        try {
            val detalle = app.api.canal(resumen.id)
            if (nuevosAlEntrar == null) {
                val nuevos = detalle.episodes.filter { it.nuevo }.map { it.id }.toSet()
                nuevosAlEntrar = nuevos
                if (nuevos.isNotEmpty()) {
                    runCatching { app.api.novedadesVistas(resumen.id) }
                    estado.nuevos = (estado.nuevos - nuevos.size).coerceAtLeast(0)
                }
            }
            canal = detalle
            error = null
        } catch (e: Exception) {
            if (canal == null) error = e.message ?: "No se pudo cargar el canal."
        }
    }

    LaunchedEffect(resumen.id) { cargar() }
    // Mientras haya algo bajando en el servidor, se va mirando
    val bajando = canal?.episodes?.any { it.status == "pending" || it.status == "downloading" } == true
    LaunchedEffect(resumen.id, bajando) {
        while (bajando) {
            delay(4000)
            cargar()
        }
    }
    // Al pausar o cambiar de episodio, el servidor ya sabe por donde iba
    LaunchedEffect(sonando.reproduciendo, sonando.podcast) {
        delay(1500)
        cargar()
    }

    fun hacer(que: String, accion: suspend () -> Unit) {
        ocupado = que
        scope.launch {
            try {
                accion()
            } catch (e: Exception) {
                Toast.makeText(contexto, e.message ?: "No se pudo hacer.", Toast.LENGTH_LONG).show()
            } finally {
                ocupado = null
            }
        }
    }

    fun cambiar(e: Episodio) {
        canal = canal?.let { c -> c.copy(episodes = c.episodes.map { if (it.id == e.id) e else it }) }
    }

    if (confirmarBorrar) {
        AlertDialog(
            onDismissRequest = { confirmarBorrar = false },
            title = { Text("¿Dejar de seguir?") },
            text = { Text("Se borran los episodios descargados de ${resumen.title} y por dónde ibas.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmarBorrar = false
                    hacer("borrar") {
                        app.api.borrarCanal(resumen.id)
                        estado.abierto = null
                    }
                }) { Text("Dejar de seguir") }
            },
            dismissButton = { TextButton(onClick = { confirmarBorrar = false }) { Text("Cancelar") } },
        )
    }

    val cargado = canal
    when {
        cargado == null && error != null -> Fallo(error!!)
        cargado == null -> Cargando()
        else -> LazyColumn {
            item {
                Row(Modifier.padding(8.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = cargado.bajarSolos,
                        onCheckedChange = { valor -> hacer("solos") { canal = app.api.bajarSolos(cargado.id, valor) } },
                    )
                    Text("Descargar solos los episodios nuevos", color = MaterialTheme.colorScheme.onBackground, fontSize = 14.sp)
                }
                Row(Modifier.padding(8.dp, 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = ocupado == null,
                        onClick = {
                            hacer("nuevos") {
                                val antes = cargado.episodes.size
                                val detalle = app.api.mirarNuevos(cargado.id)
                                canal = detalle
                                val salidos = detalle.episodes.size - antes
                                Toast.makeText(
                                    contexto,
                                    if (salidos > 0) "Han salido $salidos" else "No ha salido nada nuevo",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    ) { Text(if (ocupado == "nuevos") "Mirando…" else "Mirar si hay nuevos") }
                    TextButton(enabled = ocupado == null, onClick = { confirmarBorrar = true }) { Text("Dejar de seguir", color = Rojo) }
                }
                HorizontalDivider(color = Color(0xFF262D38))
            }
            items(cargado.episodes, key = { it.id }) { e ->
                FilaEpisodio(
                    episodio = e.copy(nuevo = e.nuevo || nuevosAlEntrar?.contains(e.id) == true),
                    mando = mando,
                    sonando = sonando,
                    alDescargar = { hacer("ep") { cambiar(app.api.bajarEpisodio(e.id)) } },
                    alQuitar = { hacer("ep") { cambiar(app.api.quitarEpisodio(e.id)) } },
                    alMarcar = { valor -> hacer("ep") { cambiar(app.api.marcarEscuchado(e.id, valor)) } },
                )
                HorizontalDivider(color = Color(0xFF262D38))
            }
            item {
                Column(Modifier.padding(16.dp, 12.dp)) {
                    if (noHayMas) {
                        Text("No hay más episodios en el canal.", color = Apagado)
                    } else {
                        Button(
                            enabled = ocupado == null,
                            onClick = {
                                hacer("mas") {
                                    val respuesta = app.api.masEpisodios(cargado.id)
                                    canal = respuesta.channel
                                    if (respuesta.added == 0) noHayMas = true
                                }
                            },
                        ) { Text(if (ocupado == "mas") "Buscando…" else "Buscar más episodios") }
                        Text(
                            "Se listan sin descargar: baja los que quieras.",
                            color = Apagado,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun FilaEpisodio(
    episodio: Episodio,
    mando: Mando,
    sonando: Sonando,
    alDescargar: () -> Unit,
    alQuitar: () -> Unit,
    alMarcar: (Boolean) -> Unit,
) {
    val puesto = sonando.podcast == episodio.id
    val listo = episodio.status == "ready"
    var menu by remember { mutableStateOf(false) }
    // El que suena se mueve solo: su posicion la sabe el reproductor
    var posicionMs by remember(episodio.id, episodio.posicion) { mutableStateOf((episodio.posicion * 1000).toLong()) }
    LaunchedEffect(puesto) {
        while (puesto) {
            mando.posicion().first.takeIf { it > 0 }?.let { posicionMs = it }
            delay(1000)
        }
    }
    val duraMs = (episodio.duracion ?: 0) * 1000L
    val apagado = episodio.listened && !puesto

    Row(
        Modifier.fillMaxWidth()
            .background(if (puesto) Color(0x2E6F5CFF) else Color.Transparent)
            .clickable {
                when {
                    puesto -> mando.alternar()
                    listo -> mando.reproducirPodcast(episodio)
                    episodio.status == "none" || episodio.status == "error" -> alDescargar()
                }
            }
            .padding(start = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(80.dp).height(45.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF161B22))) {
            if (episodio.portada != null) {
                AsyncImage(
                    model = episodio.portada,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = if (apagado) 0.5f else 1f,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                episodio.title,
                color = if (apagado) Apagado else MaterialTheme.colorScheme.onBackground,
                fontWeight = if (episodio.nuevo) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = 15.sp,
            )
            Text(
                (if (episodio.nuevo) "NUEVO · " else "") + resumen(episodio, posicionMs),
                color = if (episodio.status == "error") Rojo else Apagado,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (listo && !episodio.listened && posicionMs > 5000 && duraMs > 0) {
                LinearProgressIndicator(
                    progress = { (posicionMs.toFloat() / duraMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp),
                )
            }
        }
        Box {
            TextButton(onClick = { menu = true }) {
                Text(
                    when {
                        puesto && sonando.reproduciendo -> "⏸"
                        listo -> "▶"
                        episodio.status == "none" || episodio.status == "error" -> "⬇"
                        else -> "…"
                    },
                    fontSize = 18.sp,
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (listo) {
                    DropdownMenuItem(
                        text = { Text(if (puesto && sonando.reproduciendo) "Pausar" else if (posicionMs > 5000 && !episodio.listened) "Seguir escuchando" else "Escuchar") },
                        onClick = {
                            menu = false
                            if (puesto) mando.alternar() else mando.reproducirPodcast(episodio)
                        },
                    )
                }
                if (episodio.status == "none" || episodio.status == "error") {
                    DropdownMenuItem(
                        text = { Text(if (episodio.status == "error") "Reintentar la descarga" else "Descargar") },
                        onClick = {
                            menu = false
                            alDescargar()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(if (episodio.listened) "Marcar sin escuchar" else "Marcar escuchado") },
                    onClick = {
                        menu = false
                        alMarcar(!episodio.listened)
                    },
                )
                if ((listo || episodio.status == "pending") && !puesto) {
                    DropdownMenuItem(
                        text = { Text("Quitar la descarga") },
                        onClick = {
                            menu = false
                            alQuitar()
                        },
                    )
                }
            }
        }
    }
}
