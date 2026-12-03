# DJ Library

Biblioteca musical autoalojada para uso como DJ: descarga canciones de YouTube,
las clasifica por mood, estilo y momento de la noche, y permite filtrarlas para
montar crates tematicos. FastAPI + MariaDB + Vite/React/TypeScript, en Docker.

**Implementado**: autenticacion y usuarios; ingesta por enlace, por titulo +
artista y por reconocimiento de audio; biblioteca con busqueda, filtrado
combinado por etiquetas, reproductor, descarga del mp3 y borrado; catalogo de
etiquetas; fichas de artista con datos de MusicBrainz y Wikipedia.

**Pendiente**: crates guardados con nombre y analisis de BPM.

Para el estado detallado, las decisiones tomadas y los problemas que fueron
apareciendo en uso real, ver [ESTADO.md](ESTADO.md).

## Puesta en marcha

### 1. Variables de entorno

```bash
cp .env.example .env
```

Rellena en `.env` como minimo:

| Variable | Como obtenerla |
| --- | --- |
| `JWT_SECRET_KEY` | `openssl rand -hex 32` |
| `MARIADB_ROOT_PASSWORD` | inventala (no se usa desde la app) |
| `MARIADB_PASSWORD` | inventala; es la del usuario de la aplicacion |
| `SEED_ADMIN_PASSWORD` | la contrasena inicial de `enguillem` (min. 10 caracteres) |

**Solo se publica un puerto en el host: el del frontend** (`FRONTEND_HOST_PORT`,
5175 por defecto). El backend y MariaDB viven dentro de la red de compose; el
navegador llega a la API por el proxy del frontend (`/api` -> `backend:8000`),
asi que no hay peticiones entre origenes y `CORS_ORIGINS` puede quedarse vacio.
Si 5175 esta ocupado, cambia `FRONTEND_HOST_PORT` y nada mas.

### 2. Arrancar

```bash
docker compose up -d --build
docker compose logs -f backend   # opcional: ver migraciones y seed
```

El backend, al arrancar, espera a MariaDB, aplica las migraciones de Alembic y
siembra el usuario admin. El seed es idempotente: si `enguillem` ya existe, no
toca nada.

- Frontend: http://localhost:5175 (o el `FRONTEND_HOST_PORT` que hayas puesto)
- API: http://localhost:5175/api — documentacion interactiva en
  http://localhost:5175/api/docs
- MariaDB: sin puerto publicado. Para una consulta puntual:
  `docker compose exec db mariadb -u<usuario> -p <base>`. Para conectar un
  cliente SQL externo, descomenta el bloque `ports` de `db` en el compose.

### 2b. Acceder desde otro dispositivo de la LAN

Funciona tal cual por IP: `http://<ip-del-servidor>:5175`. La API va por el
mismo origen (`/api`), asi que no hay nada mas que abrir.

Si entras por **nombre de host** (`http://debianllama.local:5175`), Vite lo
rechaza con `403 Blocked request` salvo que lo declares en `VITE_ALLOWED_HOSTS`
(lista separada por comas, o `*` para permitir cualquiera en una LAN de
confianza). Es una proteccion anti DNS-rebinding del dev server; las IPs y
`localhost` estan siempre permitidos.

### 3. Entrar

Usuario `enguillem` (o el `SEED_ADMIN_USERNAME` que hayas puesto) con la
contrasena de `SEED_ADMIN_PASSWORD`.

### Si pierdes la contrasena del admin

```bash
docker compose exec backend python -c "
from app.db.session import SessionLocal
from app.services import user_service
db = SessionLocal()
u = user_service.get_by_username(db, 'enguillem')
user_service.change_password(db, u, 'LaNuevaQueQuieras123')
db.commit()"
```

Cambiar la contrasena asi tambien revoca las sesiones abiertas de ese usuario.

## Produccion

En desarrollo, el frontend es el dev server de Vite: sirve el codigo sin
minificar, expone el HMR y permite leer ficheros del proyecto. Eso no debe
estar de cara a internet. Para el despliegue hay un compose aparte que sirve el
build estatico desde nginx:

```bash
docker compose -f docker-compose.prod.yml up -d --build   # pasar a produccion
docker compose up -d                                      # volver a desarrollo
```

Usa el **mismo proyecto y los mismos volumenes**, asi que cambiar de modo
conserva la base de datos y los mp3. Diferencias respecto a desarrollo:

- nginx sirve el build estatico y hace de proxy de `/api` al backend, igual que
  hacia Vite: un unico puerto publicado y sin CORS.
- El backend corre sin `--reload` y sin montar el codigo desde el disco: **viene
  de la imagen**. Cualquier cambio en el backend necesita
  `docker compose -f docker-compose.prod.yml up -d --build backend`.
- Un solo worker de uvicorn a proposito: las descargas se ejecutan dentro del
  proceso y el limitador del login vive en memoria, asi que repartir las
  peticiones entre varios procesos romperia ambas cosas.
- Los assets llevan hash en el nombre y se cachean un ano; `index.html` nunca se
  cachea, para que el navegador no se quede con un build viejo.

