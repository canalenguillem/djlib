/** DJ Library en el movil: la app de Android (y Android Auto) y, en el
 *  iPhone, la web añadida a la pantalla de inicio. */
export function AndroidPage() {
  return (
    <div className="stack">
      <h1>DJ Library en el móvil</h1>
      <section className="card stack">
        <h2>Android y Android Auto</h2>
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
      <section className="card stack">
        <h2>iPhone</h2>
        <p className="muted">
          En el iPhone no hay que descargar nada: esta misma web se añade a la pantalla de inicio y
          queda como una app, con su icono. Suena con la pantalla apagada, y desde la pantalla de
          bloqueo, los auriculares o el coche se puede pausar y pasar de canción.
        </p>
        <ol className="muted instrucciones">
          <li>Abre esta página en Safari (desde otro navegador no sirve).</li>
          <li>Pulsa el botón de compartir, el cuadrado con la flecha hacia arriba.</li>
          <li>Elige «Añadir a pantalla de inicio» y confirma.</li>
          <li>Abre DJ Library desde el icono nuevo y entra con tu usuario.</li>
        </ol>
      </section>
    </div>
  )
}
