package es.enguillem.djlibrary

import android.app.Application
import es.enguillem.djlibrary.api.Api
import es.enguillem.djlibrary.api.Sesion

/** Lo que comparten la pantalla y el reproductor: la sesion y la API. */
class DjLibraryApp : Application() {
    lateinit var sesion: Sesion
        private set
    lateinit var api: Api
        private set

    override fun onCreate() {
        super.onCreate()
        sesion = Sesion(this)
        api = Api(sesion)
    }
}
