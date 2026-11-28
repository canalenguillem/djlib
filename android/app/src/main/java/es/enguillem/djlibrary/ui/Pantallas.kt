package es.enguillem.djlibrary.ui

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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.api.Playlist
import es.enguillem.djlibrary.api.PlaylistResumen
import kotlinx.coroutines.launch

private val Apagado = Color(0xFF8B98A9)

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
        error?.let {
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
    }
}

@Composable
private fun Principal(app: DjLibraryApp, mando: Mando) {
    var abierta by remember { mutableStateOf<PlaylistResumen?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { runCatching { mando.conectar() } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (abierta != null) {
                TextButton(onClick = { abierta = null }) { Text("←") }
            }
            Text(
                abierta?.name ?: "Playlists",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (abierta == null) {
                TextButton(onClick = { scope.launch { app.api.salir() } }) { Text("Salir") }
            }
        }
        Box(Modifier.weight(1f)) {
            val actual = abierta
            if (actual == null) {
                ListaPlaylists(app) { abierta = it }
            } else {
                BackHandler { abierta = null }
                DetallePlaylist(app, mando, actual)
            }
        }
        MiniReproductor(mando)
    }
}

@Composable
private fun Cargando() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
}

@Composable
private fun Fallo(texto: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(texto, color = Color(0xFFFFB4AE))
    }
}

@Composable
private fun ListaPlaylists(app: DjLibraryApp, alElegir: (PlaylistResumen) -> Unit) {
    var lista by remember { mutableStateOf<List<PlaylistResumen>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            lista = app.api.playlists()
        } catch (e: Exception) {
            error = e.message
        }
    }
    val cargada = lista
    when {
        error != null -> Fallo(error!!)
        cargada == null -> Cargando()
        cargada.isEmpty() -> Fallo("Todavía no tienes playlists. Créalas en la web.")
        else -> LazyColumn {
            itemsIndexed(cargada) { _, p ->
                Column(Modifier.fillMaxWidth().clickable { alElegir(p) }.padding(16.dp, 12.dp)) {
                    Text(p.name, color = MaterialTheme.colorScheme.onBackground, fontSize = 17.sp)
                    val cuantas = "${p.canciones} ${if (p.canciones == 1) "canción" else "canciones"}"
                    Text(if (p.esMia) cuantas else "$cuantas · de ${p.dueno}", color = Apagado, fontSize = 13.sp)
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
    LaunchedEffect(resumen.id) {
        try {
            playlist = app.api.playlist(resumen.id)
        } catch (e: Exception) {
            error = e.message
        }
    }
    val cargada = playlist
    when {
        error != null -> Fallo(error!!)
        cargada == null -> Cargando()
        else -> {
            val pistas = cargada.tracks.filter { it.status == "ready" }
            LazyColumn {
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
                            Text(p.artista ?: "Artista desconocido", color = Apagado, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Portada(url: String?, tamano: Int) {
    val forma = Modifier.size(tamano.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF161B22))
    if (url != null) {
        AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = forma)
    } else {
        Box(forma)
    }
}

@Composable
private fun MiniReproductor(mando: Mando) {
    val s by mando.estado.collectAsState()
    if (s.titulo == null) return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(12.dp, 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Portada(s.portada, 44)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.titulo ?: "", color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(s.artista ?: "", color = Apagado, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = { mando.alternarAleatorio() }) {
            Text("🔀", fontSize = 18.sp, color = if (s.aleatorio) MaterialTheme.colorScheme.primary else Apagado)
        }
        TextButton(onClick = { mando.anterior() }) { Text("⏮", fontSize = 20.sp) }
        TextButton(onClick = { mando.alternar() }) { Text(if (s.reproduciendo) "⏸" else "▶", fontSize = 22.sp) }
        TextButton(enabled = s.haySiguiente, onClick = { mando.siguiente() }) { Text("⏭", fontSize = 20.sp) }
    }
}
