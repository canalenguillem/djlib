/** La app para Android y Android Auto: descarga e instrucciones. */
export function AndroidPage() {
  return (
    <div className="stack">
      <h1>App para Android y Android Auto</h1>
      <section className="card stack">
        <p className="muted">
          Escucha tus playlists en el móvil con la pantalla apagada y en el coche con Android Auto.
          Entra con el mismo usuario; la cola es la misma que aquí, así que sigue donde la dejaste.
        </p>
        <div>
          <a className="btn btn--primary" href="/app/djlibrary.apk" download>
            Descargar la app (.apk)
          </a>
        </div>
        <ol className="muted instrucciones">
          <li>Abre este enlace desde el móvil y descarga el fichero.</li>
          <li>Ábrelo e instálalo. Android avisará de que viene de fuera de Google Play: permite instalar
            apps desde el navegador.</li>
          <li>Para verla en el coche, una sola vez: en el móvil abre los ajustes de Android Auto, pulsa
            diez veces sobre «Versión», entra en el menú de tres puntos › «Ajustes de desarrollador» y
            marca «Fuentes desconocidas».</li>
        </ol>
      </section>
    </div>
  )
}
