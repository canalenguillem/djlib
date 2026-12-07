package es.enguillem.djlibrary.ui

import androidx.compose.material3.OutlinedButton
import android.net.Uri
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.api.Pista
import es.enguillem.djlibrary.api.Playlist
import es.enguillem.djlibrary.api.PlaylistResumen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val Apagado = Color(0xFF8B98A9)

@Composable
fun Aplicacion(app: DjLibraryApp, mando: Mando) {
    val conectada by app.sesion.conectada.collectAsState()
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding()) {
        if (conectada) Principal(app, mando) else Entrar(app)
    }
}

@Composable
private fun Entrar(app: DjLibraryApp) {
    var usuario by remember { mutableStateOf(app.sesion.usuario ?: "") }
    var clave by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var entrando by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val contexto = LocalContext.current
    // Lo que haya fallado al volver del navegador con la cuenta de Google
    val avisoGoogle by app.avisoEntrada.collectAsState()

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("DJ Library", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
        Text("Entra con tu usuario de la web", color = Apagado)
        Spacer(Modifier.height(24.dp))
        OutlinedTextField(
            value = usuario,
            onValueChange = { usuario = it },
            label = { Text("Usuario o correo") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = clave,
            onValueChange = { clave = it },
            label = { Text("Contraseña") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        (error ?: avisoGoogle)?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = Color(0xFFFFB4AE))
        }
        Spacer(Modifier.height(20.dp))
        Button(
            enabled = !entrando && usuario.isNotBlank() && clave.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                entrando = true
                error = null
                scope.launch {
                    try {
                        app.api.entrar(usuario.trim(), clave)
                    } catch (e: Exception) {
                        error = e.message ?: "No se pudo entrar."
                    } finally {
                        entrando = false
                    }
                }
            },
        ) { Text(if (entrando) "Entrando..." else "Entrar") }
        Spacer(Modifier.height(12.dp))
        // Se elige la cuenta en el navegador, que al terminar vuelve a la app
        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                error = null
                app.avisoEntrada.value = null
                try {
                    contexto.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(app.api.urlEntrarConGoogle())))
                } catch (e: Exception) {
                    error = "No hay navegador para entrar con Google."
                }
            },
        ) { Text("Entrar con Google") }
    }
}

@Composable
private fun Principal(app: DjLibraryApp, mando: Mando) {
    var abierta by remember { mutableStateOf<PlaylistResumen?>(null) }
    var verSonando by remember { mutableStateOf(false) }
    // 0: Playlists, 1: Buscar, 2: Podcasts
    var seccion by remember { mutableStateOf(0) }
    val podcasts = remember { Podcasts() }
    // El buscador vive aqui: lo escrito y las descargas siguen al cambiar de pestaña
    val buscador = remember { Buscador() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { mando.conectar() } }
    // El numero de la pestaña: episodios que han salido y aun no se han visto
    LaunchedEffect(Unit) { runCatching { podcasts.nuevos = app.api.novedades().count } }

    if (verSonando) {
        BackHandler { verSonando = false }
        PantallaSonando(mando) { verSonando = false }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (seccion == 0 && abierta != null) {
                TextButton(onClick = { abierta = null }) { Text("←  Playlists", fontSize = 16.sp) }
            }
            if (seccion == 2 && podcasts.abierto != null) {
                TextButton(onClick = { podcasts.abierto = null }) { Text("←  Canales", fontSize = 16.sp) }
            }
            Text(
                when (seccion) {
                    1 -> "Buscar en YouTube"
                    2 -> podcasts.abierto?.title ?: "Podcasts"
                    else -> abierta?.name ?: "Playlists"
                },
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (seccion == 0 && abierta == null) {
                TextButton(onClick = { scope.launch { app.api.salir() } }) { Text("Salir") }
            }
        }
        TabRow(selectedTabIndex = seccion, containerColor = MaterialTheme.colorScheme.background) {
            Tab(selected = seccion == 0, onClick = { seccion = 0 }, text = { Text("Playlists") })
            Tab(selected = seccion == 1, onClick = { seccion = 1 }, text = {
                val bajando = buscador.bajadas.values.count { it.enCurso }
                Text(if (bajando > 0) "Buscar · ⬇ $bajando" else "Buscar")
            })
            Tab(selected = seccion == 2, onClick = { seccion = 2 }, text = {
                Text(if (podcasts.nuevos > 0) "Podcasts · ${podcasts.nuevos}" else "Podcasts")
            })
        }
        Box(Modifier.weight(1f)) {
            val actual = abierta
            when {
                seccion == 1 -> {
                    BackHandler { seccion = 0 }
                    PantallaBuscar(app, mando, buscador, scope)
                }
                seccion == 2 -> {
                    BackHandler { if (podcasts.abierto != null) podcasts.abierto = null else seccion = 0 }
                    PantallaPodcasts(app, mando, podcasts)
                }
                actual == null -> ListaPlaylists(app) { abierta = it }
                else -> {
                    BackHandler { abierta = null }
                    // Al volver de Buscar se recarga: puede haber canciones nuevas
                    DetallePlaylist(app, mando, actual)
                }
            }
        }
        MiniReproductor(mando) { verSonando = true }
    }
}

