package es.enguillem.djlibrary.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import es.enguillem.djlibrary.DjLibraryApp
import es.enguillem.djlibrary.musica.AvisosPodcasts
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var mando: Mando

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as DjLibraryApp
        mando = Mando(this)
        // La notificacion del reproductor (desde Android 13 hay que pedirla)
        if (Build.VERSION.SDK_INT >= 33) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
                .launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        // Avisar de los episodios nuevos de los podcasts, aunque la app este cerrada
        AvisosPodcasts.programar(this)
        entrarSiVuelveDeGoogle(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF6F5CFF),
                    background = Color(0xFF0E1116),
                    surface = Color(0xFF161B22),
                    onBackground = Color(0xFFE6EDF3),
                    onSurface = Color(0xFFE6EDF3),
                ),
            ) {
                Aplicacion(app, mando)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        entrarSiVuelveDeGoogle(intent)
    }

    /** El navegador vuelve con djlibrary://entrar?codigo=...: se canjea por la sesion. */
    private fun entrarSiVuelveDeGoogle(intent: Intent?) {
        val datos = intent?.data ?: return
        if (datos.scheme != "djlibrary" || datos.host != "entrar") return
        val codigo = datos.getQueryParameter("codigo") ?: return
        // Para que al girar la pantalla no se intente otra vez con el mismo codigo
        intent.data = null
        val app = application as DjLibraryApp
        lifecycleScope.launch {
            try {
                app.api.entrarConCodigo(codigo)
                app.avisoEntrada.value = null
            } catch (e: Exception) {
                app.avisoEntrada.value = e.message ?: "No se pudo entrar con Google."
            }
        }
    }

    override fun onDestroy() {
        mando.soltar()
        super.onDestroy()
    }
}
