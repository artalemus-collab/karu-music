"""Karu Music (the light app): the music side of Karu on its own, for a friend's phone, with a profile each.

Each profile has a name and its own token (the owner's is Karu's own token). Behind it: its own queue, its own taste
record (music.py's PROFILE: skips, full plays, likes, downgrades, dislikes; they lean what it picks next) and its own
likes. The library is the same Navidrome. The phone plays the audio itself (signed links, as music.py's media route)
and only tells the server what happened. A friend's token reaches /lite/v1/* only: no Karu, no playlists of the
owner's, no home.

    Owner (Karu's token):  GET/POST /music/users, POST /music/users/{id}/token, DELETE /music/users/{id}
    The app (a profile's token in X-Token):  /lite/v1/me, /state, /cmd, /library/*, /likes, /taste, /lyrics
    No token:  /lite/media/* (signed links), /lite/app/version, /lite/app/karu-music.apk

On the internet: Tailscale Funnel forwards https://<your-server>.ts.net/lite/ here (and nothing else of Karu), so
friends need no Tailscale. What guards it: each profile's key is 256 random bits (kept hashed, compared in constant
time), sent in a header over HTTPS, never in a link; an address that gets the key wrong FAIL_MAX times in FAIL_WINDOW
is shut out for BAN_S; every refusal is logged with its address; Karu's own token (the master key to everything) is
refused when it comes through Funnel -- The owner's phone uses a music-only key like everyone else ("app invite").
"""
import os, json, time, hashlib, secrets, threading, contextvars, random, logging
import config
from fastapi import APIRouter, HTTPException, Header, Request, Depends
import music, users
from music import NavidromeError
from starlette.requests import ClientDisconnect

protected = APIRouter()   # api.py adds the owner's token dependency
log = logging.getLogger("uvicorn.error")

# ---------------- who's asking, from where; shutting out guessers ----------------
PUBLIC_URL = config.PUBLIC_URL   # Funnel: /lite/ only
PROXIES = config.PROXIES     # tailscale serve/Funnel connect from the server itself
FAIL_MAX, FAIL_WINDOW, BAN_S = 8, 900, 3600
_fails, _banned = {}, {}                           # address -> [times], address -> until
_flock = threading.Lock()
WHERE = contextvars.ContextVar("lite_where", default=("", False))   # (address, came through a proxy)
HOUSE_ASK = contextvars.ContextVar("lite_house", default=False)       # X-House: 1, the dashboard's Karu Music (see HOUSE below)

from address import where as _address

async def gate(request: Request):
    """Every /lite request: shut-out addresses get 429; notes where it came from for who()."""
    ip, proxied = _address(request)
    WHERE.set((ip, proxied))
    HOUSE_ASK.set(request.headers.get("x-house") == "1")
    with _flock: until = _banned.get(ip, 0)
    if until > time.time(): raise HTTPException(429, "too many wrong keys from here: try again later")