@Composable
internal fun Cargando() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
internal fun Fallo(texto: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(texto, color = Color(0xFFFFB4AE))
    }
}

@Composable
private fun ListaPlaylists(app: DjLibraryApp, alElegir: (PlaylistResumen) -> Unit) {
    var lista by remember { mutableStateOf<List<PlaylistResumen>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sinConexion by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            lista = app.api.playlists()
        } catch (e: Exception) {
            // Sin conexion: las descargadas
            val guardadas = app.descargas.guardadas()
            if (guardadas.isEmpty()) {
                error = e.message
            } else {
                sinConexion = true
                lista = guardadas.map { PlaylistResumen(it.id, it.name, it.tracks.size) }
            }
        }
    }
    val cargada = lista
    when {
        error != null -> Fallo(error!!)
        cargada == null -> Cargando()
        cargada.isEmpty() -> Fallo("Todavía no tienes playlists. Créalas en la web o desde Buscar.")
        else -> LazyColumn {
            if (sinConexion) {
                item {
                    Text(
                        "Sin conexión: solo las playlists descargadas",
                        color = Color(0xFFFFC56B),
                        modifier = Modifier.padding(16.dp, 8.dp),
                    )
                }
            }
            itemsIndexed(cargada) { _, p ->
                Column(Modifier.fillMaxWidth().clickable { alElegir(p) }.padding(16.dp, 12.dp)) {
                    Text(p.name, color = MaterialTheme.colorScheme.onBackground, fontSize = 17.sp)
                    val cuantas = "${p.canciones} ${if (p.canciones == 1) "canción" else "canciones"}"
                    val de = if (p.esMia) cuantas else "$cuantas · de ${p.dueno}"
                    Text(if (app.descargas.estaGuardada(p.id)) "$de · ⬇ en el móvil" else de, color = Apagado, fontSize = 13.sp)
                }
                HorizontalDivider(color = Color(0xFF262D38))
            }
        }
    }
}

