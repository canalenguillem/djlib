package es.enguillem.djlibrary.musica

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.TimeUnit

/** Las caratulas para Android Auto.
 *
 *  Android Auto no carga imagenes de internet en sus listas: solo las que le
 *  da la propia app con una direccion content://. Este proveedor las baja de
 *  YouTube, las guarda en la cache y se las sirve.
 *
 *  Solo acepta un id de video de YouTube, nunca una direccion: como el coche
 *  tiene que poder leerlo, el proveedor es publico, y si aceptara cualquier
 *  direccion otra app podria usarlo para hacer peticiones en nombre de esta. */
class Portadas : ContentProvider() {

    private val cliente by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    }

    override fun onCreate() = true

    override fun getType(uri: Uri) = "image/jpeg"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val id = uri.lastPathSegment?.takeIf { ID_VIDEO.matches(it) } ?: throw FileNotFoundException(uri.toString())
        val carpeta = File(context!!.cacheDir, "portadas").apply { mkdirs() }
        val fichero = File(carpeta, "$id.jpg")
        if (!fichero.exists() || fichero.length() == 0L) {
            val temporal = File(carpeta, "$id.parcial")
            try {
                cliente.newCall(Request.Builder().url("https://i.ytimg.com/vi/$id/mqdefault.jpg").build()).execute().use { r ->
                    if (!r.isSuccessful) throw FileNotFoundException("Sin caratula para $id")
                    temporal.outputStream().use { salida -> r.body!!.byteStream().copyTo(salida) }
                }
                temporal.renameTo(fichero)
            } catch (e: Exception) {
                temporal.delete()
                throw FileNotFoundException(e.message ?: "Sin caratula")
            }
            limpiar(carpeta)
        }
        return ParcelFileDescriptor.open(fichero, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    /** No mas de unas 2000 caratulas (unos 30 MB): se borran las mas viejas. */
    private fun limpiar(carpeta: File) {
        val todas = carpeta.listFiles { f -> f.name.endsWith(".jpg") } ?: return
        if (todas.size <= MAXIMO) return
        todas.sortedBy { it.lastModified() }.take(todas.size - MAXIMO).forEach { it.delete() }
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val AUTORIDAD = "es.enguillem.djlibrary.portadas"
        private const val MAXIMO = 2000
        private val ID_VIDEO = Regex("[A-Za-z0-9_-]{6,20}")
        private val DE_YOUTUBE = Regex("^https://i\\.ytimg\\.com/vi/([A-Za-z0-9_-]{6,20})/")

        /** De la direccion local a la de YouTube, para guardarla. */
        fun original(uri: Uri?): String? {
            if (uri == null) return null
            if (uri.scheme != "content") return uri.toString()
            val id = uri.lastPathSegment?.takeIf { ID_VIDEO.matches(it) } ?: return null
            return "https://i.ytimg.com/vi/$id/mqdefault.jpg"
        }

        /** La direccion content:// de la caratula, o null si no es de YouTube. */
        fun uri(portada: String?): Uri? {
            val id = portada?.let { DE_YOUTUBE.find(it)?.groupValues?.get(1) } ?: return null
            return Uri.parse("content://$AUTORIDAD/yt/$id")
        }
    }
}