Apunta tu reverse proxy con TLS al puerto publicado (`FRONTEND_HOST_PORT`).

## Copias de seguridad

```bash
./scripts/backup.sh              # copia y la verifica
./scripts/backup.sh --no-verify  # mas rapida, sin verificar
./scripts/restore.sh             # lista las copias disponibles
./scripts/restore.sh ultima      # restaura la mas reciente
```

Cada copia guarda el volcado de MariaDB, los mp3 y el propio `.env` (sin el,
no se puede restaurar en una maquina nueva porque la contrasena de la base de
datos tiene que coincidir). Van a `BACKUP_DIR` (por defecto `backups/`, que
esta en `.gitignore`) en carpetas con fecha, y se conservan las `BACKUP_KEEP`
mas recientes. El entorno manda sobre `.env`, asi que se puede lanzar una copia
puntual a otro sitio con `BACKUP_DIR=/mnt/nas ./scripts/backup.sh`.

**La copia se verifica sola**: restaura el volcado en una base de datos
desechable, comprueba que salen las mismas canciones y que el archivo de musica
se puede leer. Una copia que no se ha probado no es una copia.

El volcado usa `--single-transaction`, asi que es consistente sin bloquear las
tablas: la aplicacion puede seguir funcionando durante la copia.

**Ojo**: `backups/` contiene tus secretos y tu musica. No lo sincronices con
nada publico.

### Automatizarlo

```cron
30 4 * * * /ruta/a/djWill/scripts/backup.sh --quiet >> $HOME/djlib-backup.log 2>&1
```

Con `--quiet` no escribe nada si todo va bien, asi que el log solo crece cuando
hay problemas.

### Restaurar en una maquina nueva

1. Clona el repositorio y copia el `env.backup` de la copia como `.env`.
2. `docker compose -f docker-compose.prod.yml up -d --build`
3. `./scripts/restore.sh <fecha>`
4. `docker compose -f docker-compose.prod.yml restart backend`

## Tests

```bash
docker compose exec backend pytest
```

Corren contra una base de datos MariaDB aparte (`<MARIADB_DATABASE>_test`), que
crea el script `docker/mariadb/init/01-create-test-db.sh` la primera vez que se
inicializa el volumen. Si ya tenias el volumen creado de antes, la base de tests
no existira: recrealo con `docker compose down -v && docker compose up -d`.

## Como funciona la ingesta

Los tres caminos del briefing (enlace, busqueda manual y, mas adelante,
reconocimiento) desembocan en el mismo pipeline:

1. El endpoint valida, deduplica y crea la fila con `status=pending`. Responde
   al instante con 202: la descarga no bloquea la peticion.
2. Una tarea en segundo plano resuelve los metadatos con yt-dlp
   (`--dump-json --skip-download`, barato), vuelve a deduplicar ahora que conoce
   el id real del video, y descarga el audio a mp3 con ffmpeg. Se descarga la
   URL ya resuelta, no la consulta: repetirla podria dar otro resultado.
3. El frontend hace polling cada 3 segundos mientras haya descargas en marcha.

**Buscar por titulo y artista no descarga nada: muestra los candidatos.**
`POST /tracks/search/preview` devuelve los resultados de YouTube con miniatura,
canal y duracion, marcando los que ya estan en la biblioteca y los que duran
demasiado para ser una cancion. El usuario elige, y la descarga va por la misma
puerta que un enlace pegado a mano.

**Antes de decidir se puede escuchar.** Cada candidato tiene un boton de play:
`GET /tracks/preview?url=` baja **solo 30 segundos** desde el segundo 60 (donde
una cancion ya ha arrancado, no en la intro) con `yt-dlp --download-sections`, y
los sirve como `audio/mp4`. Tarda unos 3 segundos porque no descarga el video
entero. Los fragmentos se guardan en `<music_dir>/previews/` y se reutilizan;
la carpeta se poda sola a los 60 ficheros mas recientes, asi que auditar
candidatos no llena el disco. Es audio y nada mas: ni video ni ventana aparte.

Basta con rellenar uno de los dos campos:

- **Titulo y artista**: busqueda concreta, cinco candidatos
  (`SEARCH_CANDIDATES`).
- **Solo el artista**: se esta explorando su catalogo, no buscando algo
  concreto, asi que se piden diez (`SEARCH_ARTIST_CANDIDATES`). Util cuando
  sabes de quien es pero no recuerdas el titulo.
- **Solo el titulo**: tambien vale, cinco candidatos.

El motivo es concreto: buscar "Bad Bunny Nueva Yirky" devuelve como primer
resultado un mix de 42 minutos, y elegir automaticamente el primero llena la
biblioteca de recopilatorios. Con la duracion delante, eso se ve de un vistazo y
ademas se nota que hay que afinar la consulta.

La vista previa usa `--flat-playlist`, que tarda 1,6 s en lugar de los 9,6 s que
cuesta pedir los metadatos completos de los cinco videos.