@Composable
private fun DetallePlaylist(app: DjLibraryApp, mando: Mando, resumen: PlaylistResumen) {
    var playlist by remember(resumen.id) { mutableStateOf<Playlist?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var sinConexion by remember { mutableStateOf(false) }
    val descargas by app.descargas.estado.collectAsState()
    var guardada by remember(resumen.id) { mutableStateOf(app.descargas.estaGuardada(resumen.id)) }
    LaunchedEffect(resumen.id) {
        try {
            playlist = app.api.playlist(resumen.id).also { app.descargas.sincronizar(it) }
        } catch (e: Exception) {
            val ficha = app.descargas.guardada(resumen.id)
            if (ficha == null) {
                error = e.message
            } else {
                sinConexion = true
                playlist = ficha
            }
        }
    }
    val cargada = playlist
    when {
        error != null -> Fallo(error!!)
        cargada == null -> Cargando()
        else -> {
            // Sin conexion solo se pueden escuchar las descargadas
            val pistas = cargada.tracks.filter { it.status == "ready" && (!sinConexion || it.id in descargas.completas) }
            val enMovil = pistas.count { it.id in descargas.completas }
            val bajando = pistas.count { it.id in descargas.enCurso }
            LazyColumn {
                item {
                    Row(Modifier.padding(16.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (guardada) {
                            Text(
                                when {
                                    bajando > 0 && descargas.esperandoWifi -> "⬇ Esperando wifi · $enMovil de ${pistas.size}"
                                    bajando > 0 -> "⬇ Descargando · $enMovil de ${pistas.size}"
                                    else -> "✓ En el móvil · ${app.descargas.megas()} MB en total"
                                },
                                color = Apagado,
                                fontSize = 13.sp,
                                modifier = Modifier.weight(1f),
                            )
                            if (!sinConexion) {
                                TextButton(onClick = {
                                    app.descargas.quitar(cargada.id)
                                    guardada = false
                                }) { Text("Quitar del móvil") }
                            }
                        } else if (!sinConexion) {
                            TextButton(onClick = {
                                app.descargas.descargar(cargada)
                                guardada = true
                            }) { Text("⬇ Descargar para escuchar sin conexión (con wifi)") }
                        }
                    }
                }
                item {
                    Row(Modifier.padding(16.dp, 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = pistas.isNotEmpty(),
                            onClick = { mando.reproducir(pistas, 0, cargada.name) },
                        ) { Text("▶  Reproducir todo") }
                        Button(
                            enabled = pistas.size > 1,
                            onClick = { mando.reproducir(pistas, 0, cargada.name, aleatorio = true) },
                        ) { Text("🔀  Aleatorio") }
                    }
                }
                itemsIndexed(pistas) { i, p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { mando.reproducir(pistas, i, cargada.name) }.padding(16.dp, 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Portada(p.portada, 44)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(p.title, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                (if (p.id in descargas.completas) "✓ " else "") + (p.artista ?: "Artista desconocido"),
                                color = Apagado,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        MenuCola(mando, p)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Portada(url: String?, tamano: Int) {
    val forma = Modifier.size(tamano.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF161B22))
    if (url != null) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = forma)
    } else {
        Box(forma)
    }
}

@Composable
private fun MiniReproductor(mando: Mando, alAbrir: () -> Unit) {
    val s by mando.estado.collectAsState()
    if (s.titulo == null) return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = alAbrir).padding(12.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Portada(s.portada, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.titulo ?: "", color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.artista ?: "", color = Apagado, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (s.podcast != null) {
            TextButton(onClick = { mando.saltar(-15_000) }) { Text("−15", fontSize = 16.sp) }
            TextButton(onClick = { mando.alternar() }) { Text(if (s.reproduciendo) "⏸" else "▶", fontSize = 22.sp) }
            TextButton(onClick = { mando.saltar(30_000) }) { Text("+30", fontSize = 16.sp) }
        } else {
            TextButton(onClick = { mando.alternarAleatorio() }) {
                Text("🔀", fontSize = 18.sp, color = if (s.aleatorio) MaterialTheme.colorScheme.primary else Apagado)
            }
            TextButton(onClick = { mando.anterior() }) { Text("⏮", fontSize = 20.sp) }
            TextButton(onClick = { mando.alternar() }) { Text(if (s.reproduciendo) "⏸" else "▶", fontSize = 22.sp) }
            TextButton(enabled = s.haySiguiente, onClick = { mando.siguiente() }) { Text("⏭", fontSize = 20.sp) }
        }
    }
}


/** "+ Cola": a continuacion de la que suena o al final. */
@Composable
internal fun MenuCola(mando: Mando, pista: Pista) {
    var abierto by remember { mutableStateOf(false) }
    val contexto = LocalContext.current
    Box {
        TextButton(onClick = { abierto = true }) { Text("+ Cola") }
        DropdownMenu(expanded = abierto, onDismissRequest = { abierto = false }) {
            DropdownMenuItem(
                text = { Text("Reproducir a continuación") },
                onClick = {
                    abierto = false
                    mando.encolar(pista, siguiente = true)
                    Toast.makeText(contexto, "Sonará a continuación", Toast.LENGTH_SHORT).show()
                },
            )
            DropdownMenuItem(
                text = { Text("Añadir al final de la cola") },
                onClick = {
                    abierto = false
                    mando.encolar(pista, siguiente = false)
                    Toast.makeText(contexto, "Al final de la cola", Toast.LENGTH_SHORT).show()
                },
            )
        }
    }
}

internal fun reloj(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    // Los podcasts pasan de la hora
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private val VELOCIDADES = listOf(1f, 1.25f, 1.5f, 1.75f, 2f)

/** Lo que suena, a pantalla completa: caratula, barra para avanzar, los
 *  controles y la cola, donde se puede saltar a una cancion o quitarla. */
@Composable
private fun PantallaSonando(mando: Mando, alCerrar: () -> Unit) {
    val s by mando.estado.collectAsState()
    val cola by mando.cola.collectAsState()
    var posicion by remember { mutableStateOf(0L) }
    var duracion by remember { mutableStateOf(0L) }
    // Mientras se arrastra la barra no se pisa con la posicion real
    var arrastrando by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            val (p, d) = mando.posicion()
            posicion = p
            duracion = d
            delay(500)
        }
    }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = alCerrar) { Text("⌄  Cerrar") }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Portada(s.portada, 280) }
            Spacer(Modifier.height(16.dp))
            Text(
                s.titulo ?: "No suena nada",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(s.artista ?: "", color = Apagado, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Slider(
                value = arrastrando ?: posicion.toFloat(),
                valueRange = 0f..(duracion.toFloat().coerceAtLeast(1f)),
                enabled = duracion > 0,
                onValueChange = { arrastrando = it },
                onValueChangeFinished = {
                    arrastrando?.let { mando.irAlSegundo(it.toLong()) }
                    arrastrando = null
                },
            )
            Row(Modifier.fillMaxWidth()) {
                Text(reloj((arrastrando ?: posicion.toFloat()).toLong()), color = Apagado, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                Text(reloj(duracion), color = Apagado, fontSize = 12.sp)
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (s.podcast != null) {
                    // Un podcast no tiene cola: se salta por segundos y se acelera
                    TextButton(onClick = {
                        val i = VELOCIDADES.indexOfFirst { it >= s.velocidad - 0.01f }
                        mando.ponerVelocidad(VELOCIDADES[(i + 1) % VELOCIDADES.size])
                    }) { Text("${s.velocidad.toString().removeSuffix(".0")}×", fontSize = 18.sp) }
                    TextButton(onClick = { mando.saltar(-15_000) }) { Text("−15", fontSize = 22.sp) }
                    Button(onClick = { mando.alternar() }) { Text(if (s.reproduciendo) "⏸" else "▶", fontSize = 28.sp) }
                    TextButton(onClick = { mando.saltar(30_000) }) { Text("+30", fontSize = 22.sp) }
                    Spacer(Modifier.width(48.dp))
                } else {
                    TextButton(onClick = { mando.alternarAleatorio() }) {
                        Text("🔀", fontSize = 22.sp, color = if (s.aleatorio) MaterialTheme.colorScheme.primary else Apagado)
                    }
                    TextButton(onClick = { mando.anterior() }) { Text("⏮", fontSize = 28.sp) }
                    Button(onClick = { mando.alternar() }) { Text(if (s.reproduciendo) "⏸" else "▶", fontSize = 28.sp) }
                    TextButton(enabled = s.haySiguiente, onClick = { mando.siguiente() }) { Text("⏭", fontSize = 28.sp) }
                    Spacer(Modifier.width(48.dp))
                }
            }
            HorizontalDivider(color = Color(0xFF262D38))
            Text(
                "Cola · ${cola.size} ${if (cola.size == 1) "canción" else "canciones"}",
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 10.dp),
            )
        }
        itemsIndexed(cola, key = { _, c -> "${c.indice}-${c.titulo}" }) { puesto, c ->
            Row(
                Modifier.fillMaxWidth()
                    .background(if (c.actual) Color(0x2E6F5CFF) else Color.Transparent, RoundedCornerShape(6.dp))
                    .clickable { mando.irA(c.indice) }
                    .padding(8.dp, 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${puesto + 1}", color = Apagado, fontSize = 12.sp, modifier = Modifier.width(28.dp))
                Portada(c.portada, 36)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(c.titulo, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(c.artista ?: "", color = Apagado, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!c.actual) {
                    TextButton(onClick = { mando.quitar(c.indice) }) { Text("✕", color = Apagado) }
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}
