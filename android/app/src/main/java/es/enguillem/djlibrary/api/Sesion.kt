package es.enguillem.djlibrary.api

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Los tokens de la sesion, guardados en el movil para no pedir la
 *  contraseña cada vez. El de acceso dura un cuarto de hora y se renueva solo
 *  con el otro, que dura dos semanas. */
class Sesion(context: Context) {
    private val prefs = context.getSharedPreferences("sesion", Context.MODE_PRIVATE)

    private val _conectada = MutableStateFlow(prefs.getString(REFRESH, null) != null)
    val conectada: StateFlow<Boolean> = _conectada

    val acceso: String? get() = prefs.getString(ACCESO, null)
    val renovacion: String? get() = prefs.getString(REFRESH, null)
    val usuario: String? get() = prefs.getString(USUARIO, null)

    fun guardar(par: TokenPair, usuario: String? = null) {
        prefs.edit().apply {
            putString(ACCESO, par.accessToken)
            putString(REFRESH, par.refreshToken)
            if (usuario != null) putString(USUARIO, usuario)
        }.apply()
        _conectada.value = true
    }

    /** El secreto de un "Entrar con Google" a medias: se guarda porque Android
     *  puede cerrar la app mientras se elige la cuenta en el navegador. Va en
     *  otro fichero para que cerrar la sesion no lo borre. */
    private val entrada = context.getSharedPreferences("entrada", Context.MODE_PRIVATE)

    var secretoGoogle: String?
        get() = entrada.getString(SECRETO, null)
        set(valor) = entrada.edit().apply { if (valor == null) remove(SECRETO) else putString(SECRETO, valor) }.apply()

    fun cerrar() {
        prefs.edit().clear().apply()
        _conectada.value = false
    }

    private companion object {
        const val ACCESO = "acceso"
        const val REFRESH = "refresh"
        const val USUARIO = "usuario"
        const val SECRETO = "secreto_google"
    }
}