def _failed(why):
    ip, proxied = WHERE.get()
    log.warning("karu music: refused (%s) from %s%s", why, ip or "?", " via funnel" if proxied else "")
    if not ip or ip == "proxy": time.sleep(1); return   # no address to hold it against: just slow it down
    now = time.time()
    with _flock:
        f = [t for t in _fails.get(ip, []) if now - t < FAIL_WINDOW] + [now]
        _fails[ip] = f
        if len(f) >= FAIL_MAX:
            _banned[ip] = now + BAN_S; _fails.pop(ip, None)
            log.warning("karu music: %s shut out for %d min after %d wrong keys", ip, BAN_S // 60, len(f))

public = APIRouter(dependencies=[Depends(gate)])   # these check a profile's token themselves

OWNER = "owner"   # Karu's own token opens the owner's profile; the dashboard is "home" (taste id ""), the iPhone app "partner"
DEVICES = {i: n for i, n in users.USERS.items() if i in ("owner", "partner")}   # profiles of Karu's own apps: no token of their own (they use Karu's, with X-Profile)
MAX_USERS = 12
_ulock = threading.Lock()
def music_disk(): return config.path("music")   # where the songs end up

def _hash(tok): return hashlib.sha256(tok.encode()).hexdigest()

def _users():
    try:
        with open(music.USERS_FILE) as f: us = json.load(f)
    except (FileNotFoundError, ValueError): us = {}
    for i, n in DEVICES.items():   # always there
        us.setdefault(i, {"name": n, "device": True, "hash": "-", "created": 0})
    return us

def _save(u):
    os.makedirs(os.path.dirname(music.USERS_FILE), exist_ok=True)
    tmp = music.USERS_FILE + ".tmp"
    with open(tmp, "w") as f: json.dump(u, f, indent=1)
    os.chmod(tmp, 0o600); os.replace(tmp, music.USERS_FILE)

OWNER_TOKEN = {"v": ""}   # api.py hands over Karu's token: it opens the owner's profile in the app too
def configure(owner_token): OWNER_TOKEN["v"] = owner_token

def who(x_token: str = Header("")):
    """The profile behind a token: {"id", "name", "taste"} (taste "" = the owner's record); 401 for none.
    Karu's own token works only from the tailnet; Karu's apps' profiles (owner, partner) may also have a music-only key."""
    if HOUSE_ASK.get():   # the dashboard's Karu Music: any Karu user (the owner, the partner, Home) plays the house player, from the tailnet only
        if WHERE.get()[1]:
            _failed("the house player through funnel")
            raise HTTPException(401, "The house player only works at home")
        if not x_token or not users.from_token(x_token):
            _failed("the house player without a Karu key"); raise HTTPException(401, "bad token")
        return dict(HOUSE_USER)
    if x_token and OWNER_TOKEN["v"] and secrets.compare_digest(x_token.encode(), OWNER_TOKEN["v"].encode()):
        if WHERE.get()[1]:
            _failed("Karu's own token through funnel")
            raise HTTPException(401, "Karu's own key doesn't work from the internet: make an app invite for this phone")
        return {"id": OWNER, "name": config.OWNER, "taste": OWNER}
    h = _hash(x_token or "-")
    for uid, u in _users().items():
        key = u.get("app_hash") if u.get("device") else u.get("hash")
        if key and not u.get("off") and secrets.compare_digest(h, key): return {"id": uid, "name": u["name"], "taste": uid}
    _failed("no token" if not x_token else "wrong token")
    raise HTTPException(401, "bad token")

# ---------------- profiles (owner) ----------------
@protected.get("/music/users")
def users_list():
    home = {"id": "home", "name": "Home (the dashboard)", "device": True, "off": False, "taste": _summary("")}
    return [home] + [{"id": i, "name": u["name"], "created": u.get("created"), "off": bool(u.get("off")), "device": bool(u.get("device")),
                      "app_key": bool(u.get("app_hash")), "taste": _summary(i)} for i, u in _users().items()]

@protected.post("/music/users")
def users_new(body: dict):
    name = str(body.get("name", "")).strip()[:30]
    if not name: raise HTTPException(400, "give a name")
    with _ulock:
        us = _users()
        if len(us) >= MAX_USERS: raise HTTPException(400, f"{MAX_USERS} profiles at most")
        if any(u["name"].lower() == name.lower() for u in us.values()) or name.lower() == "home": raise HTTPException(400, "that name is taken")
        uid = secrets.token_hex(4); tok = secrets.token_urlsafe(32)
        us[uid] = {"name": name, "hash": _hash(tok), "created": int(time.time())}
        _save(us)
    return {"id": uid, "name": name, "token": tok}   # the token is shown this once

@protected.post("/music/users/{uid}/token")
def users_retoken(uid: str):
    with _ulock:
        us = _users()
        if uid not in us: raise HTTPException(404)
        tok = secrets.token_urlsafe(32)
        us[uid]["app_hash" if us[uid].get("device") else "hash"] = _hash(tok); us[uid].pop("off", None); _save(us)
    PLAYERS.pop(uid, None)
    return {"id": uid, "name": us[uid]["name"], "token": tok}

@protected.get("/music/invite-base")
def invite_base():
    """Where friends' apps reach the server from anywhere (the users page writes the invites with it)."""
    return {"public": PUBLIC_URL, "apk": PUBLIC_URL + "/lite/app/karu-music.apk"}

@protected.delete("/music/users/{uid}/app")
def users_app_off(uid: str):
    """Stops a Karu app profile's music-only key (its taste stays)."""
    with _ulock:
        us = _users()
        if uid not in us or not us[uid].get("device"): raise HTTPException(404)
        us[uid].pop("app_hash", None); _save(us)
    return {"ok": True}

@protected.delete("/music/users/{uid}")
def users_off(uid: str):
    """Switches a profile off (its token stops working); its taste file stays. Nothing is deleted."""
    with _ulock:
        us = _users()
        if uid not in us or us[uid].get("device"): raise HTTPException(404)
        us[uid]["off"] = True; _save(us)
    PLAYERS.pop(uid, None)
    return {"ok": True}

# ---------------- one player per profile ----------------
PLAYERS = {}
_plock = threading.Lock()
EXTEND_AT = 2

def _player(u):
    if u["id"] == HOUSE_USER["id"]: return HOUSE
    with _plock:
        return PLAYERS.setdefault(u["id"], {"queue": [], "index": -1, "seq": 0, "rev": 0, "source": "", "started": 0.0, "L": threading.Lock(),
                                           "extending": False})

def _enter(u):
    music.PROFILE.set(u["taste"])
    return _player(u)

def _cur(p): return p["queue"][p["index"]] if 0 <= p["index"] < len(p["queue"]) else None

# ---------------- the house: the dashboard's Karu Music is the house player ----------------
# The dashboard shows Karu Music in a window (shell.js) and that window is the house's speaker: its profile, "home"
# (taste "", the house's own record, as music.TASTE_OF), plays music.py's one player -- the queue voice commands,
# automations, the phone app's remote and the dashboard's music card all act on. So _House makes music.S look like
# a profile's player to the code here: the same lock (music.L), the source as text (music.py keeps a dict), and
# "playing" kept true when a song starts (music.py's pause/volume stay its own: house_cmd()).
HOUSE_USER = {"id": "home", "name": "Home", "taste": music.TASTE_OF["home"], "house": True}
class _House:
    def __init__(self): self.extending = False
    def __getitem__(self, k):
        if k == "L": return music.L
        if k == "extending": return self.extending
        if k == "source":
            src = music.S.get("source")
            return src.get("label", "") if isinstance(src, dict) else (src or "")
        return music.S[k]
    def __setitem__(self, k, v):
        if k == "extending": self.extending = v
        elif k == "source": music.S["source"] = music._src("search", v) if v else None
        else: music.S[k] = v
HOUSE = _House()
HOUSE_CMDS = {"pause", "resume", "toggle", "playany", "volume", "favourites", "now"}   # music.py's own: what the house speaker follows

def _house_after(before_seq, before_q):
    """After a Karu Music command on the house player: a new song plays (music.py's "playing"), a new queue is new (qid)."""
    with music.L:
        if music.S["seq"] != before_seq and music.S["index"] >= 0: music.S["playing"] = True
        if music.S["queue"] is not before_q: music.S["qid"] = secrets.token_hex(4)

def _house_state(st, speaker=False):
    """_state() plus what the house speaker follows: play or pause, and the volume (both music.py's)."""
    if speaker: music.S["seen"] = time.time()   # a speaker is there (music.player_online); a remote (a phone's dashboard) isn't one
    return {**st, "playing": bool(music.S["playing"] and st.get("track")), "volume": music.S["volume"], "house": True}

def _bump(p, changed=False):
    p["rev"] += 1
    if changed: p["seq"] += 1; p["started"] = time.time()

def _from(songs, sid):
    """The songs starting at the one asked for (the ones before it go to the end)."""
    i = next((i for i, x in enumerate(songs) if x.get("id") == sid), -1) if sid else -1
    return songs[i:] + songs[:i] if i > 0 else songs

def _load(p, songs, label):
    p["queue"] = [music._track(s) for s in songs[:music.MAXQ]]; p["index"] = 0; p["source"] = label; _bump(p, True)

def _extend(p):
    """More of a similar style, leaning towards what this profile likes. Called outside p["L"]."""
    with p["L"]:
        seeds = list(p["queue"][max(0, p["index"] - 1):p["index"] + 1]); seen = {s["id"] for s in p["queue"]}
    pool = music.similar_pool(seeds, seen, music.EXTEND_ADD * 2)
    if not pool: return False
    pool = music._mixed(music.prefer(pool)) or pool
    with p["L"]:
        p["queue"] += [{**music._track(s), "auto": True} for s in pool]
        if len(p["queue"]) > music.MAXQ:
            drop = len(p["queue"]) - music.MAXQ; p["queue"] = p["queue"][drop:]; p["index"] -= drop
        _bump(p)
    return True

def _extend_later(p):
    with p["L"]:
        low = len(p["queue"]) - p["index"] - 1 <= EXTEND_AT and not p["extending"]
        if low: p["extending"] = True
    if low:
        ctx = contextvars.copy_context()   # the profile goes along
        def go():
            try: _extend(p)
            except NavidromeError: pass
            finally: p["extending"] = False
        threading.Thread(target=ctx.run, args=(go,), daemon=True).start()

def _state(p):
    with p["L"]:
        t = music.with_gain(_cur(p))
        up = [music.with_gain(x) for x in p["queue"][p["index"] + 1:p["index"] + 4]]
        liked = bool(t) and (t.get("liked") or t["id"] in music.taste()["likes"])
        return {"rev": p["rev"], "seq": p["seq"], "index": p["index"], "count": len(p["queue"]), "source": p["source"] + (" · similar" if t and t.get("auto") else ""),
                "track": t and {**t, "liked": liked, "stream": music.sign("stream", t["id"]), "coverUrl": music.sign("cover", t["cover"]) if t["cover"] else ""},
                "upnext": [{"title": x["title"], "artist": x["artist"], "album": x["album"], "id": x["id"],
                            "stream": music.sign("stream", x["id"]),   # so the apps can download it ahead (instant skips)
                            "gain": x.get("gain"), "peak": x.get("peak"),
                            "coverUrl": music.sign("cover", x["cover"]) if x["cover"] else ""} for x in up]}

def _say(p, text): return {"say": text, "state": _state(p)}

def _fresh_start(p):
    """Something to play for a profile that has nothing yet: a shuffle leaning to its taste."""
    songs = music._random_ok(100)
    if not songs: raise HTTPException(404, "the library looks empty")
    songs = music._mixed(music.prefer(songs)) or songs
    with p["L"]: _load(p, songs, "For you")

def _go(p, cmd, seq, note=True):
    """next / prev / ended: move along the queue, noting skips (early) and full plays."""
    with p["L"]:
        t = _cur(p)
        if not t: return "Nothing is playing."
        if cmd == "ended" and seq is not None and int(seq) != p["seq"]: return ""
        i = p["index"] + (-1 if cmd == "prev" else 1)
        early = cmd in ("next", "skip") and time.time() - p["started"] < music.SKIP_EARLY_S
    if cmd == "ended": music._note(t, "full")
    elif early and note: music._note(t, "skip")
    if cmd == "ended" or (cmd in ("next", "skip") and not early): _played(t)
    if i >= len(p["queue"]):
        _extend(p)
        with p["L"]:
            i = p["index"] + 1
            if i >= len(p["queue"]): return "I couldn't find more music to keep playing."
    with p["L"]: p["index"] = max(0, i); _bump(p, True); n = _cur(p)
    return f"{music._desc(n)}"

@public.post("/lite/v1/cmd")
def cmd(body: dict, x_token: str = Header("")):
    u = who(x_token)
    if not u.get("house"): return _cmd(u, body)
    music.PROFILE.set(u["taste"])
    c = str(body.get("cmd", "")).lower()
    try:
        if c in HOUSE_CMDS:
            say = music.command(c, value=body.get("value"), delta=body.get("delta"))
            return {"say": say, "state": _house_state(_state(HOUSE))}
        with music.L: seq, q = music.S["seq"], music.S["queue"]
        r = _cmd(u, body)
    except NavidromeError as e:
        raise HTTPException(502, str(e))
    _house_after(seq, q)
    return {**r, "state": _house_state(_state(HOUSE))}

def _cmd(u, body):
    p = _enter(u)
    if (PRESENCE.get(u["id"]) or {}).get("playing"): PRESENCE[u["id"]]["at"] = time.time()   # still playing
    c = str(body.get("cmd", "")).lower(); q = str(body.get("query", "")).strip()[:100]
    lid = TOGETHER.get(u["id"])
    if lid and c == "ended" and lid in PLAYERS:
        _copy_queue(p, lid, f"With {_people().get(lid, '?')}"); return _say(p, "")
    if lid and c not in ("love", "unlike", "ended"): TOGETHER.pop(u["id"], None)
    try:
        if c in ("play", "shuffle") and q:
            label, songs = music.find(q)
            if not songs: return _say(p, f'I couldn\'t find any music matching "{q}".')
            if c == "shuffle": random.shuffle(songs)
            with p["L"]: _load(p, songs, label)
            return _say(p, f"Playing {label}.")
        if c in ("play", "shuffle", "mix"):
            _fresh_start(p); return _say(p, "Playing a mix for you.")
        if c == "radio":
            with p["L"]: t = _cur(p)
            seed = None
            if body.get("id"): seed = music._sub("getSong", id=music._id(body.get("id")))["song"]
            elif q:
                _, found = music.find(q); seed = found[0] if found else None
            elif t: seed = t
            if not seed: radio_karu(p); return _say(p, "Radio Karu started.")
            pool = music.similar_pool([seed], {seed["id"]}, music.RADIO_SIZE + 20)
            pool = music._mixed(music.prefer(pool), music.RADIO_SIZE) or pool[:music.RADIO_SIZE]
            with p["L"]: _load(p, [seed] + pool, "Radio · like " + music._desc(music._track(seed)))
            return _say(p, "Radio started.")
        if c == "radio_karu":
            radio_karu(p); return _say(p, "Radio Karu started.")
        if c == "play_mix":
            label, songs, _ = mix(str(body.get("id", ""))[:40])
            if not songs: return _say(p, f"Nothing in {label or 'that mix'} yet.")
            if not body.get("ordered"): songs = music._mixed(songs[:300], 100) or songs
            if body.get("from") and not any(x["id"] == body["from"] for x in songs):
                songs = [x for x in mix(str(body.get("id", ""))[:40])[1] if x["id"] == body["from"]][:1] + songs
            songs = _from(songs, body.get("from"))
            with p["L"]: _load(p, [_nd(x) for x in songs], label)
            return _say(p, f"Playing {label}.")
        if c == "play_ask":
            name, songs = asked(u["id"], body.get("id"))
            if not songs: return _say(p, f"Nothing fits {name} in the library.")
            songs = _from(songs, body.get("from"))
            with p["L"]: _load(p, songs, name)
            return _say(p, f"Playing {name}.")
        if c == "play_list":
            pl = _open(str(body.get("id", "")), u)[2]
            if not pl["songs"]: return _say(p, f"{pl['name']} is empty.")
            songs = [_nd(x) for x in pl["songs"]]
            if body.get("shuffle"): random.shuffle(songs)
            songs = _from(songs, body.get("from"))
            with p["L"]: _load(p, songs, pl["name"])
            return _say(p, f"Playing {pl['name']}.")
        if c in ("jump", "remove"):
            i = int(body.get("index", -1))
            with p["L"]:
                if not 0 <= i < len(p["queue"]): raise HTTPException(400, "no such place in the queue")
                if c == "jump": p["index"] = i; _bump(p, True)
                elif i != p["index"]:
                    p["queue"].pop(i)
                    if i < p["index"]: p["index"] -= 1
                    _bump(p)
            if c == "jump": _extend_later(p)
            return _say(p, "Okay.")
        if c == "likes":
            songs = list(music.taste()["likes"].values())
            if not songs: return _say(p, "You haven't liked any songs yet.")
            random.shuffle(songs)
            with p["L"]: p["queue"] = songs[:music.MAXQ]; p["index"] = 0; p["source"] = "Your likes"; _bump(p, True)
            return _say(p, "Playing your likes.")
        if c in ("play_album", "play_artist", "play_song"):
            label, songs = music._songs_of(c[5:], music._id(body.get("id")))
            if not songs: return _say(p, f"{label} has no songs.")
            if body.get("shuffle"): random.shuffle(songs)
            songs = _from(songs, body.get("from"))
            with p["L"]: _load(p, songs, label)
            return _say(p, f"Playing {label}.")
        if c in ("queue_next", "queue_add"):
            label, songs = music._songs_of("song", music._id(body.get("id")))
            with p["L"]:
                if not _cur(p): _load(p, songs, label)
                else:
                    at = p["index"] + 1 if c == "queue_next" else len(p["queue"])
                    p["queue"].insert(at, music._track(songs[0])); p["queue"] = p["queue"][:music.MAXQ]; _bump(p)
            return _say(p, f"{label} {'plays next' if c == 'queue_next' else 'is in the queue'}.")
        if c in ("next", "skip", "prev", "ended"):
            say = _go(p, c, body.get("seq")); _extend_later(p); return _say(p, say)
        if c in ("love", "down", "dislike"):
            with p["L"]:
                t = _cur(p)
                if not t: return _say(p, "Nothing is playing.")
                fresh = not t.get("liked") and t["id"] not in music.taste()["likes"]
                if c == "love": t["liked"] = True; _bump(p)
            if c == "love":
                if fresh: music._note(t, "love"); _played(t)
                return _say(p, f"Liked {t['title']}.")
            music._note(t, c)
            say = _go(p, "skip", None, note=False); _extend_later(p)   # the mark is the downgrade/dislike, not also a skip
            return _say(p, ("Less of that. " if c == "down" else "Never again. ") + say)
        if c == "unlike":
            t = None
            with p["L"]: t = _cur(p)
            d = music.taste()
            if t and t["id"] in d["likes"]:
                with music._taste_lock:
                    d["likes"].pop(t["id"], None)
                    s = d["songs"].get(t["id"], {}); s["love"] = max(0, s.get("love", 0) - 1)
                    path = music._taste_path(); tmp = path + ".tmp"
                    with open(tmp, "w") as f: json.dump(d, f, ensure_ascii=False)
                    os.replace(tmp, path)
                with p["L"]: t.pop("liked", None); _bump(p)
            return _say(p, "Okay.")
    except NavidromeError as e:
        raise HTTPException(502, str(e))
    except (TypeError, ValueError):
        raise HTTPException(400, "bad value")
    raise HTTPException(400, "unknown command")

@public.get("/lite/v1/state")
def state(x_token: str = Header(""), speaker: int = 0):
    u = who(x_token); p = _enter(u)
    if u.get("house"): return _house_state(_state(p), bool(speaker))   # the house: an empty queue stays empty until someone asks (music.py extends it)
    if not p["queue"]:
        try: _fresh_start(p)
        except (NavidromeError, HTTPException): pass
    _extend_later(p)
    return _state(p)

@public.get("/lite/v1/me")
def me(x_token: str = Header("")):
    u = who(x_token); _enter(u)
    return {"id": u["id"], "name": u["name"], "owner": u["id"] == OWNER, "profile": u["id"], "taste": _summary(u["taste"]), "house": bool(u.get("house"))}

# ---------------- what it has learned ----------------
def _summary(uid):
    d = music.taste(uid)
    top = lambda r, f: sorted(r.values(), key=f, reverse=True)
    sc = lambda r: sum(music.WEIGHT[k] * r.get(k, 0) for k in music.WEIGHT)
    arts = [{"name": a.get("name", ""), "score": sc(a)} for a in top(d["artists"], sc)]
    return {"likes": len(d["likes"]), "songs": len(d["songs"]),
            "favourite_artists": [a for a in arts if a["score"] > 0][:8],
            "less_of": [a for a in reversed(arts) if a["score"] < 0][:5],
            "styles": sorted(({"style": k, "score": v} for k, v in d["styles"].items() if v), key=lambda x: -x["score"])[:8]}

@public.get("/lite/v1/taste")
def taste(x_token: str = Header("")):
    u = who(x_token); _enter(u)
    return _summary(u["taste"])

@public.post("/lite/v1/taste/reset")
def taste_reset(x_token: str = Header("")):
    """Forget everything learned for this profile (the file is moved aside, not deleted)."""
    u = who(x_token); _enter(u)
    with music._taste_lock:
        path = music._taste_path()
        if os.path.exists(path): os.replace(path, path + f".{int(time.time())}.old")
        if u["taste"]: music._taste_users.pop(u["taste"], None)
        else: music._taste["d"] = None
    PLAYERS.pop(u["id"], None)
    return {"ok": True}

# ---------------- the library (browse only) ----------------
def _lib(fn, x_token, *a, **kw):
    u = who(x_token); _enter(u)
    return fn(*a, **kw)

@public.get("/lite/v1/library/artists")
def lib_artists(x_token: str = Header("")): return _lib(music.lib_artists, x_token)
@public.get("/lite/v1/library/artist/{aid}")
def lib_artist(aid: str, x_token: str = Header("")): return _lib(music.lib_artist, x_token, aid)
@public.get("/lite/v1/library/albums")
def lib_albums(type: str = "alphabeticalByName", genre: str = "", offset: int = 0, size: int = 60, x_token: str = Header("")):
    return _lib(music.lib_albums, x_token, type, genre, offset, size)
@public.get("/lite/v1/library/album/{aid}")
def lib_album(aid: str, x_token: str = Header("")): return _lib(music.lib_album, x_token, aid)
@public.get("/lite/v1/library/songs")
def lib_songs(q: str = "", offset: int = 0, size: int = 50, x_token: str = Header("")): return _lib(music.lib_songs, x_token, q, offset, size)
@public.get("/lite/v1/library/genres")
def lib_genres(x_token: str = Header("")): return _lib(music.lib_genres, x_token)
@public.get("/lite/v1/lyrics")
def lyrics(id: str, x_token: str = Header("")): return _lib(music.lyrics, x_token, id)

@public.get("/lite/v1/likes")
def likes(x_token: str = Header("")):
    u = who(x_token); _enter(u)
    return {"songs": [{"id": s["id"], "name": s.get("title", "?"), "artist": s.get("artist", ""), "artistId": s.get("artistId"),
                       "album": s.get("album", ""), "albumId": s.get("albumId"), "duration": s.get("duration", 0),
                       "coverUrl": music._cover(s.get("cover"))} for s in music.taste()["likes"].values()]}

# =====================================================================================================================
# The welcome screen, mixes and playlists (Karu Music 2). Per profile: a play history (what was really listened to:
# played to the end, or for more than SKIP_EARLY_S before a skip, or liked) and its own playlists, both next to its
# taste file. "Mixes" are made on the fly from the library, the artist profiles (style, energy, language) and the
# taste record: they are never stored.
# =====================================================================================================================
from datetime import datetime
HISTORY_MAX = 5000   # about a month for someone who listens a lot (Your listening)
MAX_LISTS, MAX_LIST_SONGS = 50, 500

def _file(kind):
    return os.path.join(music.USERS_DIR, (music.PROFILE.get() or "home") + f".{kind}.json")

def _read(kind, default):
    try:
        with open(_file(kind)) as f: return json.load(f)
    except (FileNotFoundError, ValueError): return default

def _write(kind, data):
    path = _file(kind); os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w") as f: json.dump(data, f, ensure_ascii=False)
    os.replace(tmp, path)

_hlock = threading.Lock()
def _played(t):
    """Note a song as really listened to (the history), the newest last."""
    if not t: return
    with _hlock:
        h = _read("history", [])
        if h and h[-1].get("id") == t["id"]: return
        h.append({k: t.get(k, "") for k in ("id", "title", "artist", "artistId", "album", "albumId", "duration", "cover")} | {"at": int(time.time())})
        _write("history", h[-HISTORY_MAX:])

def _nd(t):
    """A stored track (history, likes, playlists) back in Navidrome's shape, for _load()/music._track()."""
    return {**t, "coverArt": t.get("coverArt") or t.get("cover", "")}

def _item(s):
    """A song for the app's lists, from either shape."""
    s = _nd(s)
    return {"id": s["id"], "name": s.get("title", "?"), "artist": s.get("artist", ""), "artistId": s.get("artistId"), "album": s.get("album", ""),
            "albumId": s.get("albumId"), "duration": s.get("duration", 0), "year": s.get("year"), "coverUrl": music._cover(s.get("coverArt"))}

def _covers(songs, n=4):
    out, seen = [], set()
    for s in songs:
        c = s.get("coverArt") or s.get("cover")
        k = s.get("albumId") or c
        if c and k not in seen: seen.add(k); out.append(music._cover(c))
        if len(out) >= n: break
    return out

# ---------------- mixes ----------------
STYLE_NAMES = {"reggae": "Reggae", "chanson": "Chanson", "rock": "Rock", "pop": "Pop", "indie": "Indie", "calm_electronic": "Calm electronic",
               "blues_jazz": "Blues & jazz", "soundtrack": "Soundtracks", "folk": "Folk", "metal": "Metal", "celtic": "Celtic", "punk": "Punk",
               "classical": "Classical", "kids": "For kids", "dance": "Dance", "rnb": "R&B", "rap": "Rap"}
MOODS = {"calm": ("Calm", "Soft and slow, for winding down"), "steady": ("Easy going", "Steady, neither loud nor sleepy"),
         "energy": ("Energy", "The loud ones, to get moving"), "focus": ("Focus", "Few words, to work to"),
         "evening": ("Evening", "Calm songs you lean towards")}
FOCUS_STYLES = {"calm_electronic", "classical", "soundtrack", "blues_jazz"}
LANGS = {"fr": "In French", "en": "In English", "es": "In Spanish"}

def _prof(s): return music.profile_of(s) or {}

def _pool(pred, auto=True):
    return [s for s in music.all_songs() if pred(s) and (not auto or music.auto_ok(s))]

def _history_tracks(): return [_nd(t) for t in _read("history", [])]

def mix(mid):
    """A mix id -> (label, songs, subtitle). Empty songs when there's nothing for it."""
    d = music.taste()
    likes = [_nd(t) for t in d["likes"].values()]
    if mid == "likes": random.shuffle(likes); return "Your likes", likes, "Every song you liked"
    if mid == "recent":
        seen, out = set(), []
        for t in reversed(_history_tracks()):
            if t["id"] not in seen: seen.add(t["id"]); out.append(t)
        return "Recently played", out, "What you listened to lately"
    if mid == "top":
        n, by = {}, {}
        for t in _history_tracks(): n[t["id"]] = n.get(t["id"], 0) + 1; by[t["id"]] = t
        for i in d["likes"]: n[i] = n.get(i, 0) + 2; by.setdefault(i, _nd(d["likes"][i]))
        return "On repeat", [by[i] for i in sorted(n, key=lambda i: -n[i]) if n[i] >= 2][:100], "Your most played"
    if mid == "forgotten":
        recent = {t["id"] for t in _history_tracks()[-150:]}
        old = [t for t in likes if t["id"] not in recent]; random.shuffle(old)
        return "Forgotten favourites", old, "Liked a while ago, not heard since"
    if mid == "discover":
        known = set(d["artists"]) | {t.get("artistId") for t in _history_tracks()}
        fav = {k for k, v in d["styles"].items() if v > 0}
        songs = _pool(lambda s: s.get("artistId") not in known and (not fav or _prof(s).get("style") in fav))
        return "Discover", music._mixed(random.sample(songs, min(len(songs), 300)), 80) if songs else [], "Artists you haven't heard yet"
    if mid == "fresh":
        try: albums = music._sub("getAlbumList2", type="newest", size=15)["albumList2"].get("album", [])
        except NavidromeError: albums = []
        songs = [s for a in albums for s in music._album(a["id"]) if music.auto_ok(s)]
        random.shuffle(songs); return "Fresh in the library", songs, "From the latest albums added"
    kind, _, v = mid.partition(":")
    if kind == "style" and v in STYLE_NAMES:
        songs = _pool(lambda s: _prof(s).get("style") == v, auto=v not in music.BLOCK_STYLES)
        return STYLE_NAMES[v] + " mix", music.prefer(songs), "Leaning to what you like"
    if kind == "mood" and v in MOODS:
        e = {"calm": {1}, "steady": {2}, "energy": {3}}.get(v)
        if e: songs = _pool(lambda s: _prof(s).get("energy") in e and not (v == "steady" and _prof(s).get("style") == "other"))
        elif v == "focus": songs = _pool(lambda s: _prof(s).get("style") in FOCUS_STYLES or _prof(s).get("lang") == "inst")
        else:
            fav = {k for k, x in d["styles"].items() if x > 0}
            songs = _pool(lambda s: _prof(s).get("energy", 2) <= 2 and (not fav or _prof(s).get("style") in fav))
        return MOODS[v][0], music.prefer(songs), MOODS[v][1]
    if kind == "lang" and v in LANGS:
        return LANGS[v], music.prefer(_pool(lambda s: _prof(s).get("lang") == v)), "Songs sung " + LANGS[v].lower()
    if kind == "decade" and v.isdigit() and 1900 <= int(v) <= 2090:
        y = int(v)
        songs = _pool(lambda s: y <= (s.get("year") or 0) < y + 10)
        return f"The {str(y)[2:]}s" if y < 2000 else f"The {y}s", music.prefer(songs), f"Songs from {y} to {y + 9}"
    if kind == "artist":
        try: label, songs = music._songs_of("artist", music._id(v))
        except NavidromeError: return "", [], ""
        return label + " mix", songs, "This artist and no one else"
    raise HTTPException(404, "no such mix")

def _card(mid, songs=None, label=None, sub=None):
    if songs is None:
        try: label, songs, sub = mix(mid)
        except (HTTPException, NavidromeError): return None
    if not songs: return None
    return {"id": mid, "title": label, "subtitle": sub, "count": len(songs), "covers": _covers(songs)}

def _decades():
    n = {}
    for s in music.all_songs():
        y = s.get("year") or 0
        if 1940 <= y < 2100: n[y // 10 * 10] = n.get(y // 10 * 10, 0) + 1
    return [k for k in sorted(n) if n[k] >= 20]

def _top_styles(k=3):
    d = music.taste()
    mine = [s for s, v in sorted(d["styles"].items(), key=lambda x: -x[1]) if v > 0 and s in STYLE_NAMES]
    lib = {}
    for p in music.profiles().values():
        if p.get("style") in STYLE_NAMES and p.get("style") not in music.BLOCK_STYLES: lib[p["style"]] = lib.get(p["style"], 0) + 1
    rest = [s for s in sorted(lib, key=lambda s: -lib[s]) if s not in mine]
    return (mine + rest)[:k], mine

def _greeting(name):
    h = datetime.now(music.TZ).hour
    part = "Good morning" if 5 <= h < 12 else "Good afternoon" if h < 18 else "Good evening" if h < 23 else "Hello, night owl"
    return f"{part}, {name}", ("Something calm for the evening?" if music.calm_hours() else "What will it be today?")

_home_cache = {}
@public.get("/lite/v1/home")
def home(x_token: str = Header("")):
    """The welcome screen: a greeting, what's playing, mixes made for this profile, moods, its artists, recent plays."""
    u = who(x_token); p = _enter(u)
    hi, ask = _greeting(u["name"])
    with p["L"]: t = _cur(p)
    now = t and {"title": t["title"], "artist": t["artist"], "coverUrl": music._cover(t.get("cover")), "source": p["source"]}
    c = _home_cache.get(u["id"])
    if c and time.time() - c["t"] < 180: return {**c["data"], "greeting": hi, "ask": ask, "now": now}
    try:
        top, mine = _top_styles(4)
        made = [x for x in [_card("discover")] + [_card("style:" + s) for s in top] if x]
        yours = [x for x in (_card("top"), _card("forgotten"), _card("likes"), _card("recent")) if x]
        moods = [{"id": "mood:" + k, "title": v[0], "subtitle": v[1]} for k, v in MOODS.items()]
        d = music.taste(); sc = lambda r: sum(music.WEIGHT[k] * r.get(k, 0) for k in music.WEIGHT)
        arts = sorted(((i, a) for i, a in d["artists"].items() if sc(a) > 0), key=lambda x: -sc(x[1]))[:12]
        artists = [{"id": i, "name": a.get("name", ""), "coverUrl": music._cover("ar-" + i)} for i, a in arts]
        recent, seen = [], set()
        for h in reversed(_read("history", [])):
            k = h.get("albumId") or h["id"]
            if k in seen: continue
            seen.add(k); recent.append({"kind": "album" if h.get("albumId") else "song", "id": h.get("albumId") or h["id"], "title": h.get("album") or h["title"],
                                        "subtitle": h.get("artist", ""), "coverUrl": music._cover(h.get("cover"))})
            if len(recent) >= 10: break
        try: fresh = [music.album_item(a) for a in music._sub("getAlbumList2", type="newest", size=12)["albumList2"].get("album", [])]
        except NavidromeError: fresh = []
        more = [{"id": "decade:%d" % y, "title": (f"The {str(y)[2:]}s" if y < 2000 else f"The {y}s")} for y in _decades()]
        more += [{"id": "lang:" + k, "title": v} for k, v in LANGS.items()]
        more += [{"id": "style:" + s, "title": STYLE_NAMES[s]} for s in _top_styles(12)[0][4:]]
        data = {"made": made, "yours": yours, "moods": moods, "artists": artists, "recent": recent, "fresh": fresh, "more": more,
                "learned": bool(mine) or len(d["songs"]) >= 6}
    except NavidromeError as e:
        raise HTTPException(502, str(e))
    _home_cache[u["id"]] = {"t": time.time(), "data": data}
    return {**data, "greeting": hi, "ask": ask, "now": now}

@public.get("/lite/v1/mix/{mid}")
def mix_get(mid: str, x_token: str = Header("")):
    u = who(x_token); _enter(u)
    try: label, songs, sub = mix(mid[:40])
    except NavidromeError as e: raise HTTPException(502, str(e))
    return {"id": mid, "name": label, "subtitle": sub, "count": len(songs), "covers": _covers(songs), "songs": [_item(s) for s in songs[:100]]}

# ---------------- playlists: your own, and the ones others share with you ----------------
# A playlist lives in its maker's file. The maker can share it with other profiles ("shares": {uid: {"add": bool}}).
# Whoever it's shared with sees it under "Shared with you" (its id there is "<maker>.<id>"), plays it, and can add songs:
# straight in if the maker said so ("add": true), else as a suggestion the maker accepts or turns down ("asks").
# Only the maker renames, reorders, shares or deletes it; a song can be taken out by the maker or by whoever added it.
_llock = threading.Lock()
MAX_ASKS = 100

def _lists_file(uid): return os.path.join(music.USERS_DIR, uid + ".playlists.json")

def _lists_of(uid):
    try:
        with open(_lists_file(uid)) as f: return json.load(f)
    except (FileNotFoundError, ValueError): return {}

def _save_lists(uid, ls):
    path = _lists_file(uid); os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w") as f: json.dump(ls, f, ensure_ascii=False)
    os.replace(tmp, path)

def _lists(): return _lists_of(music.PROFILE.get() or "home")

def _people():
    """The profiles that can be shared with and seen listening: {uid: name} (not switched off; Karu's own apps' profiles
    only once they have a music key)."""
    return {i: u["name"] for i, u in _users().items() if not u.get("off") and (not u.get("device") or u.get("app_hash") or i == OWNER)}

def _open(pid, u):
    """(maker, id, playlist, role) for a playlist this profile may see; role "owner", "add" (adds straight in) or "ask"."""
    owner, _, real = pid.rpartition(".") if "." in pid else (u["id"], "", pid)
    pl = _lists_of(owner).get(real)
    if not pl: raise HTTPException(404, "no such playlist")
    if owner == u["id"]: return owner, real, pl, "owner"
    sh = (pl.get("shares") or {}).get(u["id"])
    if sh is None or owner not in _people(): raise HTTPException(404, "no such playlist")
    return owner, real, pl, "add" if sh.get("add") else "ask"

def _list_card(pid, pl, owner=None, role="owner"):
    names = _people()
    c = {"id": pid, "name": pl["name"], "count": len(pl["songs"]), "covers": _covers([_nd(s) for s in pl["songs"]]), "updated": pl.get("updated", 0)}
    if role == "owner":
        c["sharedWith"] = [names[i] for i in (pl.get("shares") or {}) if i in names]
        c["asks"] = len(pl.get("asks") or [])
    else:
        c["owner"] = names.get(owner, "?"); c["canAdd"] = role == "add"
    return c

def _song(sid):
    return music._track(music._sub("getSong", id=music._id(sid))["song"])

@public.get("/lite/v1/people")
def people(x_token: str = Header("")):
    """Everyone else with Karu Music, to share a playlist with."""
    u = who(x_token)
    return {"people": sorted(({"id": i, "name": n} for i, n in _people().items() if i != u["id"]), key=lambda x: x["name"].lower())}

@public.get("/lite/v1/playlists")
def lists(x_token: str = Header("")):
    u = who(x_token); _enter(u)
    mine = sorted((_list_card(i, pl) for i, pl in _lists_of(u["id"]).items()), key=lambda x: -x["updated"])
    shared = []
    for owner in _people():
        if owner == u["id"]: continue
        for i, pl in _lists_of(owner).items():
            sh = (pl.get("shares") or {}).get(u["id"])
            if sh is not None: shared.append(_list_card(f"{owner}.{i}", pl, owner, "add" if sh.get("add") else "ask"))
    shared.sort(key=lambda x: -x["updated"])
    try:
        top, _ = _top_styles(6)
        smart = [x for x in [_card(m) for m in ("likes", "top", "recent", "forgotten", "discover", "fresh")] + [_card("style:" + s) for s in top] if x]
    except NavidromeError as e: raise HTTPException(502, str(e))
    return {"mine": mine, "shared": shared, "smart": smart}

@public.post("/lite/v1/playlists")
def list_new(body: dict, x_token: str = Header("")):
    u = who(x_token); p = _enter(u)
    name = str(body.get("name", "")).strip()[:60]
    if not name: raise HTTPException(400, "give a name")
    songs = []
    try:
        if body.get("fromQueue"):
            with p["L"]: songs = [dict(t) for t in p["queue"][max(0, p["index"]):]][:MAX_LIST_SONGS]
        elif body.get("songId"): songs = [_song(body["songId"])]
        elif body.get("mix"): songs = [music._track(s) for s in mix(str(body["mix"])[:40])[1][:100]]
        elif body.get("ask"): songs = [music._track(s) for s in asked(u["id"], body["ask"])[1][:100]]
    except NavidromeError as e: raise HTTPException(502, str(e))
    with _llock:
        ls = _lists_of(u["id"])
        if len(ls) >= MAX_LISTS: raise HTTPException(400, f"{MAX_LISTS} playlists at most")
        pid = secrets.token_hex(4)
        ls[pid] = {"name": name, "created": int(time.time()), "updated": int(time.time()), "songs": [{k: v for k, v in s.items() if k != "auto"} for s in songs]}
        _save_lists(u["id"], ls)
    return _list_card(pid, ls[pid])

@public.get("/lite/v1/playlists/{pid}")
def list_get(pid: str, x_token: str = Header("")):
    u = who(x_token); _enter(u)
    owner, real, pl, role = _open(pid, u)
    names = _people()
    def item(s):
        it = _item(s)
        if s.get("by") and s["by"] != owner: it["by"] = names.get(s["by"], "someone")
        it["mine"] = role == "owner" or s.get("by") == u["id"]   # may take it out
        return it
    out = {**_list_card(pid, pl, owner, role), "role": role, "songs": [item(s) for s in pl["songs"]]}
    if role == "owner":
        out["shares"] = [{"id": i, "name": names[i], "canAdd": bool(sh.get("add"))} for i, sh in (pl.get("shares") or {}).items() if i in names]
        out["asks"] = [{**_item(s), "by": names.get(s.get("by"), "someone"), "byId": s.get("by")} for s in pl.get("asks") or []]
    return out

@public.post("/lite/v1/playlists/{pid}")
def list_change(pid: str, body: dict, x_token: str = Header("")):
    """Anyone who sees it: {"add": songId} / {"addCurrent": true} / {"remove": songId} (the maker, or whoever added it)
    / {"leave": true} (not the maker). The maker only: {"name"} / {"move": [from, to]} / {"share": uid, "canAdd": bool}
    / {"unshare": uid} / {"accept": songId} / {"decline": songId}."""
    u = who(x_token); p = _enter(u)
    add = None
    try:
        if body.get("addCurrent"):
            with p["L"]: t = _cur(p)
            if not t: raise HTTPException(400, "nothing is playing")
            add = {k: v for k, v in t.items() if k not in ("auto", "liked")}
        elif body.get("add"): add = _song(body["add"])
    except NavidromeError as e: raise HTTPException(502, str(e))
    with _llock:
        owner, real, _, role = _open(pid, u)
        ls = _lists_of(owner); pl = ls[real]
        mine = role == "owner"; before = len(pl["songs"]); shared_before = set(pl.get("shares") or {})
        def only_maker():
            if not mine: raise HTTPException(403, "only the one who made this playlist can do that")
        out = {}
        if add:
            if any(s["id"] == add["id"] for s in pl["songs"]): return {**_list_card(pid, pl, owner, role), "already": True}
            if len(pl["songs"]) >= MAX_LIST_SONGS: raise HTTPException(400, "the playlist is full")
            if not mine: add["by"] = u["id"]
            if role == "ask":
                asks = pl.setdefault("asks", [])
                if any(s["id"] == add["id"] for s in asks): return {**_list_card(pid, pl, owner, role), "asked": True}
                if len(asks) >= MAX_ASKS: raise HTTPException(400, "too many songs are already waiting for an answer")
                asks.append({**add, "at": int(time.time())}); out["asked"] = True
            else: pl["songs"].append(add)
        if body.get("remove"):
            sid = body["remove"]
            if not mine and not any(s["id"] == sid and s.get("by") == u["id"] for s in pl["songs"]):
                raise HTTPException(403, "only the one who made this playlist, or who added the song, can take it out")
            pl["songs"] = [s for s in pl["songs"] if s["id"] != sid]
        if body.get("leave"):
            if mine: raise HTTPException(400, "it's your own playlist: delete it instead")
            (pl.get("shares") or {}).pop(u["id"], None)
        if str(body.get("name", "")).strip(): only_maker(); pl["name"] = str(body["name"]).strip()[:60]
        if isinstance(body.get("move"), list) and len(body["move"]) == 2:
            only_maker(); a, b = (int(x) for x in body["move"])
            if 0 <= a < len(pl["songs"]) and 0 <= b < len(pl["songs"]): pl["songs"].insert(b, pl["songs"].pop(a))
        if body.get("share"):
            only_maker(); uid = str(body["share"])
            if uid == u["id"] or uid not in _people(): raise HTTPException(400, "no such person")
            pl.setdefault("shares", {})[uid] = {"add": bool(body.get("canAdd")), "at": int(time.time())}
        if body.get("unshare"): only_maker(); (pl.get("shares") or {}).pop(str(body["unshare"]), None)
        for k in ("accept", "decline"):
            if body.get(k):
                only_maker()
                s = next((x for x in pl.get("asks") or [] if x["id"] == body[k]), None)
                if not s: raise HTTPException(404, "that song isn't waiting any more")
                pl["asks"] = [x for x in pl["asks"] if x["id"] != body[k]]; out[k + "By"] = s.get("by")
                if k == "accept" and not any(x["id"] == s["id"] for x in pl["songs"]):
                    if len(pl["songs"]) >= MAX_LIST_SONGS: raise HTTPException(400, "the playlist is full")
                    pl["songs"].append({x: v for x, v in s.items() if x != "at"})
        pl["updated"] = int(time.time()); _save_lists(owner, ls)
    try:
        if body.get("share") and str(body["share"]) in shared_before: body = {k: v for k, v in body.items() if k != "share"}   # only a change of rights
        _list_notices(u, owner, real, pl, body, role, out, before)
    except Exception as e: log.warning("music: notices: %s", e)
    return {**_list_card(pid, pl, owner, role), **{k: v for k, v in out.items() if not k.endswith("By")}}

@public.delete("/lite/v1/playlists/{pid}")
def list_delete(pid: str, x_token: str = Header("")):
    u = who(x_token); _enter(u)
    with _llock:
        owner, real, _, role = _open(pid, u)
        ls = _lists_of(owner)
        if role == "owner": ls.pop(real, None)
        else: (ls[real].get("shares") or {}).pop(u["id"], None)   # someone else's: it just goes from your list
        _save_lists(owner, ls)
    return {"ok": True}

# ---------------- your listening: what you played over a week or a month ----------------
@public.get("/lite/v1/history/summary")
def history_summary(days: int = 7, x_token: str = Header("")):
    """Time listened, songs, top artists and songs, styles, each day's minutes and new artists, over the last `days`."""
    u = who(x_token); _enter(u)
    days = 30 if days > 7 else 7
    now = time.time(); start = now - days * 86400
    h = _read("history", [])
    w = [t for t in h if t.get("at", 0) >= start]
    before = {t.get("artistId") for t in h if t.get("at", 0) < start}
    secs = sum(min(int(t.get("duration") or 0), 1800) for t in w)
    arts, songs, styles = {}, {}, {}
    for t in w:
        a = arts.setdefault(t.get("artistId") or t.get("artist"), {"id": t.get("artistId"), "name": t.get("artist", "?"), "plays": 0, "cover": t.get("cover")})
        a["plays"] += 1
        sg = songs.setdefault(t["id"], {"t": t, "plays": 0}); sg["plays"] += 1
        st = (music.profile_of(t) or {}).get("style")
        if st and st != "other": styles[st] = styles.get(st, 0) + 1
    tz = music.TZ
    day = {}
    for t in w:
        k = datetime.fromtimestamp(t["at"], tz).strftime("%Y-%m-%d")
        day[k] = day.get(k, 0) + min(int(t.get("duration") or 0), 1800)
    from datetime import timedelta
    today = datetime.fromtimestamp(now, tz).date()
    bars = []
    for i in range(days - 1, -1, -1):
        d = today - timedelta(days=i)
        bars.append({"day": d.strftime("%a" if days == 7 else "%d"), "date": d.isoformat(), "minutes": round(day.get(d.isoformat(), 0) / 60)})
    top_a = sorted(arts.values(), key=lambda a: -a["plays"])[:8]
    top_s = sorted(songs.values(), key=lambda x: -x["plays"])[:10]
    new = [a for a in arts.values() if a["id"] and a["id"] not in before]
    return {"days": days, "minutes": round(secs / 60), "plays": len(w), "songs": len(songs), "artists": len(arts),
            "newArtists": len(new), "bars": bars,
            "topArtists": [{"id": a["id"], "name": a["name"], "plays": a["plays"], "coverUrl": music._cover("ar-" + a["id"]) if a["id"] else music._cover(a["cover"])} for a in top_a],
            "topSongs": [{**_item(x["t"]), "plays": x["plays"]} for x in top_s],
            "styles": [{"style": STYLE_NAMES.get(k, k.replace("_", " ").capitalize()), "plays": v} for k, v in sorted(styles.items(), key=lambda kv: -kv[1])[:6]],
            "busiest": max(bars, key=lambda b: b["minutes"])["date"] if secs else None}

# ---------------- a playlist from a sentence ("something calm in French for cooking") ----------------
# Karu's local model (the brain's, already loaded: nothing leaves the house) turns the sentence into what the artist
# profiles know (musicmix.py: style, energy 1-3, language) plus decades and artists named; the songs that fit are
# picked from the library, leaning to the profile's taste. A request waits a few seconds when the owner is talking to Karu.
ASK_MODEL, ASK_URL = "gemma4:e2b", config.service("ollama") + "/api/chat"
ASK_STYLES = ["rock", "indie", "metal", "punk", "reggae", "chanson", "folk", "celtic", "pop", "blues_jazz", "calm_electronic",
              "classical", "soundtrack", "kids", "rap", "rnb", "dance"]
ASK_PROMPT = """You turn a request for music into filters for a music library. Answer with JSON only:
{"name": a short, friendly playlist name (2-5 words, in the language of the request),
 "styles": the styles that fit, from: """ + ", ".join(ASK_STYLES) + """ (empty if any style is fine),
 "energy": the energy levels that fit: 1 calm, 2 medium, 3 loud/intense (empty if any),
 "lang": singing languages as 2-letter codes (fr, en, es, de...), "inst" for no vocals (empty if any),
 "decades": decades as numbers like 1970 (empty if any),
 "artists": artist names the request mentions (empty if none),
 "like": true if the request wants music similar to those artists rather than only them}
Examples:
"something calm for cooking" -> {"name": "Calm kitchen", "styles": [], "energy": [1, 2], "lang": [], "decades": [], "artists": [], "like": false}
"loud rock from the 80s" -> {"name": "80s rock, loud", "styles": ["rock", "metal", "punk"], "energy": [3], "lang": [], "decades": [1980], "artists": [], "like": false}
"de la chanson française pour un dimanche" -> {"name": "Dimanche en chanson", "styles": ["chanson", "folk"], "energy": [1, 2], "lang": ["fr"], "decades": [], "artists": [], "like": false}
"music like Bob Marley but calmer" -> {"name": "Easy like Bob", "styles": ["reggae"], "energy": [1, 2], "lang": [], "decades": [], "artists": ["Bob Marley"], "like": true}
Request: """
ASKED = {}   # uid -> {key: (name, songs)}, the last few

def _ask_model(text):
    import httpx
    try:
        import live; live.wait(max_s=12)
    except Exception: pass
    r = httpx.post(ASK_URL, timeout=90, json={"model": ASK_MODEL, "messages": [{"role": "user", "content": ASK_PROMPT + json.dumps(text, ensure_ascii=False)}],
                                             "stream": False, "format": "json", "think": False, "keep_alive": "60m",
                                             "options": {"temperature": 0.2, "num_ctx": 2048}})
    r.raise_for_status()
    d = json.loads(r.json()["message"]["content"])
    ints = lambda xs, lo, hi: [int(x) for x in (xs or []) if str(x).lstrip("-").isdigit() and lo <= int(x) <= hi]
    return {"name": str(d.get("name") or "").strip()[:50],
            "styles": [x for x in (d.get("styles") or []) if x in ASK_STYLES],
            "energy": ints(d.get("energy"), 1, 3),
            "lang": [str(x).lower()[:4] for x in (d.get("lang") or []) if str(x).strip()][:4],
            "decades": [y - y % 10 for y in ints(d.get("decades"), 1900, 2090)],
            "artists": [str(x).strip()[:60] for x in (d.get("artists") or []) if str(x).strip()][:5],
            "like": bool(d.get("like"))}

def _ask_songs(f, n=50):
    """The library's songs that fit the filters; a filter that leaves too few is let go (energy first, then language,
    then decades), so there's always something."""
    lib = music.library()
    named = set()
    for a in f["artists"]:
        k = music._norm(a)
        import difflib
        close = difflib.get_close_matches(k, list(lib["artists"]), n=1, cutoff=0.85) if k else []
        m = lib["artists"].get(k) or (lib["artists"][close[0]] if close else None)
        if m: named.add(m[0])
        else: f.setdefault("missing", []).append(a)
    styles = set(f["styles"])
    if named and f["like"]:   # "like X": X's styles too
        for s in music.all_songs():
            if s.get("artistId") in named:
                st = _prof(s).get("style")
                if st and st != "other": styles.add(st)
    keys = ["energy", "lang", "decades"]
    for drop in range(len(keys) + 1):
        use = keys[drop:]
        def fits(s):
            p = _prof(s)
            if s.get("artistId") in named: return True   # the artists asked for, whatever the other filters say
            if named and not f["like"]: return False
            if styles and p.get("style") not in styles and s.get("artistId") not in named: return False
            if not styles and p.get("style", "other") in ("other", "kids", "comedy"): return False   # unlabelled artists, kids' songs: only when asked
            if "energy" in use and f["energy"] and p.get("energy", 2) not in f["energy"]: return False
            if "lang" in use and f["lang"] and p.get("lang") not in f["lang"]: return False
            if "decades" in use and f["decades"] and ((s.get("year") or 0) - (s.get("year") or 0) % 10) not in f["decades"]: return False
            return True
        pool = _pool(fits, auto=not (named and not f["like"]))
        if len(pool) >= min(n, 15) or (named and not f["like"]): break
    if not pool and styles: pool = _pool(lambda s: _prof(s).get("style") in styles)
    if named and not f["like"]:   # only these artists: no spreading out (it would leave one song per artist)
        return music.prefer(pool)[:n]
    picked = music._mixed(music.prefer(pool), n) or music.prefer(pool)[:n]
    if named and f["like"]:   # the artists named come up a few times, not all the way
        theirs = music.prefer([s for s in pool if s.get("artistId") in named])[:max(3, n // 5)]
        picked = theirs + [s for s in picked if s.get("artistId") not in named][:n - len(theirs)]
        picked = music._mixed(picked, n) or picked[:n]
    return picked[:n]

def _understood(f):
    if f["artists"] and not f["like"] and not f.get("missing"): return "only " + ", ".join(f["artists"])
    bits = []
    if f["artists"]: bits.append(("like " if f["like"] else "") + ", ".join(f["artists"]))
    if f["styles"]: bits.append(", ".join(STYLE_NAMES.get(x, x.replace("_", " ")) for x in f["styles"][:4]))
    if f["energy"]: bits.append(" or ".join({1: "calm", 2: "easy going", 3: "loud"}[e] for e in sorted(f["energy"])))
    if f["lang"]: bits.append(" or ".join(LANGS.get(x, "instrumental" if x == "inst" else x.upper()).replace("In ", "in ") for x in f["lang"]))
    if f["decades"]: bits.append(" or ".join(f"the {str(y)[2:]}s" if y < 2000 else f"the {y}s" for y in f["decades"]))
    out = " · ".join(bits) or "a bit of everything"
    if f.get("missing"): out += " (no " + " or ".join(f["missing"]) + " in the library)"
    return out

@public.post("/lite/v1/describe")
def describe(body: dict, x_token: str = Header("")):
    """{text}: a playlist made from a sentence -> {key, name, understood, count, covers, songs}. Play it with the cmd
    "play_ask" {id: key}, keep it with POST /lite/v1/playlists {name, ask: key}."""
    u = who(x_token); _enter(u)
    text = str(body.get("text", "")).strip()[:300]
    if len(text) < 3: raise HTTPException(400, "Say what you'd like to hear")
    try: f = _ask_model(text)
    except Exception as e:
        log.warning("music: describe: %s", e); raise HTTPException(503, "Karu's music brain is busy: try again in a moment")
    try: songs = _ask_songs(f, int(body.get("size") or 50))
    except NavidromeError as e: raise HTTPException(502, str(e))
    name = f["name"] or text[:40].capitalize()
    key = secrets.token_hex(4)
    mine = ASKED.setdefault(u["id"], {}); mine[key] = (name, songs)
    for k in list(mine)[:-6]: mine.pop(k, None)
    return {"key": key, "name": name, "understood": _understood(f), "count": len(songs), "covers": _covers(songs),
            "songs": [_item(s) for s in songs]}

def asked(uid, key):
    got = (ASKED.get(uid) or {}).get(str(key))
    if not got: raise HTTPException(404, "That one's gone: ask again")
    return got

# ---------------- who's listening to what ----------------
# The apps say when they play or pause (and every couple of minutes while playing); a profile is "listening now" while
# its last word was "playing" and came in the last LIVE_S. Otherwise its last real listen (the history) shows, if it was
# within RECENT_S. Each profile can hide itself (settings: "showListening").
LIVE_S, RECENT_S = 300, 3 * 3600
PRESENCE = {}   # uid -> {"playing": bool, "at": time}

def _settings_file(uid): return os.path.join(music.USERS_DIR, uid + ".settings.json")

def _settings(uid):
    try:
        with open(_settings_file(uid)) as f: s = json.load(f)
    except (FileNotFoundError, ValueError): s = {}
    return {"showListening": True, **s}

@public.get("/lite/v1/settings")
def settings_get(x_token: str = Header("")):
    return _settings(who(x_token)["id"])

@public.post("/lite/v1/settings")
def settings_set(body: dict, x_token: str = Header("")):
    u = who(x_token); s = _settings(u["id"])
    if "showListening" in body: s["showListening"] = bool(body["showListening"])
    path = _settings_file(u["id"]); os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w") as f: json.dump(s, f)
    os.replace(tmp, path)
    return s

@public.post("/lite/v1/presence")
def presence(body: dict, x_token: str = Header("")):
    u = who(x_token)
    PRESENCE[u["id"]] = {"playing": bool(body.get("playing")), "at": time.time(), "id": str(body.get("id", ""))[:64],
                         "pos": max(0, int(body.get("pos") or 0)), "posAt": time.time()}
    return {"ok": True}

def _last_listen(uid):
    try:
        with open(os.path.join(music.USERS_DIR, uid + ".history.json")) as f: h = json.load(f)
        return h[-1] if h else None
    except (FileNotFoundError, ValueError, IndexError): return None

@public.get("/lite/v1/listening")
def listening(x_token: str = Header("")):
    """What the others are listening to: now (with the song), or lately (the last song and when)."""
    u = who(x_token)
    now, out = time.time(), []
    for uid, name in _people().items():
        if uid == u["id"] or not _settings(uid)["showListening"]: continue
        pr = PRESENCE.get(uid) or {}
        t, live = None, pr.get("playing") and now - pr.get("at", 0) < LIVE_S
        if live:
            pl = PLAYERS.get(uid)
            if pl:
                with pl["L"]: t = _cur(pl)
            live = bool(t)
        at = now
        if not live:
            t = _last_listen(uid)
            if not t or now - t.get("at", 0) > RECENT_S: continue
            at = t["at"]
        out.append({"id": uid, "name": name, "now": bool(live), "ago": int(now - at), "song": _item(t),
                    "canJoin": bool(live) and TOGETHER.get(uid) != u["id"], "joined": TOGETHER.get(u["id"]) == uid})
    out.sort(key=lambda x: (not x["now"], x["ago"]))
    names = _people()
    return {"people": out, "showingMine": _settings(u["id"])["showListening"],
            "withMe": [names[f] for f, l in TOGETHER.items() if l == u["id"] and f in names], "with": names.get(TOGETHER.get(u["id"]))}

# ---------------- artists, sorted and filtered; search; the queue ----------------
ARTIST_SORTS = {"name", "songs", "albums", "loved", "new", "random"}

@public.get("/lite/v1/library/bands")
def bands(sort: str = "name", style: str = "", x_token: str = Header("")):
    """Every artist in one list: sorted by name (with letters), most songs, most albums, the ones you like most, newest
    in the library, or at random; optionally one style only. Also the styles there are, with counts."""
    u = who(x_token); _enter(u)
    if sort not in ARTIST_SORTS: raise HTTPException(400, "unknown sort")
    try:
        arts = [dict(a, letter=g["letter"]) for g in music.library_artists() for a in g["artists"]]
        newest = music.all_albums()
    except NavidromeError as e: raise HTTPException(502, str(e))
    prof = music.profiles(); d = music.taste()
    sc = lambda r: sum(music.WEIGHT[k] * r.get(k, 0) for k in music.WEIGHT)
    styles = {}
    for a in arts:
        st = (prof.get(a["id"]) or {}).get("style", "")
        a["style"] = STYLE_NAMES.get(st, ""); a["styleId"] = st if st in STYLE_NAMES else ""
        a["score"] = sc(d["artists"].get(a["id"], {}))
        if a["styleId"]: styles[st] = styles.get(st, 0) + 1
    if style: arts = [a for a in arts if a["styleId"] == style]
    if sort == "name": arts.sort(key=lambda a: music._norm(a["name"]))
    elif sort == "songs": arts.sort(key=lambda a: -a["songCount"])
    elif sort == "albums": arts.sort(key=lambda a: (-a["albumCount"], -a["songCount"]))
    elif sort == "loved": arts.sort(key=lambda a: (-a["score"], -a["songCount"]))
    elif sort == "random": random.shuffle(arts)
    elif sort == "new":
        order = {}
        for al in sorted(newest, key=lambda x: x.get("created", ""), reverse=True): order.setdefault(al.get("artistId"), len(order))
        arts.sort(key=lambda a: order.get(a["id"], 10 ** 6))
    return {"sort": sort, "style": style, "artists": arts,
            "styles": [{"id": k, "name": STYLE_NAMES[k], "count": n} for k, n in sorted(styles.items(), key=lambda x: -x[1])]}

@public.get("/lite/v1/library/search")
def search(q: str, x_token: str = Header("")):
    u = who(x_token); _enter(u)
    q = q.strip()[:100]
    if not q: raise HTTPException(400, "search text required")
    try: r = music._sub("search3", query=q, artistCount=8, albumCount=12, songCount=40).get("searchResult3", {})
    except NavidromeError as e: raise HTTPException(502, str(e))
    return {"q": q, "artists": [{"id": a["id"], "name": a.get("name", "?"), "albumCount": a.get("albumCount", 0), "coverUrl": music._cover("ar-" + a["id"])} for a in r.get("artist", [])],
            "albums": [music.album_item(a) for a in r.get("album", [])], "songs": [music.song_item(s) for s in r.get("song", [])]}

@public.get("/lite/v1/queue")
def queue(x_token: str = Header("")):
    u = who(x_token); p = _enter(u)
    with p["L"]:
        lo = max(0, p["index"] - 10)
        return {"index": p["index"], "source": p["source"], "items": [{"i": i, "id": t["id"], "title": t["title"], "artist": t["artist"], "auto": bool(t.get("auto")),
                "duration": t.get("duration", 0), "coverUrl": music._cover(t.get("cover"))} for i, t in enumerate(p["queue"][lo:lo + 80], lo)]}

def radio_karu(p):
    """Radio Karu: starts from a song picked at random (leaning to this profile's likes and favourite artists), then
    songs like it."""
    d = music.taste()
    cands = [_nd(t) for t in d["likes"].values()] + [t for t in _history_tracks()[-200:]]
    seed = None
    if cands and random.random() < 0.6: seed = random.choice(cands)
    if not seed:
        songs = music._random_ok(80)
        if songs: seed = music.prefer(songs)[0]
    if not seed: raise HTTPException(404, "the library looks empty")
    pool = music.similar_pool([seed], {seed["id"]}, music.RADIO_SIZE + 20)
    pool = music._mixed(music.prefer(pool), music.RADIO_SIZE) or pool[:music.RADIO_SIZE]
    with p["L"]: _load(p, [seed] + pool, "Radio Karu · from " + music._desc(music._track(seed)))


# ---------------- what the app needs without a key, under /lite/ (the only path on Funnel) ----------------
@public.get("/lite/media/{kind}/{mid}")
async def media(kind: str, mid: str, e: int, s: str, request: Request, br: int = 0):
    """music.py's signed audio and covers, here too: on the public address /music is Navidrome's own."""
    r = await music.music_media(kind, mid, e, s, request, br)
    r.headers["X-Content-Type-Options"] = "nosniff"
    return r

ANDROID = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "android", "music")
APK = os.path.join(ANDROID, "build", "outputs", "apk", "release", "music-release.apk")

@public.get("/lite/app/version")
def app_version():
    """Which Karu Music the server has, for the app's own update check: the built APK's versionCode/versionName (from
    the build's output-metadata.json), its size, and what's new (android/music/whatsnew.txt, if there). Building is
    releasing: bump versionCode in android/music/build.gradle, build, and every phone offers the update."""
    try:
        with open(os.path.join(os.path.dirname(APK), "output-metadata.json")) as f: el = json.load(f)["elements"][0]
        size = os.path.getsize(APK)
    except (OSError, ValueError, KeyError, IndexError): raise HTTPException(404, "not built yet")
    try:
        with open(os.path.join(ANDROID, "whatsnew.txt")) as f: notes = f.read().strip()[:2000]
    except OSError: notes = ""
    return {"versionCode": int(el.get("versionCode", 0)), "versionName": str(el.get("versionName", "")), "size": size,
            "built": int(os.path.getmtime(APK)), "notes": notes, "url": "/lite/app/karu-music.apk",
            "link": PUBLIC_URL + "/lite/app/karu-music.apk" if PUBLIC_URL else ""}

@public.get("/lite/app/karu-music.apk")
def app_apk():
    if not os.path.exists(APK): raise HTTPException(404, "not built yet: cd android && ./gradlew :music:assembleRelease")
    return FileResponse(APK, media_type="application/vnd.android.package-archive", filename="karu-music.apk", headers={"Cache-Control": "no-cache"})


# =====================================================================================================================
# Karu Music 2.6: ideas, problems and crash reports (to the owner on Telegram); notices (shared playlists, uploads);
# listening together; lists to keep on the phone (offline); songs sent in from the apps; what it learned, to look at.
# =====================================================================================================================
def _jload(path, default):
    try:
        with open(path) as f: return json.load(f)
    except (FileNotFoundError, ValueError): return default

def _jsave(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w") as f: json.dump(data, f, ensure_ascii=False)
    os.replace(tmp, path)

def _to_owner(text):
    """A Telegram message to the owner (his private chat with Karu's bot, else the group), without holding up the request."""
    def go():
        try:
            import telegram   # (only inside Karu, the house assistant)
            st = telegram.settings()
            telegram.send(text, chat_id=st.get("bound_by") or None)
        except ImportError: log.info("karu music: %s", text)
        except Exception as e: log.warning("music: telegram: %s", e)
    threading.Thread(target=go, daemon=True).start()

# ---------------- ideas, problems, crashes ----------------
FEEDBACK_FILE = config.data("music_feedback.jsonl")
FEEDBACK_PER_DAY = 30
_fb, _crashes, _fblock = {}, {}, threading.Lock()

@public.post("/lite/v1/feedback")
def feedback(body: dict, x_token: str = Header("")):
    """{kind: "idea" | "problem" | "crash", text, app, device}. Kept in data/music_feedback.jsonl; the owner gets it on Telegram
    (the same crash again within 6 hours only counts)."""
    u = who(x_token)
    kind = body.get("kind") if body.get("kind") in ("idea", "problem", "crash") else "idea"
    text = str(body.get("text", "")).strip()[:6000 if kind == "crash" else 2000]
    if not text: raise HTTPException(400, "write something first")
    app, device = str(body.get("app", ""))[:40], str(body.get("device", ""))[:80]
    now = time.time()
    with _fblock:
        t = [x for x in _fb.get(u["id"], []) if now - x < 86400]
        if len(t) >= FEEDBACK_PER_DAY: raise HTTPException(429, "That's a lot for one day: try again tomorrow")
        _fb[u["id"]] = t + [now]
        again = False
        if kind == "crash":
            k = hashlib.sha1("\n".join(text.splitlines()[:4]).encode()).hexdigest()
            again = now - _crashes.get(k, 0) < 6 * 3600; _crashes[k] = now
        os.makedirs(os.path.dirname(FEEDBACK_FILE), exist_ok=True)
        with open(FEEDBACK_FILE, "a") as f:
            f.write(json.dumps({"at": int(now), "by": u["id"], "name": u["name"], "kind": kind, "app": app, "device": device, "text": text}, ensure_ascii=False) + "\n")
    if not again:
        head = {"idea": "💡 Idea", "problem": "🐞 Problem", "crash": "💥 Crash"}[kind]
        _to_owner(f"{head} · Karu Music · {u['name']}" + (f" ({app}{', ' + device if device else ''})" if app else "") + "\n\n" + text[:3000])
    return {"ok": True}

# ---------------- notices ----------------
NOTICES_MAX = 60
_nlock = threading.Lock()
def _notices_file(uid): return os.path.join(music.USERS_DIR, uid + ".notices.json")

def notify(uid, text, kind="playlist", ref="", group=""):
    """A notice for a profile. text: a string, or a function of a count: a notice of the same group in the last 15 min
    that hasn't been seen yet counts up instead ("Ben added 3 songs…")."""
    if not uid: return
    now = int(time.time())
    with _nlock:
        ns = _jload(_notices_file(uid), [])
        g = next((n for n in reversed(ns) if group and n.get("group") == group and not n.get("seen") and now - n["at"] < 900), None)
        if g:
            g["n"] = g.get("n", 1) + 1; g["at"] = now
            g["text"] = text(g["n"]) if callable(text) else text
            ns.remove(g); ns.append(g)   # the newest last
        else:
            ns.append({"id": secrets.token_hex(4), "at": now, "kind": kind, "ref": ref, "group": group, "n": 1, "seen": False,
                       "text": text(1) if callable(text) else text})
        _jsave(_notices_file(uid), ns[-NOTICES_MAX:])

@public.get("/lite/v1/notices")
def notices(x_token: str = Header("")):
    u = who(x_token)
    ns = _jload(_notices_file(u["id"]), [])
    now = time.time()
    return {"unread": sum(1 for n in ns if not n.get("seen")),
            "notices": [{"id": n["id"], "text": n["text"], "kind": n.get("kind", ""), "ref": n.get("ref", ""), "seen": bool(n.get("seen")),
                         "at": n["at"], "ago": int(now - n["at"])} for n in reversed(ns)][:40]}

@public.post("/lite/v1/notices/seen")
def notices_seen(x_token: str = Header("")):
    u = who(x_token)
    with _nlock:
        ns = _jload(_notices_file(u["id"]), [])
        for n in ns: n["seen"] = True
        _jsave(_notices_file(u["id"]), ns)
    return {"ok": True}

def _songs_word(n): return f"{n} song" + ("" if n == 1 else "s")

def _list_notices(u, owner, real, pl, body, role, out, before):
    """After a playlist change: tell the others concerned."""
    names, name = _people(), pl["name"]
    me = u["name"]
    ref_for = lambda uid: real if uid == owner else f"{owner}.{real}"
    added = len(pl["songs"]) - before
    if body.get("share"):
        uid = str(body["share"])
        notify(uid, f"{me} shared the playlist “{name}” with you" + (": you can add songs to it" if pl["shares"][uid].get("add") else ""), ref=ref_for(uid))
    if out.get("asked"):
        notify(owner, lambda n: f"{me} suggested {_songs_word(n)} for “{name}”: waiting for your OK", ref=real, group=f"ask:{real}:{u['id']}")
    elif added > 0 and (body.get("add") or body.get("addCurrent")):
        for uid in ([owner] if role != "owner" else []) + [i for i in (pl.get("shares") or {}) if i != u["id"] and i in names]:
            notify(uid, lambda n: f"{me} added {_songs_word(n)} to “{name}”", ref=ref_for(uid), group=f"add:{owner}.{real}:{u['id']}")
    for k in ("accept", "decline"):
        who_ = out.get(k + "By")
        if who_ and who_ != u["id"]:
            if k == "accept": notify(who_, lambda n: f"{me} added {_songs_word(n) if n > 1 else 'your song'} to “{name}”", ref=ref_for(who_), group=f"ok:{real}:{who_}")
            else: notify(who_, lambda n: f"{me} didn't add {_songs_word(n) if n > 1 else 'your song'} to “{name}” this time", ref=ref_for(who_), group=f"no:{real}:{who_}")

# ---------------- listening together ----------------
# A follower's queue is the leader's, from the song the leader is on; the follower's app asks every few seconds
# where the leader is (GET /lite/v1/together) and keeps up: the same song, within a few seconds. Doing anything
# else (another song, skip) ends it.
TOGETHER = {}   # follower uid -> leader uid

def _leader_at(uid):
    """(current track, position in ms now, playing) of a profile, from its queue and its last word (presence)."""
    pl = PLAYERS.get(uid)
    if not pl: return None, 0, False
    with pl["L"]: t = _cur(pl)
    pr = PRESENCE.get(uid) or {}
    live = bool(pr.get("playing")) and time.time() - pr.get("at", 0) < LIVE_S
    pos = int(pr.get("pos") or 0)
    if t and pr.get("id") == t["id"] and live: pos += int((time.time() - pr.get("posAt", time.time())) * 1000)
    elif not t or pr.get("id") != t["id"]: pos = 0
    return t, pos, live

def _copy_queue(p, leader, label):
    lp = PLAYERS[leader]
    with lp["L"]: q = [dict(x) for x in lp["queue"][max(0, lp["index"]):]][:music.MAXQ]
    with p["L"]:
        p["queue"] = q; p["index"] = 0; p["source"] = label; _bump(p, True)

@public.post("/lite/v1/together")
def together(body: dict, x_token: str = Header("")):
    """{"with": uid}: listen along with someone who is playing now (and shows it); {"stop": true}: on your own again."""
    u = who(x_token); p = _enter(u)
    if body.get("stop"): TOGETHER.pop(u["id"], None); return {"ok": True, "state": _state(p)}
    lid = str(body.get("with", ""))
    names = _people()
    if lid == u["id"] or lid not in names or not _settings(lid)["showListening"]: raise HTTPException(404, "no such person")
    if TOGETHER.get(lid) == u["id"]: raise HTTPException(400, f"{names[lid]} is already listening along with you")
    t, pos, live = _leader_at(lid)
    if not t or not live: raise HTTPException(400, f"{names[lid]} isn't playing anything right now")
    _copy_queue(p, lid, f"With {names[lid]}")
    TOGETHER[u["id"]] = lid
    notify(lid, f"{u['name']} is listening along with you", kind="together", group=f"with:{u['id']}")
    return {"ok": True, "with": names[lid], "pos": pos, "state": _state(p)}

@public.get("/lite/v1/together")
def together_where(x_token: str = Header("")):
    """For a follower: where the leader is ({with, id, pos, playing}), and a new state when the leader moved on."""
    u = who(x_token); p = _enter(u)
    lid = TOGETHER.get(u["id"])
    if not lid: return {"with": None}
    names = _people()
    t, pos, live = _leader_at(lid)
    if lid not in names or not t or not _settings(lid)["showListening"] or (not live and time.time() - (PRESENCE.get(lid) or {}).get("at", 0) > LIVE_S):
        TOGETHER.pop(u["id"], None); return {"with": None, "ended": f"{names.get(lid, 'They')} stopped playing"}
    out = {"with": names[lid], "id": t["id"], "pos": pos, "playing": live}
    with p["L"]: mine = _cur(p)
    if not mine or mine["id"] != t["id"]:
        _copy_queue(p, lid, f"With {names[lid]}"); out["state"] = _state(p)
    return out

# ---------------- lists to keep on the phone ----------------
def _offline_song(s):
    s = music.with_gain(s)
    t = music._track(_nd(s))
    return {**_item(s), "title": t["title"], "gain": s.get("gain"), "peak": s.get("peak"),
            "stream": music.sign("stream", t["id"]), "coverUrl": music.sign("cover", t["cover"]) if t["cover"] else ""}

@public.get("/lite/v1/offline/{kind}/{xid}")
def offline(kind: str, xid: str, x_token: str = Header("")):
    """The songs of a playlist / album / the likes with fresh download links (they last 2 hours), to save on the phone."""
    u = who(x_token); _enter(u)
    try:
        if kind == "playlist": pl = _open(xid, u)[2]; name, songs = pl["name"], pl["songs"]
        elif kind == "album":
            songs = music._album(music._id(xid)); name = songs[0].get("album", "Album") if songs else "Album"
            songs = [{**music._track(x), "gain": music._gain(x)[0], "peak": music._gain(x)[1]} for x in songs]
        elif kind == "likes": name, songs = "Your likes", list(music.taste()["likes"].values())
        else: raise HTTPException(404, "no such list")
    except NavidromeError as e: raise HTTPException(502, str(e))
    return {"kind": kind, "id": xid, "name": name, "songs": [_offline_song(s) for s in songs[:MAX_LIST_SONGS]]}

# ---------------- songs sent in from the apps ----------------
# Anyone with Karu Music can send songs; they wait in ~/music-uploads/<profile>/ until the owner moves
# them into the library (by hand, or with a tagger like beets from cron). What guards it: a profile's key is needed; only audio files (by name, then ffprobe has to find sound in them); at most
# UPLOAD_MAX each and UPLOAD_WEEK a week per person; not when the disk is getting full; the name is cleaned (no
# folders from outside); nothing is served from there; the owner can turn it off for a person (POST /music/users/{id}/uploads)
# and gets a Telegram message for each batch.
UPLOADS = config.path("music_uploads")
UPLOAD_MAX, UPLOAD_WEEK, DISK_MIN = 200 << 20, 4 << 30, 15 << 30
AUDIO_EXT = {".mp3", ".m4a", ".flac", ".ogg", ".opus", ".wav", ".aac", ".wma", ".aiff", ".aif", ".ape", ".wv"}
_ulock = threading.Lock()

def _clean(name, keep_ext=True):
    import re, unicodedata
    name = unicodedata.normalize("NFC", os.path.basename(str(name).replace("\\", "/").strip().rstrip("/"))).strip()
    base, ext = os.path.splitext(name) if keep_ext else (name, "")
    base = re.sub(r"[\x00-\x1f/<>:\"|?*]+", " ", base).strip(" .")[:120] or "song"
    return base + ext.lower()

import re as _re
# what download sites put in front of (or after) a song's name: "y2mate.com - Artist - Song", "Song (128 kbps)"
_SITES = _re.compile(r"^\s*(?:www\.)?(?:y2mate|ytmp3|yt1s|ytmp3\.cc|savefrom|mp3juices|flvto|onlymp3|x2download|notube|mp3download|[a-z0-9-]+\.(?:com|net|cc|io|to|is|org))[^-–_]*\s*[-–_]\s*", _re.I)
_TAILS = _re.compile(r"\s*[\[(](?:\d{2,3}\s*kbps|official (?:audio|video|music video)|lyrics?(?: video)?|audio|hq|hd)[\])]", _re.I)
def _no_site(name):
    base, ext = os.path.splitext(os.path.basename(str(name).replace("\\", "/")))
    return _TAILS.sub("", _SITES.sub("", base)).strip() + ext

def _upload_log(uid): return os.path.join(UPLOADS, uid + ".log.json")

def _week_bytes(uid):
    return sum(x["size"] for x in _jload(_upload_log(uid), []) if time.time() - x["at"] < 7 * 86400)

@public.put("/lite/v1/upload")
async def upload(request: Request, name: str, folder: str = "", x_token: str = Header("")):
    """The file's bytes as the body; ?name=the file's name&folder=its folder (an album sent whole keeps its folder)."""
    u = who(x_token)
    if _users().get(u["id"], {}).get("noUpload"): raise HTTPException(403, "Sending songs is turned off for you: ask " + config.OWNER)
    fname = _clean(_no_site(name))
    if os.path.splitext(fname)[1] not in AUDIO_EXT: raise HTTPException(400, "Only music files: mp3, m4a, flac, ogg, opus, wav…")
    size = int(request.headers.get("content-length") or 0)
    if size > UPLOAD_MAX: raise HTTPException(413, f"{fname} is too big ({UPLOAD_MAX >> 20} MB at most)")
    if _week_bytes(u["id"]) + size > UPLOAD_WEEK: raise HTTPException(429, f"That's {UPLOAD_WEEK >> 30} GB this week already: more next week")
    os.makedirs(UPLOADS, exist_ok=True)
    import shutil
    if shutil.disk_usage(music_disk()).free < DISK_MIN + size: raise HTTPException(507, "The server is short of space right now")
    d = os.path.join(UPLOADS, u["id"], _clean(folder, False)) if folder.strip() else os.path.join(UPLOADS, u["id"])
    os.makedirs(d, exist_ok=True)
    path = os.path.join(d, fname); n = 1
    while os.path.exists(path): path = os.path.join(d, f"{os.path.splitext(fname)[0]} ({n}){os.path.splitext(fname)[1]}"); n += 1
    same = os.path.join(d, fname)   # the same name sent before: if the bytes are the same too, it's the same song (a retry), kept once
    part, got = path + ".part", 0
    try:
        with open(part, "wb") as f:
            async for chunk in request.stream():
                got += len(chunk)
                if got > UPLOAD_MAX: raise HTTPException(413, f"{fname} is too big ({UPLOAD_MAX >> 20} MB at most)")
                f.write(chunk)
        if got < 10_000: raise HTTPException(400, f"{fname} is empty or cut short")
        import asyncio, subprocess
        def probe():
            r = subprocess.run(["ffprobe", "-v", "quiet", "-print_format", "json", "-show_format", "-show_streams", part], capture_output=True, text=True, timeout=60)
            d = json.loads(r.stdout or "{}")
            audio = any(x.get("codec_type") == "audio" for x in d.get("streams", []))
            return audio, float((d.get("format") or {}).get("duration") or 0)
        audio, dur = await asyncio.to_thread(probe)
        if not audio or dur < 10: raise HTTPException(400, f"{fname} doesn't look like a song")
        if dur > 3 * 3600: raise HTTPException(400, f"{fname} is over 3 hours long")
        if os.path.isfile(same) and same != path and os.path.getsize(same) == got and _same_bytes(same, part):
            os.remove(part); return {"ok": True, "name": fname, "size": got, "already": True}
        os.replace(part, path)
    except ClientDisconnect:   # the browser or the app stopped sending it (closed, or the connection dropped): nothing kept
        try: os.remove(part)
        except OSError: pass
        return Response(status_code=499)
    except BaseException:
        try: os.remove(part)
        except OSError: pass
        raise
    with _ulock:
        lg = _jload(_upload_log(u["id"]), [])
        lg = [x for x in lg if time.time() - x["at"] < 30 * 86400] + [{"at": int(time.time()), "size": got, "name": os.path.relpath(path, os.path.join(UPLOADS, u["id"]))}]
        _jsave(_upload_log(u["id"]), lg)
    return {"ok": True, "name": fname, "size": got}

def _same_bytes(a, b):
    with open(a, "rb") as x, open(b, "rb") as y:
        while True:
            p, q = x.read(1 << 20), y.read(1 << 20)
            if p != q: return False
            if not p: return True

@public.get("/lite/v1/uploads")
def uploads(x_token: str = Header("")):
    """What this profile sent that is still waiting to go in, and what's left of the week."""
    u = who(x_token)
    d = os.path.join(UPLOADS, u["id"]); waiting = 0
    for _, _, fs in os.walk(d): waiting += sum(1 for x in fs if not x.endswith(".part"))
    return {"allowed": not _users().get(u["id"], {}).get("noUpload"), "waiting": waiting,
            "leftThisWeek": max(0, UPLOAD_WEEK - _week_bytes(u["id"])), "maxFile": UPLOAD_MAX, "types": sorted(AUDIO_EXT)}

@protected.post("/music/users/{uid}/uploads")
def users_uploads(uid: str, body: dict):
    us = _users()
    if uid not in us: raise HTTPException(404, "no such profile")
    if body.get("on", True): us[uid].pop("noUpload", None)
    else: us[uid]["noUpload"] = True
    _save(us)
    return {"ok": True, "on": not us[uid].get("noUpload")}

# ---------------- what it learned, to look at and take back ----------------
def _marks(r):
    bits = [(r.get("love", 0), "liked"), (r.get("full", 0), "played through"), (r.get("skip", 0), "skipped"), (r.get("down", 0), "less of this")]
    out = [f"{w} {n}×" if n > 1 else w for n, w in bits if n]
    if r.get("dislike"): out.append("never again")
    return ", ".join(out)

def _score(r): return sum(music.WEIGHT[k] * r.get(k, 0) for k in music.WEIGHT)

@public.get("/lite/v1/taste/list")
def taste_list(what: str = "likes", x_token: str = Header("")):
    """likes (the songs liked), songs (every song it learned something about), artists (leaning towards), less (artists
    and songs it picks less or never)."""
    u = who(x_token); _enter(u)
    d = music.taste()
    if what == "likes":
        return {"what": what, "items": [{**_item(s), "kind": "like"} for s in reversed(list(d["likes"].values()))]}
    if what == "songs":
        rows = sorted(d["songs"].items(), key=lambda kv: -abs(_score(kv[1])))
        return {"what": what, "items": [{"id": i, "name": r.get("title", "?"), "artist": r.get("artist", ""), "kind": "song", "score": _score(r),
                                         "marks": _marks(r), "coverUrl": music._cover((d["likes"].get(i) or {}).get("cover"))} for i, r in rows[:400]]}
    arts = sorted(((i, a) for i, a in d["artists"].items()), key=lambda kv: -_score(kv[1]))
    if what == "artists":
        return {"what": what, "items": [{"id": i, "name": a.get("name", "?"), "kind": "artist", "score": _score(a), "marks": _marks(a),
                                         "coverUrl": music._cover("ar-" + i)} for i, a in arts if _score(a) > 0]}
    if what == "less":
        items = [{"id": i, "name": a.get("name", "?"), "kind": "artist", "score": _score(a), "marks": _marks(a), "coverUrl": music._cover("ar-" + i)}
                 for i, a in reversed(arts) if _score(a) < 0]
        items += [{"id": i, "name": r.get("title", "?"), "artist": r.get("artist", ""), "kind": "song", "score": _score(r), "marks": _marks(r)}
                  for i, r in d["songs"].items() if music.unwanted({"id": i})]
        return {"what": what, "items": items}
    raise HTTPException(404, "no such list")

@public.post("/lite/v1/taste/forget")
def taste_forget(body: dict, x_token: str = Header("")):
    """{kind: "like" | "song" | "artist", id}: a like taken back, or what it learned about a song or an artist forgotten."""
    u = who(x_token); p = _enter(u)
    kind, xid = body.get("kind"), str(body.get("id", ""))
    if kind not in ("like", "song", "artist") or not xid: raise HTTPException(400, "bad value")
    with music._taste_lock:
        d = music.taste()
        if kind == "like":
            d["likes"].pop(xid, None)
            s = d["songs"].get(xid)
            if s: s["love"] = 0
        elif kind == "song": d["songs"].pop(xid, None); d["likes"].pop(xid, None)
        else: d["artists"].pop(xid, None)
        _jsave(music._taste_path(), d)
    if kind in ("like", "song"):
        with p["L"]:
            for t in p["queue"]:
                if t["id"] == xid: t.pop("liked", None)
            _bump(p)
    return {"ok": True}


# ---------------- the web app (karumusic.html + karumusic.js): the same app for iPhones and browsers ----------------
from fastapi.responses import FileResponse, RedirectResponse, Response
WEB_DIR = os.path.dirname(os.path.abspath(__file__))
ICONS_DIR = os.path.join(WEB_DIR, "karumusic-icons")
WEB_CSP = ("default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; media-src 'self' blob: data:; "
           "connect-src 'self'; frame-ancestors 'self'; base-uri 'none'; form-action 'none'; object-src 'none'")
WEB_HEADERS = {"Cache-Control": "no-cache", "X-Content-Type-Options": "nosniff", "Referrer-Policy": "no-referrer"}

@public.get("/lite/web")
def web_redirect(): return RedirectResponse("/lite/web/", status_code=308)

@public.get("/lite/web/")
def web_page():
    return FileResponse(os.path.join(WEB_DIR, "karumusic.html"), media_type="text/html", headers={**WEB_HEADERS, "Content-Security-Policy": WEB_CSP})

@public.get("/lite/web/karumusic.js")
def web_js():
    return FileResponse(os.path.join(WEB_DIR, "karumusic.js"), media_type="application/javascript", headers=WEB_HEADERS)

@public.get("/lite/web/karumusic-house.js")
def web_house_js():
    """The dashboard's Karu Music (?house=1): the house player's speaker (does nothing without ?house=1)."""
    return FileResponse(os.path.join(WEB_DIR, "karumusic-house.js"), media_type="application/javascript", headers=WEB_HEADERS)

@public.get("/lite/web/sw.js")
def web_sw():
    """The web app's service worker: keeps the app itself so it opens with no connection (songs kept on the device play)."""
    return FileResponse(os.path.join(WEB_DIR, "karumusic-sw.js"), media_type="text/javascript", headers=WEB_HEADERS)

@public.get("/lite/web/manifest.json")
def web_manifest():
    m = {"name": "Karu Music", "short_name": "Karu Music", "display": "standalone", "scope": "./", "background_color": "#08090e", "theme_color": "#08090e",
         "orientation": "portrait", "icons": [{"src": f"icon-{n}.png", "sizes": f"{n}x{n}", "type": "image/png", "purpose": "any maskable"} for n in (192, 512)]}
    return Response(json.dumps(m), media_type="application/manifest+json", headers=WEB_HEADERS)

@public.get("/lite/web/icon-{size}.png")
def web_icon(size: int):
    if size not in (180, 192, 512): raise HTTPException(404)
    return FileResponse(os.path.join(ICONS_DIR, f"icon-{size}.png"), media_type="image/png", headers={"Cache-Control": "max-age=86400"})
