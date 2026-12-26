"""Karu Music's server. ../venv/bin/uvicorn app:app --host 127.0.0.1 --port 8710 --no-proxy-headers

(--no-proxy-headers: address.py reads X-Forwarded-For itself, to tell the internet from home; uvicorn must not rewrite it.)
"""
import os, sys
import config, users
from fastapi import Depends, FastAPI
from fastapi.responses import FileResponse, RedirectResponse
import music, musiclite

if not users._owner_token(): sys.exit(f"No key yet: run ./install.sh, or put a long random word in {users.TOKEN_FILE}")
app = FastAPI(title="Karu Music", docs_url=None, redoc_url=None, openapi_url=None)
musiclite.configure(users._owner_token())
app.include_router(musiclite.public)                                              # the app: every route checks its own key
app.include_router(musiclite.protected, dependencies=[Depends(users.member)])     # the friends page's: the owner only
app.include_router(music.public)                                                  # signed audio links

@app.get("/")
def home(): return RedirectResponse("/lite/web/")

@app.get("/friends")
def friends(): return FileResponse(os.path.join(os.path.dirname(os.path.abspath(__file__)), "friends.html"), headers={"Cache-Control": "no-cache"})