Sigue existiendo `POST /tracks/search`, que elige solo: se queda con el primer
candidato con duracion de cancion (`MAX_SONG_DURATION_SECONDS`, 15 min) y avisa
si ninguno la tiene. Para un tema legitimamente largo, pega su URL: por ahi el
tope es `MAX_TRACK_DURATION_SECONDS` (una hora).

**Deduplicacion** en dos niveles: por id del video (indice sobre
`source_video_id`) y, como red secundaria, por una clave normalizada de
artista + titulo que ignora acentos, mayusculas y el ruido tipico de YouTube,
de modo que "Blur - Song 2 (Official Video)" y "blur song 2" son la misma.

### Importar musica propia

`POST /tracks/upload` acepta ficheros que ya tenga el usuario: compras de
Bandcamp o Beatport, descargas de un record pool. Se admiten mp3, m4a, aac,
wav, aiff, flac, ogg y opus, hasta 200 MB (un wav de cuatro minutos ronda los
40 MB).

Se guarda **sin recodificar**, asi que un wav o un aiff conservan toda su
calidad, que es justo el motivo de haberlos comprado. El titulo y el artista se
leen del propio fichero con ffprobe si el usuario no los indica, y ffprobe hace
ademas de validacion: si no ve una pista de audio, el fichero no entra por mucho
que la extension diga lo contrario.

### Calidad del audio

**El flujo se guarda tal cual viene, sin recodificar.** YouTube sirve como
mucho unos 130 kbps con perdida (AAC de 130k o opus de ~122-138k, segun el
video); no existe el 320 kbps por mucho que lo prometan las webs de descarga.
Recodificar esos 130k a un mp3 de 320 no anade informacion: anade una segunda
compresion con perdida y triplica el tamano. Medido en una descarga real:

| | codec | bitrate | tamano |
| --- | --- | --- | --- |
| mp3 recodificado (como se hacia antes) | mp3 | 262 kbps | 5,6 MB |
| flujo original (como se hace ahora) | aac | 128 kbps | 3,0 MB |

Se prefiere **m4a (AAC)** sobre opus, aunque opus sea mejor codec por bit,
porque rekordbox, Serato y Mixxx leen m4a de forma nativa y con opus dan
problemas. Se controla con `YTDLP_FORMAT`.

Para un set de club conviene comprar los temas (Beatport, Bandcamp, Traxsource):
ahi si hay WAV o FLAC del master. Esta herramienta sirve para descubrir,
preparar y pinchar en un bar.

**Los ficheros** se guardan en el volumen `music_data` con el id del video como
nombre (sin acentos ni colisiones) y la extension del flujo descargado; el
nombre bonito "Artista - Titulo.m4a" se aplica al descargar desde el navegador.

Como las descargas viven dentro del proceso del backend, un reinicio las deja a
medias: al arrancar se marcan como error, se ven en el listado y se reintentan
con un boton.

## API

Desde el navegador todas cuelgan del prefijo `/api` (el proxy lo quita antes de
llegar al backend): `POST http://localhost:5175/api/auth/login`.

| Metodo | Ruta | Acceso | Descripcion |
| --- | --- | --- | --- |
| POST | `/auth/login` | publico | Devuelve access + refresh token |
| POST | `/auth/refresh` | publico | Rota el refresh token y devuelve un par nuevo |
| POST | `/auth/logout` | publico | Revoca el refresh token indicado |
| GET | `/auth/me` | autenticado | Datos del usuario actual |
| PATCH | `/auth/me/password` | autenticado | Cambia la propia contrasena |
| PATCH | `/auth/me/email` | autenticado | Anade/edita/borra el propio email |
| GET | `/users` | admin | Listado de usuarios |
| POST | `/users` | admin | Alta de usuario |
| PATCH | `/users/{id}` | admin | Activar/desactivar o cambiar rol |
| GET | `/health` | publico | Comprobacion de vida |

Biblioteca (todo requiere sesion):

