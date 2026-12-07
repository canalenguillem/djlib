from fastapi import APIRouter, HTTPException, Request, Response, status
from sqlalchemy.exc import IntegrityError

from app.api.deps import CurrentUser, DbSession
from app.core.config import settings
from app.core.rate_limit import client_ip, login_rate_limiter
from app.core.security import (
    create_access_token,
    create_app_login_code,
    redeem_app_login_code,
    verify_password,
)
from app.core.time import utcnow
from app.schemas.auth import (
    AppLoginCode,
    AppLoginRequest,
    AuthConfig,
    GoogleAppLoginRequest,
    GoogleLoginRequest,
    LoginRequest,
    RefreshRequest,
    TelegramLink,
    TelegramLoginRequest,
    TokenPair,
)
from app.schemas.user import EmailUpdate, PasswordChange, UserOut
from app.services import google_auth, telegram_auth, user_service
from app.services.user_service import PasswordPolicyError

router = APIRouter(prefix="/auth", tags=["auth"])

INVALID_CREDENTIALS = HTTPException(
    status_code=status.HTTP_401_UNAUTHORIZED,
    detail="Usuario o contrasena incorrectos.",
)


def _issue_pair(db, user) -> TokenPair:
    access_token, expires_in = create_access_token(user.id, user.role.value)
    refresh_token = user_service.issue_refresh_token(db, user)
    return TokenPair(
        access_token=access_token, refresh_token=refresh_token, expires_in=expires_in
    )


def _check_rate_limit(ip: str) -> None:
    retry_after = login_rate_limiter.retry_after(ip)
    if retry_after is not None:
        raise HTTPException(
            status_code=status.HTTP_429_TOO_MANY_REQUESTS,
            detail="Demasiados intentos fallidos. Prueba de nuevo mas tarde.",
            headers={"Retry-After": str(retry_after)},
        )


@router.get("/config", response_model=AuthConfig)
def auth_config() -> AuthConfig:
    # El ID de cliente es publico: va en la pagina de login de todas formas
    return AuthConfig(
        google_client_id=settings.google_client_id or None,
        telegram_bot=settings.telegram_bot_username if telegram_auth.configurado() else None,
    )


@router.post("/login", response_model=TokenPair)
def login(payload: LoginRequest, request: Request, db: DbSession) -> TokenPair:
    ip = client_ip(request)
    _check_rate_limit(ip)

    user = user_service.authenticate(db, payload.username, payload.password)
    if user is None:
        login_rate_limiter.register_failure(ip)
        raise INVALID_CREDENTIALS

    login_rate_limiter.reset(ip)
    user.last_login_at = utcnow()
    tokens = _issue_pair(db, user)
    db.commit()
    return tokens


PENDIENTE = (
    "Tu cuenta esta pendiente de aprobacion. Pide al administrador que te de acceso."
)


def _google_user(credential: str, request: Request, db):
    """El usuario activo de un ID token de Google, o el error que toque."""
    ip = client_ip(request)
    _check_rate_limit(ip)
    try:
        email = google_auth.verify_id_token(credential)
    except google_auth.GoogleAuthError as exc:
        login_rate_limiter.register_failure(ip)
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=str(exc)) from exc

    user = user_service.get_by_email(db, email)
    if user is None:
        user = user_service.create_pending_from_google(db, email)
        db.commit()
    if not user.is_active:
        # Lo mismo para pendientes que para desactivados: no se dice cual es
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=PENDIENTE)
    login_rate_limiter.reset(ip)
    return user


@router.post("/google", response_model=TokenPair)
def login_google(payload: GoogleLoginRequest, request: Request, db: DbSession) -> TokenPair:
    user = _google_user(payload.credential, request, db)
    user.last_login_at = utcnow()
    tokens = _issue_pair(db, user)
    db.commit()
    return tokens


@router.post("/google/app", response_model=AppLoginCode)
def login_google_app(
    payload: GoogleAppLoginRequest, request: Request, db: DbSession
) -> AppLoginCode:
    """Entrar con Google desde la app movil: la app abre el navegador, aqui se
    comprueba la cuenta de Google y se devuelve un codigo que el navegador le
    pasa a la app. La sesion se la da /auth/app, y solo a quien tenga el
    secreto del reto."""
    user = _google_user(payload.credential, request, db)
    return AppLoginCode(code=create_app_login_code(user.id, payload.challenge))


@router.post("/app", response_model=TokenPair)
def login_app(payload: AppLoginRequest, request: Request, db: DbSession) -> TokenPair:
    ip = client_ip(request)
    _check_rate_limit(ip)
    user_id = redeem_app_login_code(payload.code, payload.verifier)
    user = user_service.get_by_id(db, user_id) if user_id is not None else None
    if user is None:
        login_rate_limiter.register_failure(ip)
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="El codigo para entrar ha caducado. Vuelve a pulsar Entrar con Google.",
        )
    if not user.is_active:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail=PENDIENTE)
    user.last_login_at = utcnow()
    tokens = _issue_pair(db, user)
    db.commit()
    return tokens


