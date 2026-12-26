"""Who is asking, from the key alone. The server's key opens the owner's profile; friends have their own keys
(musiclite.py).
(Inside Karu, the house assistant, its own users.py is used in place of this one.)
"""
import contextvars, os, secrets, threading
import config
from fastapi import Depends, Header, HTTPException, Request

OWNER = "owner"
USERS = {OWNER: config.OWNER}
TOKEN_FILE = config.data("token")


def _owner_token():
    try:
        with open(TOKEN_FILE) as f: return f.read().strip()
    except FileNotFoundError: return ""


def from_token(tok):
    """"owner" for the server's own key (data/token), else None."""
    tok, own = (tok or "").strip(), _owner_token()
    return OWNER if tok and own and secrets.compare_digest(tok.encode(), own.encode()) else None


def seen(uid, request=None): pass   # (Karu notes who is connected)


def thread(target, *args, name=None):
    """A daemon thread that keeps this request's context."""
    ctx = contextvars.copy_context()
    t = threading.Thread(target=ctx.run, args=(target, *args), daemon=True, name=name); t.start(); return t


def member(request: Request, authorization: str = Header(""), x_token: str = Header("")):
    """The server's own key -> {"id", "name"}; 401 otherwise."""
    uid = from_token(x_token or authorization.removeprefix("Bearer "))
    if not uid: raise HTTPException(401, "bad token")
    return {"id": uid, "name": USERS[uid]}