| Metodo | Ruta | Descripcion |
| --- | --- | --- |
| GET | `/tracks` | Listado con `search`, `status`, `tag_id` (repetible) y paginacion |
| POST | `/tracks/from-url` | Alta desde un enlace |
| POST | `/tracks/search/preview` | Candidatos de YouTube para elegir, sin descargar |
| GET | `/tracks/preview` | 30 segundos de un candidato para escucharlo antes de bajarlo |
| POST | `/tracks/search` | Alta por titulo + artista eligiendo automaticamente |
| GET | `/tracks/{id}` | Detalle, util para seguir el estado de la descarga |
| PATCH | `/tracks/{id}` | Corregir titulo y artista a mano |
| PUT | `/tracks/{id}/tags` | Fijar las etiquetas de una cancion |
| POST | `/tracks/{id}/retry` | Reintentar una descarga fallida |
| GET | `/tracks/{id}/file` | El mp3 (soporta Range para el reproductor) |
| POST | `/tracks/export` | Las canciones elegidas en un zip, en mp3 |
| DELETE | `/tracks/{id}` | Borra el registro y el fichero |
| POST | `/tracks/upload` | Subir un fichero propio (multipart) |
| GET | `/crates/{id}/export` | El crate entero en un zip, numerado en orden |
| GET | `/crates` | Listado con numero de canciones y duracion total |
| POST | `/crates` | Crear, opcionalmente con canciones de golpe |
| GET | `/crates/{id}` | El crate con sus canciones en orden |
| PATCH | `/crates/{id}` | Renombrar o cambiar la descripcion |
| DELETE | `/crates/{id}` | Borrar el crate (no toca las canciones) |
| POST | `/crates/{id}/tracks` | Anadir una cancion al final |
| DELETE | `/crates/{id}/tracks/{track_id}` | Quitarla |
| PUT | `/crates/{id}/order` | Fijar el orden mandando la lista completa |
| GET | `/recognize/status` | Si el servidor tiene el reconocimiento configurado |
| POST | `/recognize` | Identifica un fragmento de audio y devuelve candidatos |
| POST | `/recognize/screenshot` | Extrae las canciones que se lean en una imagen |
| GET | `/tags` | Catalogo, filtrable por `kind` |
| POST | `/tags` | Crear etiqueta (`mood`, `style` o `moment`) |
| PATCH | `/tags/{id}` | Renombrar |
| DELETE | `/tags/{id}` | Borrar (se quita de las canciones que la tuvieran) |
| PUT | `/tracks/{id}/artists` | Corregir a mano quien toca la cancion |
| GET | `/artists` | Listado de fichas, con `search` |
| POST | `/artists` | Alta manual de artista |
| GET | `/artists/{id}` | Ficha con sus relaciones |
| GET | `/artists/{id}/tracks` | Sus canciones en la biblioteca |
| PATCH | `/artists/{id}` | Edicion manual (la marca como `manual`) |
| POST | `/artists/{id}/enrich` | Reconsultar las fuentes (`?force=true` si es manual) |
| DELETE | `/artists/{id}` | Borrar la ficha (no borra sus canciones) |

## Decisiones de seguridad

- **Contrasenas**: argon2id (`argon2-cffi`). El login verifica siempre un hash,
  exista el usuario o no, para no filtrar por tiempo que usernames hay dados de alta.
- **Access token**: JWT de 15 min (configurable) con `sub`, `role`, `iat` y `jti`.
- **Refresh token**: opaco y aleatorio, guardado **hasheado** en `refresh_tokens`.
  Rota en cada uso; reutilizar uno ya rotado revoca todas las sesiones del usuario.
- **Cambio de contrasena**: actualiza `password_changed_at`, lo que invalida los
  access tokens emitidos antes, y revoca los refresh tokens existentes. La sesion
  que hace el cambio recibe un par nuevo para no quedarse fuera.
- **Desactivar un usuario** cierra sus sesiones abiertas de inmediato.
- **Superficie expuesta**: solo el puerto del frontend. La API y la base de
  datos no son alcanzables desde fuera de la red de compose.
- **Rate limiting** en `/auth/login`: por IP y solo sobre intentos fallidos
  (un login correcto limpia el contador). Vive en memoria del proceso; para
  varias replicas habria que moverlo a Redis.
- Un admin no puede desactivarse ni cambiarse el rol a si mismo.

## Reconocimiento de audio

Grabas 11 segundos de lo que esta sonando y el sistema identifica la cancion,
busca sus versiones en YouTube y te deja elegir cual descargar. Es el flujo
pensado para usarse con el movil en la mano, en un bar.