@router.post("/telegram", response_model=TokenPair)
def login_telegram(payload: TelegramLoginRequest, request: Request, db: DbSession) -> TokenPair:
    """Entra quien abre la Mini App. Si llega por el enlace de vincular, antes
    se le asocia la cuenta que lo pidio."""
    ip = client_ip(request)
    _check_rate_limit(ip)
    try:
        datos = telegram_auth.verify_init_data(payload.init_data)
    except telegram_auth.TelegramAuthError as exc:
        login_rate_limiter.register_failure(ip)
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail=str(exc)) from exc

    vinculado = None
    if datos.start_param:
        vinculado = telegram_auth.redeem_link_code(db, datos.start_param, datos.telegram_id)
        # Tambien si no valia: un codigo caducado se borra al intentarlo
        db.commit()
    user = vinculado or telegram_auth.get_by_telegram_id(db, datos.telegram_id)
    if user is None:
        if datos.start_param:
            # Probar codigos al azar cuenta como intento fallido
            login_rate_limiter.register_failure(ip)
            detalle = (
                "El enlace para vincular ha caducado o ya se uso. "
                "Pide otro en la web, en Mi cuenta."
            )
        else:
            detalle = (
                "Este Telegram no esta vinculado a ninguna cuenta. "
                "Entra en la web, ve a Mi cuenta y pulsa Vincular con Telegram."
            )
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail=detalle)
    if not user.is_active:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Tu cuenta esta pendiente de aprobacion. Pide al administrador que te de acceso.",
        )

    login_rate_limiter.reset(ip)
    user.last_login_at = utcnow()
    tokens = _issue_pair(db, user)
    db.commit()
    return tokens


@router.post("/me/telegram", response_model=TelegramLink)
def telegram_link(current_user: CurrentUser, db: DbSession) -> TelegramLink:
    """Enlace de un solo uso: quien lo abra en Telegram queda vinculado a esta cuenta."""
    if not telegram_auth.configurado():
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Entrar con Telegram no esta configurado.",
        )
    codigo = telegram_auth.issue_link_code(current_user)
    db.commit()
    return TelegramLink(
        url=telegram_auth.link_url(codigo),
        expires_in=settings.telegram_link_minutes * 60,
    )


@router.delete("/me/telegram", response_model=UserOut)
def telegram_unlink(current_user: CurrentUser, db: DbSession) -> UserOut:
    telegram_auth.unlink(current_user)
    db.commit()
    db.refresh(current_user)
    return UserOut.model_validate(current_user)


@router.post("/refresh", response_model=TokenPair)
def refresh(payload: RefreshRequest, db: DbSession) -> TokenPair:
    token = user_service.get_refresh_token(db, payload.refresh_token)
    if token is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED, detail="Refresh token no valido."
        )

    if not token.is_usable():
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Sesion expirada. Vuelve a iniciar sesion.",
        )

    user = token.user
    if not user.is_active:
        user_service.revoke_all_refresh_tokens(db, user)
        db.commit()
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED, detail="Usuario desactivado."
        )

    # La sesion no caduca mientras se use: el mismo token sigue valiendo y cada
    # renovacion le alarga el plazo. Antes se cambiaba por otro en cada
    # renovacion, y si la respuesta se perdia por el camino (movil sin
    # cobertura, dos pestañas a la vez) el cliente se quedaba con uno gastado
    # y habia que volver a entrar. Se cierra al salir, al cambiar la contraseña
    # o al desactivar el usuario.
    user_service.extend_refresh_token(token)
    access_token, expires_in = create_access_token(user.id, user.role.value)
    db.commit()
    return TokenPair(
        access_token=access_token, refresh_token=payload.refresh_token, expires_in=expires_in
    )


@router.post("/logout", status_code=status.HTTP_204_NO_CONTENT)
def logout(payload: RefreshRequest, db: DbSession) -> Response:
    token = user_service.get_refresh_token(db, payload.refresh_token)
    if token is not None:
        user_service.revoke_refresh_token(token)
        db.commit()
    # Siempre 204: cerrar sesion nunca debe fallar en el cliente.
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/me", response_model=UserOut)
def read_me(current_user: CurrentUser) -> UserOut:
    return UserOut.model_validate(current_user)


@router.patch("/me/password", response_model=TokenPair)
def change_my_password(
    payload: PasswordChange, current_user: CurrentUser, db: DbSession
) -> TokenPair:
    if not verify_password(payload.current_password, current_user.password_hash):
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="La contrasena actual no es correcta.",
        )
    if payload.new_password == payload.current_password:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail="La nueva contrasena debe ser distinta de la actual.",
        )
    try:
        user_service.change_password(db, current_user, payload.new_password)
    except PasswordPolicyError as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)
        ) from exc

    # El cambio revoca las sesiones anteriores; devolvemos un par nuevo para
    # que la sesion actual siga viva sin obligar a volver a hacer login.
    tokens = _issue_pair(db, current_user)
    db.commit()
    return tokens


@router.patch("/me/email", response_model=UserOut)
def update_my_email(
    payload: EmailUpdate, current_user: CurrentUser, db: DbSession
) -> UserOut:
    current_user.email = payload.email or None
    current_user.updated_at = utcnow()
    try:
        db.commit()
    except IntegrityError as exc:
        db.rollback()
        raise HTTPException(
            status_code=status.HTTP_409_CONFLICT,
            detail="Ese email ya esta en uso por otro usuario.",
        ) from exc
    db.refresh(current_user)
    return UserOut.model_validate(current_user)
