from functools import lru_cache
from urllib.parse import quote_plus

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Configuracion de la aplicacion, leida del entorno (.env)."""

    model_config = SettingsConfigDict(
        env_file=".env", env_file_encoding="utf-8", extra="ignore"
    )

    # --- Base de datos ---
    db_host: str = "db"
    db_port: int = 3306
    mariadb_database: str = "djlibrary"
    mariadb_user: str = "djlibrary"
    mariadb_password: str = ""

    # --- JWT ---
    # Sin valor por defecto a proposito: si falta, la app no arranca.
    jwt_secret_key: str
    jwt_algorithm: str = "HS256"
    access_token_expire_minutes: int = 15
    refresh_token_expire_days: int = 3650  # en la practica, no caduca

    # --- App ---
    cors_origins: str = ""
    # Prefijo con el que el proxy expone la API (para que /docs y /openapi.json
    # generen URLs correctas). Vacio si se accede al backend directamente.
    api_root_path: str = ""
    min_password_length: int = 10
    login_rate_limit_attempts: int = 5
    login_rate_limit_window_seconds: int = 300
    trust_proxy_headers: bool = False

    # --- Biblioteca musical ---
    music_dir: str = "/data/music"
    # yt-dlp puede tardar bastante con conexiones lentas o videos largos.
    download_timeout_seconds: int = 900
    # Tope duro para una URL concreta: descarta directos y albumes enteros.
    max_track_duration_seconds: int = 3600
    # Tope al elegir entre los resultados de una busqueda. El primer resultado
    # de YouTube para una consulta vaga suele ser un mix de una hora, asi que
    # se descartan los que no tienen duracion de cancion.
    max_song_duration_seconds: int = 900
    # Tandas de descarga en segundo plano: cuantas canciones a la vez. Cada
    # una es un yt-dlp; mas de dos y YouTube empieza a frenar.
    batch_workers: int = 2
    # Tareas al arrancar (recuperar descargas, hilos de tandas). Los tests lo
    # apagan: arrancarian contra la base de datos de verdad, no la de pruebas.
    startup_tasks_enabled: bool = True
    # Cuantos resultados se miran antes de elegir.
    search_candidates: int = 10
    # Buscando solo por artista se explora, no se busca algo concreto: conviene
    # ver mas para hacerse una idea de lo que hay.
    search_artist_candidates: int = 30
    # Que flujo se baja. Se guarda TAL CUAL, sin recodificar: YouTube sirve como
    # mucho unos 130 kbps con perdida, y volver a comprimirlo a mp3 320 solo
    # anade una segunda perdida y triplica el tamano sin anadir informacion.
    # Se prefiere m4a (AAC) sobre opus porque rekordbox, Serato y Mixxx lo leen
    # de forma nativa y opus les da problemas.
    ytdlp_format: str = "bestaudio[ext=m4a]/bestaudio/best"
    # Cookies exportadas del navegador, si YouTube empieza a pedir verificacion.
    ytdlp_cookies_file: str | None = None

    # --- Podcasts (canales de YouTube) ---
    # Vacio: dentro de la carpeta de la musica, que es el volumen que hay
    podcast_dir: str = ""
    # Al dar de alta un canal se bajan los mas nuevos
    podcast_initial_episodes: int = 5
    # Cuantos mas se listan cada vez que se pide "buscar mas"
    podcast_more_episodes: int = 20
    # Cada cuanto se mira si un canal ha publicado algo
    podcast_check_minutes: int = 30
    podcast_bitrate: str = "96K"
    # Una charla de tres horas tarda en bajar y en pasar a mp3
    podcast_timeout_seconds: int = 3600
    # Con menos que esto por oir, el episodio se da por escuchado
    podcast_listened_margin_seconds: int = 60

    # --- Deteccion de tempo ---
    bpm_analysis_enabled: bool = True
    # Horquilla en la que vive la musica de baile. Sirve para corregir los
    # errores de octava del detector (mitad o doble del tempo real).
    bpm_min: int = 70
    bpm_max: int = 180
    # Con los primeros minutos basta para determinar el tempo.
    bpm_analysis_seconds: int = 120
    bpm_timeout_seconds: int = 120

    @property
    def podcast_path(self) -> str:
        return self.podcast_dir or f"{self.music_dir.rstrip('/')}/podcasts"

    # --- Copia en mp3 ---
    # Al terminar cada descarga: asi bajarla del servidor no espera a ffmpeg
    mp3_on_download: bool = True

    # --- Forma de onda ---
    waveform_enabled: bool = True
    # Tramos de la onda: los mismos que tiene de ancho, mas o menos, la vista
    # general de un CDJ. Es lo que ocupa una fila de la biblioteca.
    waveform_bins: int = 400
    waveform_timeout_seconds: int = 120

    # --- Fichas de artista (MusicBrainz + Wikipedia) ---
    enrichment_enabled: bool = True
    musicbrainz_base_url: str = "https://musicbrainz.org/ws/2"
    # MusicBrainz exige un User-Agent identificable; sin el bloquea por IP.
    enrichment_user_agent: str = "DJLibrary/0.3 (self-hosted; https://github.com/canalenguillem/djlib)"
    enrichment_timeout_seconds: int = 15
    wikipedia_lang: str = "es"
    # Etiquetar las canciones con los generos de su artista al descargarlas.
    auto_style_tags: bool = True
    # Cuantos generos se convierten en etiqueta. Mas de tres empieza a ser
    # ruido: "latin", "latin pop", "latin urban" no anaden nada util.
    max_genres_per_artist: int = 3

    # Un wav de cuatro minutos ronda los 40 MB, y un aiff parecido: el tope
    # tiene que dar sitio a los formatos sin perdida que compra un DJ.
    upload_max_bytes: int = 200 * 1024 * 1024

    # --- Lectura de capturas de pantalla ---
    # La clave la pone cada usuario (OpenAI, Anthropic o Grok); esto es solo el
    # modelo de OpenAI por defecto, que tiene que tener vision.
    openai_model: str = "gpt-4o-mini"
    openai_timeout_seconds: int = 90
    screenshot_max_bytes: int = 20 * 1024 * 1024

    # --- Fragmentos para escuchar antes de descargar ---
    preview_seconds: int = 30
    # Se empieza pasado el minuto: las intros no dicen si la version es la buena.
    preview_start_seconds: int = 60
    preview_cache_files: int = 60

    # --- Entrar con Google ---
    # ID de cliente OAuth de tipo "Aplicacion web". Vacio desactiva el boton.
    google_client_id: str = ""
    google_timeout_seconds: int = 10

    # --- Mini App de Telegram ---
    # El token que da BotFather. Vacio desactiva entrar desde Telegram.
    telegram_bot_token: str = ""
    # El nombre del bot, sin la arroba: con el se montan los enlaces t.me
    telegram_bot_username: str = ""
    # La direccion publica que abre Telegram (la ruta /tg de la web)
    telegram_webapp_url: str = ""
    # Telegram firma los datos al abrir la app; pasado esto hay que reabrirla
    telegram_auth_max_age_seconds: int = 86400
    # Lo que dura el enlace para vincular una cuenta
    telegram_link_minutes: int = 10
    telegram_timeout_seconds: int = 15

    # --- Spotify ---
    spotify_client_id: str = ""
    spotify_client_secret: str = ""
    spotify_redirect_uri: str = ""
    spotify_timeout_seconds: int = 20
    # Cuantas reproducciones recientes se piden (el maximo de Spotify es 50).
    spotify_recent_limit: int = 50

    # --- Reconocimiento de audio ---
    recognition_provider: str = ""  # "audd" | vacio = desactivado
    recognition_api_key: str = ""
    recognition_timeout_seconds: int = 45
    # Un fragmento de 15 s en opus ronda los 100 KB; el tope deja margen de
    # sobra y corta subidas absurdas antes de gastar una peticion de AudD.
    recognition_max_upload_bytes: int = 10 * 1024 * 1024

    # --- Seed ---
    seed_admin_username: str = "enguillem"
    seed_admin_email: str | None = None
    seed_admin_password: str | None = None

    def database_url(self, database: str | None = None) -> str:
        name = database or self.mariadb_database
        return (
            f"mysql+pymysql://{quote_plus(self.mariadb_user)}:"
            f"{quote_plus(self.mariadb_password)}@{self.db_host}:{self.db_port}/"
            f"{name}?charset=utf8mb4"
        )

    @property
    def test_database_url(self) -> str:
        return self.database_url(f"{self.mariadb_database}_test")

    @property
    def spotify_return_url(self) -> str:
        """A donde vuelve el navegador tras autorizar en Spotify.

        Se deduce de la redirect URI para no tener que configurar dos cosas que
        siempre apuntan al mismo sitio.
        """
        base = self.spotify_redirect_uri.split("/api/spotify/callback")[0]
        return f"{base}/fuentes/spotify" if base else "/fuentes/spotify"

    @property
    def cors_origin_list(self) -> list[str]:
        return [o.strip() for o in self.cors_origins.split(",") if o.strip()]


@lru_cache
def get_settings() -> Settings:
    return Settings()  # type: ignore[call-arg]


settings = get_settings()
