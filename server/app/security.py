"""Password, opaque-token, and CSRF security primitives."""

from __future__ import annotations

import hashlib
import hmac

from argon2 import PasswordHasher
from argon2.exceptions import InvalidHashError, VerificationError, VerifyMismatchError

_password_hasher = PasswordHasher()


def hash_password(password: str) -> str:
    """Return an Argon2id hash for a password."""
    return _password_hasher.hash(password)


def verify_password(password: str, password_hash: str) -> bool:
    """Safely return whether a password matches an Argon2id hash."""
    try:
        return _password_hasher.verify(password_hash, password)
    except (InvalidHashError, VerificationError, VerifyMismatchError):
        return False


def hash_session_token(token: str) -> str:
    """Produce the fixed-length database representation of an opaque token."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def build_csrf_token(session_token: str, secret: str) -> str:
    """Derive a deterministic CSRF value tied to one opaque session token."""
    return hmac.new(secret.encode("utf-8"), session_token.encode("utf-8"), hashlib.sha256).hexdigest()