Hace falta una clave de **AudD**: se saca en
[dashboard.audd.io/signup](https://dashboard.audd.io/signup), da 300 peticiones
gratis sin tarjeta y despues cuesta 5 $ por cada 1000. Se configura con
`RECOGNITION_PROVIDER=audd` y `RECOGNITION_API_KEY`. **Sin clave, la pantalla no
aparece en el menu**: el frontend consulta `GET /recognize/status` y se oculta
sola, en lugar de ofrecer algo que va a fallar.

Detalles que importan en la practica:

- **Requiere HTTPS.** El navegador solo da acceso al microfono en contextos
  seguros, asi que por `http://<ip>:5175` no funciona y la pantalla lo explica
  en vez de fallar sin mas. Por el subdominio con TLS, si.
- **La grabacion dura 11 segundos** porque AudD recomienda fragmentos de 2 a 12:
  con 13 y ruido ambiente real devolvia el error 300 ("problem with creating an
  audio fingerprint"), aunque con audio limpio aguante mas. Tampoco se puede
  cortar antes de 3 segundos, que no daria material suficiente.
- El fragmento se graba en **opus** donde se puede (unos 100 KB), que es lo que
  conviene subiendo desde datos moviles; Safari en iOS solo admite mp4 y
  tambien esta contemplado.
- Se pide el microfono **sin cancelacion de eco, sin supresion de ruido y sin
  control automatico de ganancia**. Son los valores por defecto del navegador,
  pensados para videollamadas, y aqui hacen dano: el cancelador de eco elimina
  el sonido que sale por los altavoces del propio equipo (la primera grabacion
  sale bien y a partir de la segunda queda en silencio), y la supresion de
  ruido trata la musica como ruido de fondo.
- Se distinguen **tres** situaciones que antes se veian igual: **no ha entrado
  sonido** (el vumetro lo avisa en directo y la grabacion ni se envia, para no
  gastar cuota), **no reconocida** (el audio esta bien pero AudD no la tiene) y
  **ha fallado** (cuota agotada, clave mal, AudD caido). Cada una dice que hacer.
- Cuando no se reconoce se puede **escuchar lo grabado**, que resuelve enseguida
  la duda de si el problema fue la captura o la cancion.
- AudD indexa lanzamientos comerciales: las remezclas, edits y sesiones de DJ a
  menudo no estan en su base de datos por muy limpia que sea la grabacion.
- Si no reconoce, hay un formulario para buscar a mano con lo que hayas
  pillado del tema, sin salir de la pantalla.
- Una sola llamada al servidor devuelve la identificacion **y** los candidatos
  de YouTube: en el movil, con datos y en mitad de un bar, ahorrar una vuelta
  se nota.

## Energia de 1 a 5

Cada cancion puede llevar una intensidad de 1 a 5, como las estrellas que usan
los DJ en rekordbox o Serato: 1 para el warm-up con la gente entrando, 3 para
mantener la pista, 5 para el pico de la noche. **No es una nota de calidad**, y
por eso en la interfaz son puntos y no estrellas: las estrellas se leen
inevitablemente como "esta cancion es mejor".

Sirve para montar la curva de una noche: `GET /tracks?energy_min=4` da los temas
de pico, y `?sort=energy_asc` ordena de menos a mas para construir la subida.
Las canciones sin energia asignada quedan siempre al final (MariaDB no admite
`NULLS LAST`, asi que se emula con una clave de orden previa).

## Spotify

Trae lo ultimo que has escuchado y lo busca en YouTube para anadirlo, marcando
lo que ya esta en la biblioteca. Se configura con `SPOTIFY_CLIENT_ID`,
`SPOTIFY_CLIENT_SECRET` y `SPOTIFY_REDIRECT_URI`; sin eso, la pantalla no
aparece en el menu.

La Redirect URI tiene que estar registrada en el panel de Spotify **exactamente
igual** que en el `.env`: Spotify la compara caracter a caracter.

Se piden solo dos permisos de lectura (`user-read-recently-played`,
`user-top-read`). Se guarda el refresh token para no volver a pedir permiso; el
access token dura una hora y se renueva solo.

**El `state` de OAuth ata la vuelta de Spotify al usuario que la pidio**, porque
el navegador llega al callback siguiendo una redireccion, sin cabecera de
autenticacion. Cada estado sirve una sola vez y caduca a los diez minutos.

Ademas, los **generos de Spotify** rellenan las fichas de artista que MusicBrainz
no cataloga, que son justo las urbanas recientes: Rels B sale como *urbano
latino, trap latino* y Ryan Castro como *reggaeton*, donde MusicBrainz no tenia
nada. Eso usa credenciales de aplicacion, asi que funciona sin que nadie haya
conectado su cuenta.

**Lo que no se puede**: `audio-features` (danceability, energy, tempo) quedo
restringido para las apps registradas desde noviembre de 2024. El tempo lo
seguimos midiendo nosotros.

## Clasificacion automatica por estilo

Al descargar una cancion se le ponen las etiquetas de estilo de su artista,
sacadas de los **generos de MusicBrainz**, que vienen en la misma llamada que ya
se hace para la ficha y no cuestan ninguna peticion extra. Si el artista no
tiene generos asignados se cae a sus etiquetas libres, mas ruidosas pero con
mejor cobertura.

Se toman los tres generos mas votados (`MAX_GENRES_PER_ARTIST`) y se crean como
etiquetas normales del catalogo, asi que se pueden renombrar o borrar a mano.
**No se toca una cancion que ya tenga alguna etiqueta de estilo**: lo que decide
el usuario manda sobre lo que diga MusicBrainz.

Para las canciones anteriores:

```bash
docker compose exec backend python -m app.cli.apply_styles
```

Sobre la biblioteca real etiqueto 39 canciones y dejo 35 estilos en el
catalogo. La cobertura tiene el hueco de siempre: 27 de 92 artistas tienen
generos en MusicBrainz; los canales de edits y mashups no estan.

**Ojo con los falsos positivos**: la busqueda es por nombre, asi que un artista
con nombre corto puede casar con otro. "MAGNET" se resolvio como Monster Magnet
y sus canciones salieron como *Stoner Rock*. Se corrige quitando la etiqueta a
mano.

## Tempo (BPM)

Cada cancion se mide al descargarla. Se usa **soundstretch** (SoundTouch), que
en una prueba contra metronomos exactos acerto 90, 110, 128 y 140 BPM con menos
de un 0,1 % de error; solo fallo a 174, donde devolvio 58. La alternativa de
derivar el tempo de `aubiotrack` fallaba a la mitad de tempo a partir de 128, y
librosa habria anadido 400 MB a la imagen para este unico uso.

Los errores de octava (mitad o doble del tempo real) se corrigen llevando el
valor a la horquilla `BPM_MIN`-`BPM_MAX`, 70 a 180 por defecto, que es donde
vive la musica de baile.

**El BPM se puede corregir a mano** pulsando sobre el en la biblioteca, y esa
correccion no se pisa: el analisis automatico solo rellena lo que esta vacio.
El boton "Medir" vuelve a analizar a peticion.

Se puede filtrar por horquilla (`?bpm_min=122&bpm_max=126`), que es como se
busca un tema para encajar en una mezcla, y ordenar por tempo.

Para las canciones anteriores al analisis:

```bash
docker compose exec backend python -m app.cli.analyze_bpm
```

Sobre la biblioteca real midio 45 de 52. Las siete restantes se quedan vacias
para rellenarlas a mano.

## Mesa de mezclas

Dos platos con crossfader para practicar transiciones con la propia biblioteca,
sin salir del navegador. Cada plato tiene reproduccion, barra de posicion con
salto, cuatro pads de cue, tempo de +/-8% y volumen; en medio, un crossfader con
curva de potencia constante (en el centro suenan los dos sin que baje el
volumen general, cosa que si pasaria con una mezcla lineal).

Se carga desde toda la biblioteca o filtrando por un crate, con botones "a A" y
"a B" en cada cancion.

Decisiones tecnicas:

- Se usa `AudioBufferSourceNode` y no un `<audio>`. Los saltos a un cue tienen
  que ser inmediatos y exactos, y con un elemento `<audio>` dependen del buffer
  de red. Ademas, al cambiar el tempo **el tono cambia con el**, como en un
  plato de verdad; los elementos `<audio>` corrigen el tono por defecto, que es
  justo lo contrario de lo que espera un DJ.
- El precio es la memoria: un tema de cuatro minutos descodificado ocupa unos
  80 MB por plato. En un portatil no es problema, en un movil si, y por eso la
  pantalla esta pensada para el escritorio.

Cada plato muestra **el BPM al que suena ahora**, con el tempo ya aplicado, y
entre los dos se ve la diferencia. El boton "Igualar al otro plato" ajusta el
tempo para que los dos suenen al mismo BPM, siempre que quepa en el recorrido
del fader; el boton "Tempo original" lo devuelve a la velocidad del tema y solo
aparece cuando el tempo esta tocado.

**El recorrido del fader es seleccionable** (+/-8, 16 o 50 %), como el de un
CDJ. Hace falta porque el ajuste no es simetrico: entre 128 y 118 BPM hay 10 de
diferencia, pero bajarlos desde 128 son -7,8 % y subirlos desde 118 son +8,5 %.
Con un unico recorrido de +/-8 % un plato podia igualar al otro y el otro no, lo
que desconcierta con razon. Cuando no cabe, se dice cuanto haria falta.

**No sustituye a rekordbox ni a Mixxx**, y no lo pretende: no hay salida por
tarjeta externa ni prescucha por auriculares.
Sirve para practicar transiciones y preparar el set; para el bolo, exporta el
crate a un USB.

## Playlists (crates)

En la interfaz se llaman **playlists**, como en rekordbox, que es lo que usa la
gente del curso de DJ. En el codigo, la base de datos y la API siguen siendo
`crates` (`/crates`, tabla `crates`); la pagina vive en `/playlists` y
`/crates` redirige alli.

Un **crate** es una seleccion de canciones con nombre y orden propio: "warm-up
del sabado", "cierre 90s". Viene de las cajas de vinilos que los DJ llevaban al
bar.

La diferencia con un filtro es que **no cambia solo**. Un filtro se recalcula
cada vez y ordena por fecha; un crate es una seleccion congelada en el orden
que tu decides, y sigue igual aunque despues cambies las etiquetas de una
cancion o borres una etiqueta entera.

Se montan de dos formas: filtrando la biblioteca y guardando el resultado de
golpe, o creando uno vacio y buscando canciones desde la propia ficha del
crate. Se reordena arrastrando o con flechas (en el movil, flechas).

**Se puede descargar el crate entero en un zip**, con las canciones numeradas
en el orden del set (`01 - Artista - Titulo.ext`). Es el puente con la noche del
bolo: se descomprime en el USB y queda listo para rekordbox o un CDJ. El zip va
sin comprimir, porque el audio ya viene comprimido y deflate solo gastaria CPU
para no ahorrar nada.

Solo entran canciones ya descargadas: un crate con descargas a medias no sirve
para pinchar.

**El orden se manda entero, no por movimientos sueltos** (`PUT
/crates/{id}/order` con la lista completa). Asi dos reordenaciones seguidas no
pueden dejar el crate en un estado a medias, y el frontend puede pintar el
cambio al instante y deshacerlo si el servidor lo rechaza.

## Leer capturas de pantalla

Se puede subir una captura y extraer de ella las canciones que se lean. El caso
para el que esta pensado: dejar **Shazam identificando solo** durante la noche y
al dia siguiente subir la captura de la lista, en vez de teclear diez canciones
a mano. Cada una lleva su boton para buscarla en YouTube y elegir version, igual
que en el resto de la aplicacion.

Vale para cualquier captura donde se lean titulos, no solo para Shazam. En el
ordenador se puede **pegar con Ctrl+V** sin pasar por guardar la imagen.

**Cada usuario pone su propia clave** en Mi cuenta: de OpenAI, de Anthropic o
de Grok (xAI), o de varios, y elige cual se usa (`/me/ai`). Cada uno paga lo
suyo; el servidor ya no tiene clave propia. Las claves se guardan cifradas
(Fernet, con una clave derivada de `JWT_SECRET_KEY`): si se cambia ese secreto
hay que volver a ponerlas. El modelo se puede cambiar por proveedor; por
defecto, `OPENAI_MODEL` (gpt-4o-mini) para OpenAI, `claude-opus-5-5` para
Anthropic y `grok-4` para Grok. OpenAI y Grok van por su API de chat (la misma
para los dos); Anthropic, con su SDK oficial (`anthropic`) y salida JSON con
esquema. Sin clave, Reconocer avisa de que hay que ponerla:
`GET /recognize/status` dice si el usuario tiene una y de que proveedor.

Probado con una captura que imita la lista de Shazam, con cuatro canciones,
acentos, y una cabecera que dice "3 canciones" para ver si el modelo cuenta lo
que ve o se cree el texto. Los cuatro modelos probados acertaron:

| modelo | tiempo | resultado |
| --- | --- | --- |
| gpt-4o-mini | 2,6 s | 4 de 4 |
| gpt-4.1-mini | 2,2 s | 4 de 4 |
| gpt-5-mini | 5,5 s | 4 de 4 |
| gpt-5-nano | 4,9 s | 4 de 4 |

Se deja `gpt-4o-mini` por defecto, que es el mas barato. Si con capturas reales
se atasca, subir a `gpt-4.1-mini` o `gpt-5-mini` es cambiar una linea del `.env`.

**Cuidado al cambiar cualquier variable del `.env`**: `docker compose restart`
reutiliza el contenedor con su entorno anterior y no la lee. Hay que recrearlo:

```bash
docker compose -f docker-compose.prod.yml up -d --force-recreate backend
```

## Fichas de artista

Al descargar una cancion se crea sola la ficha de su artista y se rellena
consultando dos fuentes:

- **MusicBrainz** aporta pais, anos de actividad, tipo (grupo o persona) y las
  relaciones entre artistas, que es lo interesante: "Robbie Williams fue
  miembro de Take That".
- **Wikipedia** aporta la biografia en prosa. Se llega a ella por el enlace a
  Wikidata que MusicBrainz ya guarda, que acierta mas que buscar por nombre.

El buscador de MusicBrainz devuelve 503 con frecuencia. Cuando pasa, el
identificador del artista se resuelve por **Wikidata** (que guarda el mismo id
en su propiedad P434) y los datos se leen del lookup directo de MusicBrainz,
que si es estable. Se respeta el limite de una peticion por segundo.

**La foto sale de Wikipedia**, de la misma respuesta que ya trae la biografia,
asi que no cuesta una peticion extra. Se guarda la URL de la miniatura, no la
imagen: es publica y no tiene sentido duplicarla en el disco. Si Wikipedia no
tiene foto, se puede pegar una URL a mano desde la ficha. Para rellenar las
fichas antiguas de una vez:

```bash
docker compose exec backend python -m app.cli.refresh_artists
```

**Desde la ficha se puede seguir descubriendo.** MusicBrainz devuelve una
veintena de enlaces por artista (VIAF, IMDb, songkick...); se guardan solo los
que llevan a mas musica suya o a comprarsela: Bandcamp, su web, SoundCloud,
YouTube, Spotify, Discogs y Last.fm. Ademas hay un boton que busca mas temas
suyos en YouTube y marca los que ya tienes.

Un enlace de Bandcamp se puede pegar directamente en "Desde un enlace": yt-dlp
tiene extractor para Bandcamp, asi que la ingesta no es solo de YouTube.

**Cuando las bases musicales no llegan, se mira el canal de YouTube.**
MusicBrainz y Wikipedia documentan artistas publicados, no a quien monta un
mashup, un edit o una transicion y lo sube a su canal. Pero ese canal si existe
y tiene nombre, avatar y suscriptores, que es justo lo que falta en esas fichas.
Se usa en dos casos: cuando las fuentes no conocen al artista (la ficha queda
marcada como datos del canal) y cuando si lo conocen pero no hay foto, que pasa
mucho con artistas sin articulo en Wikipedia (ahi solo tapa ese hueco y los
datos siguen siendo de MusicBrainz).

De 43 fichas: 34 con foto, 22 de canales y 12 de Wikipedia. Las 9 restantes son
canales que ni siquiera tienen avatar propio.

**Las caratulas de las canciones** se deducen del id del video de YouTube, asi
que tampoco hay nada que guardar. Los ficheros subidos por el usuario no tienen.

Las relaciones guardan el nombre del otro artista aunque no este en la
biblioteca; cuando mas adelante aparece, la relacion pasa a ser un enlace
navegable en los dos sentidos.

**Editar una ficha a mano la marca como `manual`** y el enriquecido automatico
deja de pisarla. Desde la ficha se puede forzar el rehacer si se quiere volver a
los datos externos.

Para las canciones que ya estaban antes de existir este modulo:

```bash
docker compose exec backend python -m app.cli.link_artists
```

Crea las fichas que falten y las enriquece. Es idempotente.

## Si YouTube empieza a bloquear las descargas

Es el riesgo conocido de yt-dlp. Dos palancas, por orden:

1. Actualizar yt-dlp: `docker compose build --no-cache backend`. La mayoria de
   los bloqueos se arreglan solo con esto.
2. Si pide verificacion ("Sign in to confirm you're not a bot"), exporta las
   cookies de tu navegador a un fichero, montalo en el contenedor y apunta
   `YTDLP_COOKIES_FILE` a su ruta.

## Estructura

```
backend/    FastAPI, SQLAlchemy, Alembic, pytest
frontend/   Vite + React + TypeScript
docker/     scripts de inicializacion de MariaDB
```

## Notas para el despliegue (fase posterior)

- El `Dockerfile` del frontend ya tiene la fase `prod` (build estatico + nginx).
  Para usarla: `docker build --target prod ./frontend`, o un compose de
  produccion que apunte a ese target. Su `nginx.conf` replica el proxy `/api`
  del dev server, asi que el esquema de un solo puerto se mantiene igual.
- `TRUST_PROXY_HEADERS=true` (ya activo) hace que el rate limiting use la IP de
  `X-Forwarded-For`, que es la que anade el proxy del frontend.
- `CORS_ORIGINS` solo hace falta si algun dia sirves la API en un dominio
  distinto al del frontend.

## Mini App de Telegram

La web se puede abrir dentro de Telegram, en el chat de un bot, sin escribir la
contrasena: Telegram le pasa a la pagina quien la abre, firmado con el token
del bot, y el servidor comprueba esa firma (`POST /auth/telegram`).

Para activarla:

1. En Telegram, con @BotFather: `/newbot`. El token y el nombre del bot van en
   `.env` (`TELEGRAM_BOT_TOKEN`, `TELEGRAM_BOT_USERNAME`).
2. Tambien en @BotFather: `/mybots` > el bot > Bot Settings > Configure Mini
   App > Enable Mini App, con la direccion `https://djlib.enguillem.es/tg`.
3. Desplegar y ejecutar una vez
   `docker compose -f docker-compose.prod.yml exec backend python -m app.cli.telegram_setup`,
   que comprueba el token y pone en el chat el boton que abre la app.

Igual que con Google, Telegram no da de alta a nadie: cada usuario vincula su
Telegram desde **Mi cuenta**, con un enlace `t.me/<bot>?startapp=<codigo>` que
vale una sola vez y caduca a los diez minutos. Un Telegram abre una sola cuenta.
Los datos firmados caducan a las 24 horas, y los intentos fallidos cuentan para
el mismo limite que el login.

Solo `/tg` se deja embeber en un iframe, y solo desde `web.telegram.org`
(Telegram Web); el resto de la web sigue con `X-Frame-Options: SAMEORIGIN`.

## App para Android y Android Auto

En `android/` hay una app nativa (Kotlin, Jetpack Compose y Media3) para
escuchar las playlists en el movil y en el coche. No descarga musica ni
gestiona nada: eso sigue en la web. Usa la misma API y el mismo usuario.

- **El reproductor es un servicio** (`musica/ServicioMusica.kt`,
  `MediaLibraryService` de Media3): suena con la app cerrada y la pantalla
  apagada, y es lo que ven Android Auto, la pantalla de bloqueo, la
  notificacion y los botones del volante o de los auriculares.
- **Android Auto** recorre un catalogo con dos pestañas: *Sonando* (la cola) y
  *Playlists* (las propias y las compartidas). Al elegir una cancion suena su
  playlist entera desde ella. Tiene busqueda (la lupa) y voz: "Ok Google, pon
  Que cabron en DJ Library" pone esa playlist; si no hay playlist con ese
  nombre, busca canciones en la biblioteca.
- **La cola es la de la web** (`/me/player`): al abrir la app o al subir al
  coche sigue por donde se dejo, y se guarda mientras suena.
- El audio se pide a `/tracks/{id}/file` con el token; el cliente HTTP lo
  renueva solo cuando caduca.

Se compila en Docker, sin instalar el SDK de Android:

```bash
android/compilar.sh                 # apk de depuracion
android/publicar.sh                 # apk firmado, a frontend/public/app/
docker compose -f docker-compose.prod.yml up -d --build frontend
```

El apk queda en `https://djlib.enguillem.es/app/djlibrary.apk`, con un enlace
e instrucciones en Mi cuenta. **La clave de firma** esta en
`android/keystore/` (fuera de git): sin ella no se pueden publicar
actualizaciones que se instalen encima de la app que ya tiene la gente, asi
que hay que guardarla con las copias de seguridad.

Para verla en el coche sin pasar por Google Play, Android Auto tiene que
aceptar "fuentes desconocidas" (en sus ajustes de desarrollador). Para probar
sin coche esta el Desktop Head Unit del SDK de Android.
