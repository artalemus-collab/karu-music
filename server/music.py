"""Music: Navidrome (Subsonic API) backend + an in-memory player that the dashboard follows.

The server holds the authoritative player state; the dashboard polls /music/state and plays
the audio. Audio and covers go through short-lived HMAC-signed /music/media URLs, because an
<audio> tag can't send the token header and the https page can't load http Navidrome directly.
"""
import os, re, json, math, time, hmac, random, asyncio, difflib, hashlib, secrets, threading, contextvars
import config
from datetime import datetime
from zoneinfo import ZoneInfo
import httpx
import users
try: import persona            # inside Karu, the house assistant: its name and nicknames
except ImportError: persona = config
from fastapi import APIRouter, HTTPException, Request, Header, Depends
from fastapi.responses import StreamingResponse, FileResponse
from starlette.background import BackgroundTask

ND = config.service("navidrome")   # its address with its base path (ND_BASEURL): with the wrong path every request is
                                 # redirected to its web page instead of answering, and nothing plays ("wrong url")
CRED_FILE = config.data("navidrome.json")
KEY = secrets.token_bytes(32)          # signs media URLs; a restart invalidates old ones
BOOT = secrets.token_hex(4)            # lets the player tell a restart (rev back to 0) from a stale reply
MAXQ = 200
NOT_FOUND = "I couldn't find"

protected = APIRouter()   # api.py includes this one with the token dependency
public = APIRouter()      # signed media URLs only

# ---------------- Navidrome ----------------
_cred = None
def _creds():
    global _cred
    if _cred is None:
        try:
            with open(CRED_FILE) as f: d = json.load(f)
            _cred = (d["user"], d["pass"])
        except Exception:
            raise HTTPException(503, "Navidrome credentials missing")
    return _cred

def _auth():
    u, p = _creds(); salt = secrets.token_hex(8)
    return {"u": u, "t": hashlib.md5((p + salt).encode()).hexdigest(), "s": salt,
            "v": "1.16.1", "c": "karu-music", "f": "json"}

class NavidromeError(Exception): pass

def _sub(endpoint, **params):
    # never let httpx errors through: their text includes the URL with the auth token
    try:
        d = httpx.get(f"{ND}/rest/{endpoint}", params={**_auth(), **params}, timeout=20).json()["subsonic-response"]
    except Exception:
        raise NavidromeError("music server unreachable")
    if d.get("status") != "ok":
        raise NavidromeError("music server: " + str(d.get("error", {}).get("message", "error"))[:120])
    return d

def _post(endpoint, data):
    """Form POST (OpenSubsonic formPost): repeated ids don't fit in a URL. Same error hygiene as _sub."""
    try:
        d = httpx.post(f"{ND}/rest/{endpoint}", data={**_auth(), **data}, timeout=30).json()["subsonic-response"]
    except Exception:
        raise NavidromeError("music server unreachable")
    if d.get("status") != "ok":
        raise NavidromeError("music server: " + str(d.get("error", {}).get("message", "error"))[:120])
    return d

def _gain(s):
    """(dB, peak) of a song's ReplayGain labels (beets measures them; Navidrome hands them over), or (None, None).
    A stored track keeps its own "gain"/"peak"."""
    if s.get("gain") is not None: return s.get("gain"), s.get("peak")
    rg = s.get("replayGain") or {}
    g = rg.get("trackGain", rg.get("albumGain"))
    return (round(g, 2) if isinstance(g, (int, float)) else None), (rg.get("trackPeak") or rg.get("albumPeak") or None)

ND_DB = config.path("navidrome_db")
_gains = {"t": 0.0, "d": {}}

def gain_of(sid):
    """(dB, peak) for a song id, from Navidrome's own database (read only, reloaded every 10 min): for stored songs
    (likes, playlists, history) that were saved before they had ReplayGain labels."""
    if time.time() - _gains["t"] > 600:
        _gains["t"] = time.time()
        try:
            import sqlite3
            db = sqlite3.connect(f"file:{ND_DB}?mode=ro", uri=True, timeout=2)
            try: _gains["d"] = {i: (round(g, 2), p or None) for i, g, p in db.execute(
                    "select id, coalesce(nullif(rg_track_gain, 0), nullif(rg_album_gain, 0)), coalesce(nullif(rg_track_peak, 0), nullif(rg_album_peak, 0)) "
                    "from media_file where missing = 0 and coalesce(nullif(rg_track_gain, 0), nullif(rg_album_gain, 0)) is not null")}
            finally: db.close()
        except Exception as e: print("music: gains:", e)
    return _gains["d"].get(sid, (None, None))

def with_gain(t):
    """The track with its gain filled in when it has none."""
    if not t or t.get("gain") is not None: return t
    g, p = gain_of(t.get("id"))
    return {**t, "gain": g, "peak": p} if g is not None else t

def _track(s):
    g, pk = _gain(s)
    t = {"id": s["id"], "title": s.get("title", "?"), "artist": s.get("artist", ""), "artistId": s.get("artistId", ""),
         "album": s.get("album", ""), "albumId": s.get("albumId", ""), "duration": s.get("duration", 0), "cover": s.get("coverArt", "")}
    if g is not None: t["gain"] = g; t["peak"] = pk
    return t

def _norm(s):
    s = re.sub(r"[^a-z0-9]+", " ", (s or "").lower()).strip()
    return re.sub(r"^the ", "", s)

def _search(q):
    return _sub("search3", query=q, artistCount=5, albumCount=5, songCount=50).get("searchResult3", {})

def _album(aid):
    return _sub("getAlbum", id=aid)["album"].get("song", [])

def _artist(aid, first=None):
    albums = _sub("getArtist", id=aid)["artist"].get("album", [])[:20]
    songs = [s for a in albums for s in _album(a["id"]) if not first or s["id"] != first["id"]]
    random.shuffle(songs)
    return ([first] if first else []) + songs

def _genre(q):
    names = [g["value"] for g in _sub("getGenres").get("genres", {}).get("genre", [])]
    hit = next((g for g in names if _norm(g) == _norm(q)), None) or next((g for g in names if _norm(q) in _norm(g)), None)
    if not hit: return None, []
    songs = _sub("getSongsByGenre", genre=hit, count=MAXQ).get("songsByGenre", {}).get("song", [])
    random.shuffle(songs)
    return hit, songs

# ---------------- blocked styles ----------------
# Never chosen on its own (shuffle, the ready queue, auto-continue): the styles in config.json's "never_picked", e.g.
# ["rap", "rnb", "dance"] (musicmix.py lists the styles); none unless you say so. Asking for one by name
# ("play 2pac", "play some rap") still works. Song genre tags catch the tagged ones; artist profiles made by
# musicmix.py (local model) catch the rest, since a third of the library has no usable genre tag.
PROFILES_FILE = config.data("music_profiles.json")
STYLE_TAGS = {"rap": r"rap|hip ?hop", "rnb": r"rn?b|soul", "dance": r"dance|dancehall|disco|house|club|techno|eurodance"}   # style -> its genre tags
BLOCK_STYLES = set(config.C["never_picked"])
BLOCK_GENRE = re.compile(r"\b(?:" + "|".join(STYLE_TAGS.get(s, re.escape(s)) for s in sorted(BLOCK_STYLES)) + r")\b" if BLOCK_STYLES else r"(?!)")   # on _norm()ed tags
JUNK_GENRES = {"", "genre", "other", "unknown", "inconnu", "misc", "miscellaneous", "autres", "general unclassifiable"}
_prof = {"mtime": None, "all": {}, "blocked": set()}

def is_various(name):
    return bool(re.search(r"\b(?:various|varios|divers|unknown|inconnu|compilation)\b", _norm(name)))

_TITLE_ARTIST = re.compile(r"^(.+?)\s+[-/]\s+(.+)$")
def title_artist(s):
    """For a song filed under an unknown/various artist: the real artist from an "Artist - Title" title (a sixth of
    the library is "[Unknown Artist]" with titles like "02 - Georges Brassens - Je me suis fait tout petit")."""
    t = re.sub(r"^\d{1,3}\s*[-.]\s*", "", (s.get("title") or "").replace("_", " ").strip())
    m = _TITLE_ARTIST.match(t)
    a = m and m.group(1).strip()
    return a if a and not re.fullmatch(r"\d+", a) and not is_various(a) else None

def profile_key(s):
    """Which profile a song belongs to: its artist; for unknown/various artists the artist named in the title,
    else its album (when the album has a real name), else the song itself if its title has words ("Stir It Up");
    None when there's nothing to go on (a title that's just a number)."""
    if not is_various(s.get("artist") or ""): return s.get("artistId")
    a = title_artist(s)
    if a: return "n:" + _norm(a)
    if s.get("albumId") and s.get("album") and not is_various(s["album"]): return "al:" + s["albumId"]
    if re.search(r"[^\W\d_]{3}", re.sub(r"^\d{1,3}\s*[-.]\s*", "", s.get("title") or "")): return "s:" + s["id"]   # by its title alone
    return None

def profile_of(s):
    return profiles().get(profile_key(s))

def profiles():
    """artistId -> {"name", "style", "energy", "lang"} from musicmix.py; re-read when the file changes."""
    try: mt = os.path.getmtime(PROFILES_FILE)
    except OSError: return {}
    if mt != _prof["mtime"]:
        try:
            with open(PROFILES_FILE) as f: d = json.load(f)
            _prof.update(mtime=mt, all=d, blocked={a for a, p in d.items() if p.get("style") in BLOCK_STYLES})
        except (OSError, ValueError):
            pass
    return _prof["all"]

def blocked(s):
    profiles()
    return bool(BLOCK_GENRE.search(_norm(s.get("genre")).replace("r b", "rb"))) or profile_key(s) in _prof["blocked"]

# ---------------- taste: skips, full plays, likes, downgrades and dislikes -- one record per profile ----------------
# A song skipped in its first SKIP_EARLY_S seconds counts against it; one played to the end counts for it. A like
# counts double for it, a downgrade ("less of this") is a skip that counts even late, a dislike rules a song out
# at once. Songs whose bad marks outweigh the good by 2, and artists skipped early a lot, stop being picked on their
# own (asking for them by name still works). The owner's record (the dashboard's player, the owner) is TASTE_FILE; a
# friend's is data/music_users/<id>.taste.json, chosen by PROFILE (set per request by musiclite.py).
# Besides songs and artists a record keeps "styles" (musicmix's artist styles: what the profile leans towards),
# which prefer() uses to lean the picks, and "likes" (the songs liked, for a friend's own favourites).
TASTE_FILE = config.data("music_taste.json")
USERS_DIR = config.data("music_users")
SKIP_EARLY_S = 30
WEIGHT = {"love": 3, "full": 1, "skip": -1, "down": -2, "dislike": -4}
USERS_FILE = config.data("music_users.json")   # the profiles (musiclite.py)
DEVICE_PROFILES = {"owner", "partner"}   # Karu's own apps: the Android app, the iPhone app (the dashboard is "home")
PROFILE = contextvars.ContextVar("music_profile", default="")   # "" = "home", the dashboard's own profile
_taste = {"d": None}            # the owner's record
_taste_users = {}               # profile id -> record
_taste_lock = threading.Lock()

def profile_for(name):
    """A client's profile name (the X-Profile header: "home" the dashboard, "owner" his Android app, "partner" the iPhone app, or a
    friend's id) -> the taste id: "" for home, none or unknown, else the name if such a profile exists."""
    n = (name or "").strip().lower()
    if n in ("", "home") or not re.fullmatch(r"[a-z0-9]{2,20}", n): return ""
    if n in DEVICE_PROFILES: return n
    try:
        with open(USERS_FILE) as f: return n if n in json.load(f) else ""
    except (OSError, ValueError): return ""

TASTE_OF = {"home": "", "owner": "owner", "partner": "partner"}   # a Karu user (users.py) -> their taste id


def taste_of(me, x_profile=""):
    """Whose taste a request from a Karu app is: its token's user (users.member). The partner's and Home's own tokens are
    always theirs, whatever the header says. The owner's token may say X-Profile "home" (the house player, from his web app)
    or a Karu Music friend's id he manages; never the partner's ("owner" otherwise, as his Android app sends)."""
    if me.get("id") == "owner":
        p = profile_for(x_profile or "owner")
        return "owner" if p == "partner" else p
    return TASTE_OF.get(me.get("id"), "")

def _taste_path(uid=None):
    uid = PROFILE.get() if uid is None else uid
    return TASTE_FILE if not uid else os.path.join(USERS_DIR, uid + ".taste.json")

def _read_taste(path):
    try:
        with open(path) as f: d = json.load(f)
    except (FileNotFoundError, ValueError):
        d = {}
    for k in ("songs", "artists", "styles", "likes"): d.setdefault(k, {})
    return d

def taste(uid=None):
    uid = PROFILE.get() if uid is None else uid
    if not uid:
        if _taste["d"] is None: _taste["d"] = _read_taste(_taste_path(""))
        return _taste["d"]
    if uid not in _taste_users: _taste_users[uid] = _read_taste(_taste_path(uid))
    return _taste_users[uid]

def _note(t, field, n=1):
    """Count a skip/full play/like/downgrade/dislike for a queue track (song, artist and style), and save."""
    if not t: return
    with _taste_lock:
        d = taste()
        s = d["songs"].setdefault(t["id"], {"title": t.get("title", ""), "artist": t.get("artist", "")})
        s[field] = s.get(field, 0) + n
        if t.get("artistId") and field in ("skip", "full", "love", "down"):
            a = d["artists"].setdefault(t["artistId"], {"name": t.get("artist", "")})
            a[field] = a.get(field, 0) + n
            if field == "down": a["skip"] = a.get("skip", 0) + n   # an artist downgraded counts as skipped
        st = (profile_of(t) or {}).get("style")
        if st and st != "other": d["styles"][st] = d["styles"].get(st, 0) + WEIGHT.get(field, 0) * n
        if field == "love": d["likes"][t["id"]] = {k: t.get(k, "") for k in ("id", "title", "artist", "artistId", "album", "albumId", "duration", "cover")}
        path = _taste_path(); os.makedirs(os.path.dirname(path), exist_ok=True)
        tmp = path + ".tmp"
        with open(tmp, "w") as f: json.dump(d, f, ensure_ascii=False)
        os.replace(tmp, path)

def unwanted(s):
    d = taste()
    t = d["songs"].get(s.get("id"), {})
    if t.get("dislike") or t.get("skip", 0) + t.get("down", 0) - t.get("full", 0) - 2 * t.get("love", 0) >= 2: return True
    a = d["artists"].get(s.get("artistId"), {})
    return a.get("skip", 0) >= 6 and a.get("skip", 0) > 2 * (a.get("full", 0) + a.get("love", 0))

def affinity(s):
    """How much this profile leans towards a song: its own marks, its artist's (half), its style's (a tenth)."""
    d = taste()
    sc = lambda r: sum(WEIGHT[k] * r.get(k, 0) for k in WEIGHT)
    a = d["artists"].get(s.get("artistId"), {})
    st = (profile_of(s) or {}).get("style")
    return sc(d["songs"].get(s.get("id"), {})) + 0.5 * sc(a) + 0.1 * d["styles"].get(st, 0)

def prefer(songs):
    """The songs in a random order that leans towards what this profile likes (a weighted shuffle: a liked style
    comes first more often, never always). With too little learned yet it is just a shuffle."""
    d = taste()
    out = list(songs)
    if sum(abs(v) for v in d["styles"].values()) + len(d["songs"]) < 6:
        random.shuffle(out); return out
    key = lambda s: random.random() ** (1.0 / math.exp(max(-2.0, min(2.0, affinity(s) / 4))))
    return sorted(out, key=key, reverse=True)

# ---------------- calmer in the evening ----------------
TZ = config.TZ
CALM_FROM, CALM_UNTIL = 20, 7   # local hours: music picked on its own leaves out loud (energy 3) artists

def calm_hours(now=None):
    h = (now or datetime.now(TZ)).hour
    return h >= CALM_FROM or h < CALM_UNTIL

def auto_ok(s):
    """Fine to pick on our own (shuffle, the ready queue, auto-continue, radio): not a blocked style, not something
    skipped or disliked, and nothing loud in the evening."""
    if blocked(s) or unwanted(s): return False
    return not (calm_hours() and (profile_of(s) or {}).get("energy") == 3)

def _random_ok(size):
    """getRandomSongs without what auto_ok() leaves out."""
    return [s for s in _sub("getRandomSongs", size=size).get("randomSongs", {}).get("song", []) if auto_ok(s)]

_songs = {"t": 0.0, "list": []}
def all_songs():
    """Every song in the library (one paged empty search3), cached 10 min."""
    if time.time() - _songs["t"] > 600:
        out, off = [], 0
        while off < 50000:
            page = _sub("search3", query="", songCount=500, songOffset=off, artistCount=0, albumCount=0).get("searchResult3", {}).get("song", [])
            out += page
            if len(page) < 500: break
            off += 500
        _songs.update(t=time.time(), list=out)
    return _songs["list"]

def _style_songs(seed, exclude=()):
    """Songs by artists of the seed's style (artist profiles) and within one energy step of it, auto_ok only."""
    p = profile_of(seed)
    if not p or p["style"] == "other": return []
    return [s for s in all_songs() if s["id"] not in exclude and (q := profile_of(s))
            and q["style"] == p["style"] and abs(q["energy"] - p["energy"]) <= 1 and auto_ok(s)]

_lib = {"t": 0.0, "artists": {}, "albums": {}}
def library():
    """Normalized artist/album names -> (id, display name), refreshed every 10 min; for fuzzy matching."""
    if time.time() - _lib["t"] > 600:
        arts = {_norm(a["name"]): (a["id"], a["name"]) for i in _sub("getArtists")["artists"].get("index", []) for a in i.get("artist", [])}
        albs, off = {}, 0
        while off < 20000:
            page = _sub("getAlbumList2", type="alphabeticalByName", size=500, offset=off)["albumList2"].get("album", [])
            for a in page: albs.setdefault(_norm(a["name"]), (a["id"], f'{a["name"]} by {a.get("artist", "")}'))
            if len(page) < 500: break
            off += 500
        _lib.update(t=time.time(), artists=arts, albums=albs)
    return _lib

def _fuzzy(q, cutoff=0.78):
    """Misheard names: "red hot chilly peppers" -> Red Hot Chili Peppers."""
    nq = _norm(q)
    if len(nq) < 4: return None, []
    try: lib = library()
    except NavidromeError: return None, []
    m = difflib.get_close_matches(nq, list(lib["artists"]), n=1, cutoff=cutoff)
    if m: aid, name = lib["artists"][m[0]]; return name, _artist(aid)
    m = difflib.get_close_matches(nq, list(lib["albums"]), n=1, cutoff=cutoff)
    if m: aid, name = lib["albums"][m[0]]; return name, _album(aid)
    return None, []

def find(query, genre_first=False):
    """Free text -> (label, songs). Artist -> all their songs shuffled; album -> in order;
    song -> that song then more by the artist; 'X by Y' narrows to artist Y."""
    q = query.strip()
    if not q: return None, []
    if genre_first:
        g, songs = _genre(q)
        if songs: return f"some {g}", songs
    m = re.match(r"(.+?)\s+by\s+(.+)$", q, re.I)
    what, who = (m.group(1), _norm(m.group(2))) if m else (q, "")
    r = _search(what)
    ok = lambda name: not who or who in _norm(name)
    arts = [a for a in r.get("artist", []) if not who]
    albs = [a for a in r.get("album", []) if ok(a.get("artist", ""))]
    sngs = [s for s in r.get("song", []) if ok(s.get("artist", ""))]
    nw = _norm(what)
    exact = lambda xs, k: next((x for x in xs if _norm(x.get(k)) == nw), None)
    # candidates in priority order, tried lazily; the first that yields songs wins
    # (search can return an artist entry with no albums of its own, e.g. a stray misspelled tag)
    cands = []
    if (a := exact(arts, "name")): cands.append(lambda a=a: (a["name"], _artist(a["id"])))
    if (a := exact(albs, "name")): cands.append(lambda a=a: (f'{a["name"]} by {a.get("artist", "")}', _album(a["id"])))
    if (s := exact(sngs, "title")):
        cands.append(lambda s=s: (f'{s["title"]} by {s.get("artist", "")}', _artist(s["artistId"], s) if s.get("artistId") else [s]))
    if not who: cands.append(lambda: _fuzzy(what))
    cands += [lambda a=a: (a["name"], _artist(a["id"])) for a in arts[:3]]
    cands += [lambda a=a: (f'{a["name"]} by {a.get("artist", "")}', _album(a["id"])) for a in albs[:3]]
    if sngs: cands.append(lambda: (f'songs matching "{what}"', sngs))
    for c in cands:
        label, songs = c()
        if songs: return label, songs
    if not genre_first:
        g, songs = _genre(q)
        if songs: return f"some {g}", songs
    return None, []

# ---------------- player state ----------------
L = threading.Lock()
S = {"queue": [], "index": -1, "playing": False, "volume": 60, "rev": 0, "qid": "", "seq": 0, "seen": 0.0, "started": 0.0}
EXTEND_AT = 2       # start fetching more once this many songs are left, so it's ready before the gap
EXTEND_ADD = 15     # roughly how many songs a single extension tries to add
READY_RETRY_S = 30  # don't hammer Navidrome with getRandomSongs if it's down and the queue is empty
_extending = threading.Event()
_ready_attempt = {"t": 0.0}

def _ensure_queue_ready():
    """Some music is always queued and ready on the player, even before anyone has ever pressed play (just
    paused, not auto-started) -- so "play"/"resume" works instantly without having to say what to play."""
    with L:
        if S["queue"]: return
    if time.time() - _ready_attempt["t"] < READY_RETRY_S: return
    _ready_attempt["t"] = time.time()
    try:
        songs = _random_ok(100)
    except NavidromeError:
        return
    if not songs: return
    with L:
        if S["queue"]: return   # a real request filled it in the meantime
        S["queue"] = [_track(s) for s in songs[:MAXQ]]
        S["index"] = 0; S["playing"] = False; S["source"] = _src("shuffle", "Shuffle", "whole library")
        S["qid"] = secrets.token_hex(4); _bump(True)

def similar_pool(seeds, seen_ids, want):
    """Up to `want` auto_ok() songs like the seeds (most relevant seed last), not in seen_ids (which it extends):
    Navidrome's similar songs, then artists of the same style (profiles), then the same genre tag, then the
    library at random -- something is always found if the library has anything left at all."""
    pool = []
    def take(songs):
        for s in songs:
            if len(pool) >= want: return
            if s["id"] not in seen_ids and auto_ok(s):
                pool.append(s); seen_ids.add(s["id"])
    for seed in reversed(seeds):   # most recently played first -- most relevant to "keep this style"
        try: take(_sub("getSimilarSongs2", id=seed["id"], count=30).get("similarSongs2", {}).get("song", []))
        except NavidromeError: pass
    # the similar-songs data is thin (often just more of the same artist): blend in the same style from the profiles
    if seeds and len(pool) < want:
        try: same = _style_songs(seeds[-1], seen_ids)
        except NavidromeError: same = []
        take(random.sample(same, len(same)))
    if len(pool) < want // 2 and seeds:
        try: genre = _sub("getSong", id=seeds[-1]["id"]).get("song", {}).get("genre")
        except NavidromeError: genre = None
        if genre and _norm(genre) not in JUNK_GENRES:
            try: more = _sub("getSongsByGenre", genre=genre, count=MAXQ).get("songsByGenre", {}).get("song", [])
            except NavidromeError: more = []
            take(random.sample(more, len(more)))
    if len(pool) < want // 2:
        try: take(_random_ok(MAXQ))
        except NavidromeError: pass
    return pool

def _mixed(songs, n=None):
    """Languages alternating, no artist twice in a row (musicmix.arrange)."""
    import musicmix   # lazy: musicmix imports this module
    return musicmix.arrange(songs, profiles(), n=n or len(songs))

def _extend_queue(min_added=EXTEND_ADD):
    """Appends more songs in a similar style to the end of the queue (similar_pool), so playback never runs out
    and never jumps to a jarringly different style. Makes network calls, so it must never be invoked while
    holding L (it manages its own locking)."""
    with L:
        seeds = list(S["queue"][max(0, S["index"] - 1):S["index"] + 1])
        seen_ids = {s["id"] for s in S["queue"]}
    pool = similar_pool(seeds, seen_ids, min_added * 2)
    if not pool: return False
    pool = _mixed(prefer(pool)) or pool
    with L:
        S["queue"] += [{**_track(s), "auto": True} for s in pool]   # "auto": shown as auto-continue, see _source_text
        if len(S["queue"]) > MAXQ:   # trim already-played history off the front to stay bounded
            drop = len(S["queue"]) - MAXQ
            S["queue"] = S["queue"][drop:]
            S["index"] -= drop
        _bump()
    return True

def _maybe_extend_async():
    """Called often (every /music/state poll, every track advance): if the queue is getting low, top it up
    in the background so it's ready before the current song actually ends -- "smoothly", not a gap while a
    network call happens right at the end. _extending stops two of these from overlapping."""
    with L:
        remaining = len(S["queue"]) - S["index"] - 1
    if remaining <= EXTEND_AT and not _extending.is_set():
        _extending.set()
        def go():
            try: _extend_queue()
            finally: _extending.clear()
        threading.Thread(target=go, daemon=True).start()

def queued():
    """Something in the queue to go back to ("play" resumes it)."""
    with L: return bool(_cur())

def _cur():
    return S["queue"][S["index"]] if 0 <= S["index"] < len(S["queue"]) else None

def _bump(track_changed=False):
    S["rev"] += 1
    if track_changed: S["seq"] += 1; S["started"] = time.time()

# what started the music, shown on the dashboard ("📻 Radio Karu · like ...", "🎛 Reggae & Dub Mix")
SOURCE_ICON = {"radio": "📻", "mix": "🎛", "favourites": "❤", "shuffle": "🔀", "album": "💿", "artist": "🎤", "playlist": "📃",
               "search": "▶", "song": "▶"}

def _src(kind, label, detail=""):
    if kind == "playlist" and re.search(r"\bmix$", label or "", re.I): kind = "mix"   # musicmix.py's playlists
    return {"kind": kind, "label": label, "detail": detail}

def _source_text(src, t):
    if not src: return ""
    text = f'{SOURCE_ICON.get(src["kind"], "▶")} {src["label"]}' + (f' · {src["detail"]}' if src.get("detail") else "")
    if t and t.get("auto") and src["kind"] != "radio":   # past the end of what was asked for: auto-continue
        return f'≈ Similar music · after {src["label"]}'
    return text

def _load(songs, source=None):
    S["queue"] = [_track(s) for s in songs[:MAXQ]]; S["index"] = 0; S["playing"] = True
    S["source"] = source
    S["qid"] = secrets.token_hex(4); _bump(True)

def player_online():
    return time.time() - S["seen"] < 15

def _desc(t): return f'{t["title"]}' + (f' by {t["artist"]}' if t["artist"] else "")

def sign(kind, mid):
    exp = (int(time.time()) // 600 + 13) * 600   # 2h-2h10m, stable for 10 min so covers don't re-fetch
    sig = hmac.new(KEY, f"{kind}:{mid}:{exp}".encode(), hashlib.sha256).hexdigest()[:32]
    return f"/music/media/{kind}/{mid}?e={exp}&s={sig}"

def state():
    _ensure_queue_ready()
    _maybe_extend_async()
    with L:
        t = _cur()
        return {"boot": BOOT, "rev": S["rev"], "qid": S["qid"], "seq": S["seq"], "index": S["index"], "count": len(S["queue"]),
                "playing": S["playing"] and bool(t), "volume": S["volume"], "player_online": player_online(),
                "source": _source_text(S.get("source"), t), "source_kind": (S.get("source") or {}).get("kind", ""),
                "track": t and {**t, "stream": sign("stream", t["id"]), "coverUrl": sign("cover", t["cover"]) if t["cover"] else ""},
                "next": [_desc(x) for x in S["queue"][S["index"] + 1:S["index"] + 4]],
                "upnext": [{"title": x["title"], "artist": x["artist"], "album": x["album"],
                            "coverUrl": sign("cover", x["cover"]) if x["cover"] else ""} for x in S["queue"][S["index"] + 1:S["index"] + 4]]}

def command(cmd, query="", value=None, delta=None, seq=None, genre_first=False):
    """Run a player command; returns a short sentence to show or speak."""
    cmd = (cmd or "").lower()
    if cmd in ("play", "shuffle") and (query or "").strip():
        label, songs = find(query, genre_first)
        if not songs: return f'{NOT_FOUND} any music matching "{query.strip()}".'
        if cmd == "shuffle": random.shuffle(songs)
        with L: _load(songs, _src("search", label)); t = _cur()
        verb = "Shuffling" if cmd == "shuffle" else "Playing"
        say = f"{verb} {label}." if _norm(label) != _norm(_desc(t)) else f"{verb} {_desc(t)}."
        return say + _offline_note()
    if cmd == "playany":   # "play" / "play some music": resume what's queued, else shuffle the library
        with L: queued = bool(_cur())
        cmd = "resume" if queued else "shuffle"
    if cmd == "shuffle":
        with L:
            if len(S["queue"]) - S["index"] > 2:
                rest = S["queue"][S["index"] + 1:]; random.shuffle(rest)
                S["queue"] = S["queue"][:S["index"] + 1] + rest; S["qid"] = secrets.token_hex(4); _bump()
                return "Shuffled the queue."
        songs = _random_ok(100)
        if not songs: return "The music library looks empty."
        songs = _mixed(prefer(songs)) or songs
        with L: _load(songs, _src("shuffle", "Shuffle", "whole library")); t = _cur()
        return f"Shuffling your library, starting with {_desc(t)}." + _offline_note()
    if cmd == "radio":
        return radio(query)
    if cmd in ("love", "dislike", "down"):
        with L:
            t = _cur(); fresh = bool(t) and not t.get("liked")
            if t and cmd == "love": t["liked"] = True; _bump()   # the heart stays filled on this song; a second tap counts nothing
        if not t: return "Nothing is playing."
        if cmd == "love":
            _sub("star", id=t["id"])
            if fresh: _note(t, "love")
            return f"Saved {_desc(t)} to your favourites."
        if cmd == "down":
            _note(t, "down")
            return f"Okay, less of {t['title']}. " + command("next")
        _note(t, "dislike")
        return f"Okay, I won't pick {t['title']} again. " + command("next")
    if cmd == "favourites":
        songs = _sub("getStarred2").get("starred2", {}).get("song", [])
        if not songs: return 'You have no favourite songs yet. Say "I love this song" while one is playing.'
        songs = _mixed(songs) or songs
        with L: _load(songs, _src("favourites", "Your favourites")); t = _cur()
        return f"Playing your favourites, starting with {_desc(t)}." + _offline_note()
    if cmd in ("next", "prev", "ended"):
        with L:
            t = _cur()
            if not t: return "Nothing is playing."
            if cmd == "ended" and seq is not None and int(seq) != S["seq"]: return ""   # stale report
            i = S["index"] + (-1 if cmd == "prev" else 1)
            ran_out = i >= len(S["queue"])
            early = cmd == "next" and S["playing"] and time.time() - S["started"] < SKIP_EARLY_S
        if cmd == "ended": _note(t, "full")
        elif early: _note(t, "skip")
        if ran_out:
            # never just stop: top up with more of a similar style first (usually already prefetched by
            # _maybe_extend_async, so this rarely actually waits on a network call) before giving up
            _extend_queue()
            with L:
                i = S["index"] + 1
                if i >= len(S["queue"]):   # the library itself has nothing left to add (empty/unreachable)
                    S["playing"] = False; _bump(); return "I couldn't find more music to keep playing."
                S["index"] = i; S["playing"] = True; _bump(True)
                return f"Next: {_desc(_cur())}, keeping a similar style."
        with L:
            S["index"] = max(0, i); S["playing"] = True; _bump(True)
            return f"{'Next' if cmd != 'prev' else 'Back to'}: {_desc(_cur())}."
    with L:
        t = _cur()
        if cmd in ("pause", "resume", "toggle", "play"):
            if not t: return 'Nothing is queued. Say "play" and an artist, album, song or genre.'
            S["playing"] = (not S["playing"]) if cmd == "toggle" else cmd != "pause"
            _bump()
            return (f"Playing {_desc(t)}." + _offline_note()) if S["playing"] else "Paused."
        if cmd == "volume":
            v = S["volume"] + int(delta) if delta is not None else int(value if value is not None else S["volume"])
            S["volume"] = max(0, min(100, v)); _bump()
            return f"Volume {S['volume']}%."
        if cmd == "now":
            if not t: return "Nothing is playing."
            src = S.get("source") or {}
            on = f', on {src["label"]}' if src.get("kind") in ("radio", "mix", "favourites") and not t.get("auto") else ""
            return (f"{'This is' if S['playing'] else 'Paused on'} {_desc(t)}" + (f', from {t["album"]}' if t["album"] else "") + on + ".")
    raise HTTPException(400, "unknown music command")

RADIO_SIZE = 60

def radio(query=""):
    """Radio: songs like the current one (or like `query`), languages mixed, favourites of that style included.
    Without a query the current song keeps playing and only what comes after it changes."""
    with L: t = _cur()
    if (query or "").strip():
        label, songs = find(query)
        if not songs: return f'{NOT_FOUND} any music matching "{query.strip()}".'
        seed = songs[0]
    elif t: seed = t
    else: return 'Nothing is playing. Say "radio" with an artist or a song, or play something first.'
    seen = {seed["id"]}
    pool = similar_pool([seed], seen, RADIO_SIZE + 20)
    style = (profile_of(seed) or {}).get("style")
    if style and style != "other":
        try: stars = _sub("getStarred2").get("starred2", {}).get("song", [])
        except NavidromeError: stars = []
        stars = [s for s in stars if s["id"] not in seen and (profile_of(s) or {}).get("style") == style and auto_ok(s)]
        pool += random.sample(stars, min(10, len(stars)))
    if not pool: return "I couldn't find songs like that."
    pool = _mixed(prefer(pool), RADIO_SIZE) or pool[:RADIO_SIZE]
    name = f"Radio {persona.name()}"
    if (query or "").strip():
        with L: _load([seed] + pool, _src("radio", name, "like " + _desc(_track(seed)))); t = _cur()
        return f"{name}: songs like {_desc(_track(seed))}." + _offline_note()
    with L:
        S["queue"] = S["queue"][:S["index"] + 1] + [_track(s) for s in pool]
        S["queue"] = S["queue"][-MAXQ:] if len(S["queue"]) > MAXQ else S["queue"]
        S["index"] = S["queue"].index(t) if t in S["queue"] else 0
        S["source"] = _src("radio", name, "like " + _desc(t))
        S["qid"] = secrets.token_hex(4); _bump()
        nxt = S["queue"][S["index"] + 1] if S["index"] + 1 < len(S["queue"]) else None
    return f"{name}: more songs like {_desc(t)}" + (f", starting with {_desc(nxt)} next." if nxt else ".")

# ---------------- library browser ----------------
ID_RE = re.compile(r"[A-Za-z0-9_.-]{1,100}")
def _id(v, what="id"):
    v = str(v or "")
    if not ID_RE.fullmatch(v): raise HTTPException(400, f"bad {what}")
    return v

def _cover(c): return sign("cover", c) if c else ""

def song_item(s):
    return {"id": s["id"], "name": s.get("title", "?"), "artist": s.get("artist", ""), "artistId": s.get("artistId"), "album": s.get("album", ""),
            "albumId": s.get("albumId"), "year": s.get("year"), "duration": s.get("duration", 0), "track": s.get("track"), "coverUrl": _cover(s.get("coverArt"))}

def album_item(a):
    return {"id": a["id"], "name": a.get("name", "?"), "artist": a.get("artist", ""), "artistId": a.get("artistId"), "year": a.get("year"),
            "songCount": a.get("songCount", 0), "duration": a.get("duration", 0), "genre": a.get("genre"), "coverUrl": _cover(a.get("coverArt"))}

_all_albums = {"t": 0.0, "list": []}
def all_albums():
    """Every album (paged getAlbumList2), cached 10 min; also gives song counts per artist."""
    if time.time() - _all_albums["t"] > 600:
        out, off = [], 0
        while off < 50000:
            page = _sub("getAlbumList2", type="alphabeticalByName", size=500, offset=off)["albumList2"].get("album", [])
            out += page
            if len(page) < 500: break
            off += 500
        _all_albums.update(t=time.time(), list=out)
    return _all_albums["list"]

_artists = {"t": 0.0, "data": None}
def library_artists():
    if time.time() - _artists["t"] > 600 or not _artists["data"]:
        songs = {}
        for a in all_albums(): songs[a.get("artistId")] = songs.get(a.get("artistId"), 0) + a.get("songCount", 0)
        groups = []
        for ix in _sub("getArtists")["artists"].get("index", []):
            groups.append({"letter": ix.get("name", "#"), "artists": [{"id": a["id"], "name": a.get("name", "?"), "albumCount": a.get("albumCount", 0),
                           "songCount": songs.get(a["id"], 0), "coverUrl": _cover("ar-" + a["id"])} for a in ix.get("artist", [])]})
        _artists.update(t=time.time(), data=groups)
    return _artists["data"]

ALBUM_TYPES = {"alphabeticalByName", "newest", "recent", "frequent", "random", "byGenre"}
def _page(offset, size, cap=500):
    try: offset, size = int(offset), int(size)
    except (TypeError, ValueError): raise HTTPException(400, "bad paging")
    if offset < 0 or not 1 <= size <= cap: raise HTTPException(400, f"offset >= 0, size 1-{cap}")
    return offset, size

def _libcall(fn):
    try: return fn()
    except NavidromeError as e: raise HTTPException(502, str(e))

@protected.get("/music/library/artists")
def lib_artists():
    return _libcall(lambda: {"groups": library_artists()})

@protected.get("/music/library/artist/{aid}")
def lib_artist(aid: str):
    aid = _id(aid)
    def go():
        a = _sub("getArtist", id=aid)["artist"]
        return {"id": a["id"], "name": a.get("name", "?"), "coverUrl": _cover("ar-" + a["id"]), "albums": [album_item(x) for x in a.get("album", [])]}
    return _libcall(go)

@protected.get("/music/library/albums")
def lib_albums(type: str = "alphabeticalByName", genre: str = "", offset: int = 0, size: int = 60):
    if type not in ALBUM_TYPES: raise HTTPException(400, "unknown type")
    if type == "byGenre" and not genre.strip(): raise HTTPException(400, "genre required")
    offset, size = _page(offset, size)
    params = {"type": type, "offset": offset, "size": size, **({"genre": genre[:80]} if type == "byGenre" else {})}
    def go():
        albums = _sub("getAlbumList2", **params)["albumList2"].get("album", [])
        return {"type": type, "offset": offset, "albums": [album_item(a) for a in albums], "more": len(albums) == size}
    return _libcall(go)

@protected.get("/music/library/album/{aid}")
def lib_album(aid: str):
    aid = _id(aid)
    def go():
        a = _sub("getAlbum", id=aid)["album"]
        return {**album_item(a), "tracks": [song_item(x) for x in a.get("song", [])]}
    return _libcall(go)

@protected.get("/music/library/songs")
def lib_songs(q: str = "", offset: int = 0, size: int = 50):
    offset, size = _page(offset, size)
    q = q.strip()[:100]
    if not q: raise HTTPException(400, "search text required")
    def go():
        songs = _sub("search3", query=q, songCount=size, songOffset=offset, artistCount=0, albumCount=0).get("searchResult3", {}).get("song", [])
        return {"q": q, "offset": offset, "songs": [song_item(x) for x in songs], "more": len(songs) == size}
    return _libcall(go)

@protected.get("/music/library/genres")
def lib_genres():
    def go():
        gs = _sub("getGenres").get("genres", {}).get("genre", [])
        return {"genres": sorted([{"name": g["value"], "songCount": g.get("songCount", 0), "albumCount": g.get("albumCount", 0)} for g in gs
                                  if g.get("albumCount", 0)], key=lambda g: -g["songCount"])}
    return _libcall(go)

@protected.get("/music/library/starred")
def lib_starred():
    def go():
        s = _sub("getStarred2").get("starred2", {})
        return {"songs": [song_item(x) for x in s.get("song", [])], "albums": [album_item(x) for x in s.get("album", [])],
                "artists": [{"id": a["id"], "name": a.get("name", "?"), "coverUrl": _cover("ar-" + a["id"])} for a in s.get("artist", [])]}
    return _libcall(go)

# ---------------- playlists (only the configured user's own can be changed) ----------------
MAX_PLAYLIST = 500
def _me(): return _creds()[0].lower()

def playlists_all():
    return _sub("getPlaylists").get("playlists", {}).get("playlist", [])

def playlist_item(p):
    return {"id": p["id"], "name": p.get("name", "?"), "songCount": p.get("songCount", 0), "duration": p.get("duration", 0),
            "owner": p.get("owner"), "editable": str(p.get("owner", "")).lower() == _me(), "coverUrl": _cover(p.get("coverArt"))}

def _own(pid):
    p = next((x for x in playlists_all() if x["id"] == pid), None)
    if not p: raise HTTPException(404, "playlist not found")
    if str(p.get("owner", "")).lower() != _me(): raise HTTPException(403, "that playlist belongs to someone else")
    return p

def _name(name, pid=None):
    n = re.sub(r"\s+", " ", str(name or "")).strip()
    if not 1 <= len(n) <= 60: raise HTTPException(400, "playlist names are 1 to 60 characters")
    mine = [p for p in playlists_all() if str(p.get("owner", "")).lower() == _me() and p["id"] != pid]
    if any(p.get("name", "").strip().lower() == n.lower() for p in mine): raise HTTPException(409, f'you already have a playlist called "{n}"')
    return n

def _check_songs(ids):
    """Every id must be a real song in Navidrome (checked in parallel)."""
    from concurrent.futures import ThreadPoolExecutor
    ids = [_id(i, "song id") for i in ids]
    def ok(i):
        try: return bool(_sub("getSong", id=i).get("song"))
        except NavidromeError: return False
    with ThreadPoolExecutor(8) as ex: res = list(ex.map(ok, ids))
    bad = [i for i, good in zip(ids, res) if not good]
    if bad: raise HTTPException(400, f"unknown song id(s): {', '.join(bad[:5])}")
    return ids

def playlist_detail(pid):
    p = _sub("getPlaylist", id=pid)["playlist"]
    return {**playlist_item(p), "tracks": [song_item(x) for x in p.get("entry", [])]}

@protected.get("/music/playlists")
def pl_list():
    return _libcall(lambda: {"playlists": sorted([playlist_item(p) for p in playlists_all()], key=lambda p: p["name"].lower())})

@protected.get("/music/playlists/{pid}")
def pl_get(pid: str):
    pid = _id(pid)
    return _libcall(lambda: playlist_detail(pid))

@protected.post("/music/playlists")
def pl_create(body: dict):
    def go():
        name = _name(body.get("name"))
        ids = body.get("songIds") or []
        if not isinstance(ids, list) or len(ids) > MAX_PLAYLIST: raise HTTPException(400, f"songIds must be a list of at most {MAX_PLAYLIST}")
        ids = _check_songs(ids)
        _post("createPlaylist", {"name": name, "songId": ids})
        made = next(p for p in playlists_all() if p.get("name") == name and str(p.get("owner", "")).lower() == _me())
        return playlist_detail(made["id"])
    return _libcall(go)

@protected.patch("/music/playlists/{pid}")
def pl_update(pid: str, body: dict):
    pid = _id(pid)
    extra = set(body) - {"rename", "add", "remove_indexes"}
    if extra: raise HTTPException(400, f"unknown field(s): {', '.join(sorted(extra))}")
    def go():
        p = _own(pid)
        data = {"playlistId": pid}
        if body.get("rename") is not None: data["name"] = _name(body["rename"], pid)
        add = body.get("add") or []
        rem = body.get("remove_indexes") or []
        if not isinstance(add, list) or not isinstance(rem, list): raise HTTPException(400, "add and remove_indexes must be lists")
        count = p.get("songCount", 0)
        if any(not isinstance(i, int) or isinstance(i, bool) or not 0 <= i < count for i in rem): raise HTTPException(400, "remove index out of range")
        if count - len(set(rem)) + len(add) > MAX_PLAYLIST: raise HTTPException(400, f"a playlist can hold at most {MAX_PLAYLIST} songs")
        if add: data["songIdToAdd"] = _check_songs(add)
        if rem: data["songIndexToRemove"] = sorted(set(rem))
        if len(data) == 1: raise HTTPException(400, "nothing to change")
        _post("updatePlaylist", data)
        return playlist_detail(pid)
    return _libcall(go)

@protected.delete("/music/playlists/{pid}")
def pl_delete(pid: str):
    pid = _id(pid)
    def go():
        _own(pid); _sub("deletePlaylist", id=pid); return {"ok": True}
    return _libcall(go)

# ---------------- library player actions (added to /music/cmd; the original commands are unchanged) ----------------
LIB_CMDS = {"play_album", "play_artist", "play_playlist", "play_song", "queue_next", "queue_add", "queue_clear"}

def _songs_of(kind, xid):
    if kind == "album": a = _sub("getAlbum", id=xid)["album"]; return a.get("name", "the album"), a.get("song", [])
    if kind == "artist":
        a = _sub("getArtist", id=xid)["artist"]
        return a.get("name", "the artist"), [s for al in a.get("album", [])[:30] for s in _album(al["id"])]
    if kind == "playlist": p = _sub("getPlaylist", id=xid)["playlist"]; return p.get("name", "the playlist"), p.get("entry", [])
    s = _sub("getSong", id=xid)["song"]; return s.get("title", "the song"), [s]

def library_command(body):
    cmd = body.get("cmd")
    if cmd == "queue_clear":
        with L: S["queue"] = []; S["index"] = -1; S["playing"] = False; S["source"] = None; S["qid"] = secrets.token_hex(4); _bump(True)
        return "Cleared the queue."
    if cmd in ("play_album", "play_artist", "play_playlist", "play_song"):
        kind = cmd[5:]
        label, songs = _songs_of(kind, _id(body.get("id")))
        if not songs: return f"{label} has no songs."
        if body.get("shuffle"): random.shuffle(songs)
        with L: _load(songs, _src(kind, label))
        return f"Playing {label}" + (" on shuffle" if body.get("shuffle") else "") + "." + _offline_note()
    if cmd == "queue_next":
        label, songs = _songs_of("song", _id(body.get("songId"), "songId"))
        with L:
            if not _cur(): _load(songs, _src("song", label)); return f"Playing {label}." + _offline_note()
            S["queue"].insert(S["index"] + 1, _track(songs[0])); S["queue"] = S["queue"][:MAXQ]; _bump()
        return f"{label} plays next."
    if cmd == "queue_add":
        kind, xid = next(((k, body[f]) for k, f in (("song", "songId"), ("album", "albumId"), ("playlist", "playlistId")) if body.get(f)), (None, None))
        if not kind: raise HTTPException(400, "give songId, albumId or playlistId")
        label, songs = _songs_of(kind, _id(xid))
        with L:
            if not _cur(): _load(songs, _src(kind, label)); return f"Playing {label}." + _offline_note()
            room = MAXQ - len(S["queue"])
            S["queue"] += [_track(x) for x in songs[:max(0, room)]]; _bump()
        return f"Added {label} to the queue" + (f" ({min(len(songs), room)} of {len(songs)} songs; the queue is full)" if room < len(songs) else "") + "."
    raise HTTPException(400, "unknown music command")

# ---------------- lyrics (display only) ----------------
# Lyrics are copyrighted: they are only returned to the dashboard widget for display. They are never logged,
# never sent to an LLM, never stored in chat history or memory. The disk cache is just to avoid re-fetching.
PREFS_FILE = config.data("music_prefs.json")
LYRICS_DIR = config.data("lyrics-cache")
NO_LYRICS_RETRY = 24 * 3600   # re-check songs without lyrics once a day

def music_prefs():
    try:
        with open(PREFS_FILE) as f: p = json.load(f)
    except FileNotFoundError:
        p = {"lyrics_online": False}
        with open(PREFS_FILE, "w") as f: json.dump(p, f, indent=2)
    except ValueError:
        p = {}
    return {"lyrics_online": p.get("lyrics_online") is True}

def _lrc(text):
    """LRC text -> lines with times (seconds); lines without a timestamp are dropped."""
    out = []
    for line in str(text or "").splitlines():
        stamps = re.findall(r"\[(\d+):(\d+(?:[.:]\d+)?)\]", line)
        words = re.sub(r"\[[^\]]*\]", "", line).strip()
        for m, sec in stamps:
            out.append({"t": round(int(m) * 60 + float(sec.replace(":", ".")), 2), "text": words})
    return sorted(out, key=lambda l: l["t"])

def _plain(text):
    return [{"t": None, "text": l.strip()} for l in str(text or "").splitlines()]

def _from_navidrome(song):
    try:
        sets = _sub("getLyricsBySongId", id=song["id"]).get("lyricsList", {}).get("structuredLyrics", [])
    except NavidromeError:
        sets = []
    sets = [x for x in sets if x.get("line")]
    if sets:
        best = next((x for x in sets if x.get("synced")), sets[0])
        off = (best.get("offset") or 0) / 1000
        lines = [{"t": round(max(0, l.get("start", 0) / 1000 + off), 2) if best.get("synced") else None, "text": str(l.get("value", ""))}
                 for l in best["line"]]
        return {"source": "navidrome", "synced": bool(best.get("synced")), "lines": lines}
    try:
        v = (_sub("getLyrics", artist=song.get("artist", ""), title=song.get("title", "")).get("lyrics") or {}).get("value", "")
    except NavidromeError:
        v = ""
    if v.strip():
        synced = _lrc(v)
        return {"source": "navidrome-legacy", "synced": bool(synced), "lines": synced or _plain(v)}
    return None

def _from_lrclib(song):
    try:
        r = httpx.get("https://lrclib.net/api/get", timeout=8, headers={"User-Agent": "KaruMusic/1.0 (self-hosted)"},
                      params={"artist_name": song.get("artist", ""), "track_name": song.get("title", ""), "album_name": song.get("album", ""),
                              "duration": int(song.get("duration") or 0)})
        if r.status_code != 200: return None
        d = r.json()
    except Exception:
        return None
    if d.get("syncedLyrics"): return {"source": "lrclib", "synced": True, "lines": _lrc(d["syncedLyrics"])}
    if d.get("plainLyrics"): return {"source": "lrclib", "synced": False, "lines": _plain(d["plainLyrics"])}
    return None

def lyrics(song_id):
    if not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}", song_id or ""): raise HTTPException(400, "bad id")
    online = music_prefs()["lyrics_online"]
    os.makedirs(LYRICS_DIR, mode=0o700, exist_ok=True)
    path = os.path.join(LYRICS_DIR, song_id + ".json")
    try:
        with open(path) as f: c = json.load(f)
        if c.get("source") or (time.time() - c.get("checked", 0) < NO_LYRICS_RETRY and c.get("online") == online):
            return {k: c[k] for k in ("source", "synced", "lines")}
    except (FileNotFoundError, ValueError, KeyError):
        pass
    try:
        song = _sub("getSong", id=song_id).get("song", {})
    except NavidromeError:
        raise HTTPException(404, "song not found")
    res = _from_navidrome(song) or (_from_lrclib(song) if online else None) or {"source": None, "synced": False, "lines": []}
    with open(path, "w") as f: json.dump({**res, "checked": time.time(), "online": online}, f)
    return res

@protected.get("/music/lyrics")
def music_lyrics(id: str):
    return lyrics(id)

def _offline_note():
    return "" if player_online() else " The dashboard isn't open, so you'll hear it once it is."

# ---------------- routes ----------------
@protected.get("/music/state")
def music_state(player: int = 0):
    if player:
        S["seen"] = time.time()
    return state()

@protected.post("/music/cmd")
def music_cmd(body: dict, x_profile: str = Header(""), me: dict = Depends(users.member)):
    PROFILE.set(taste_of(me, x_profile))   # who pressed it: likes, skips and downgrades are theirs
    try:
        if body.get("cmd") in LIB_CMDS: return {"say": library_command(body), "state": state()}
        say = command(body.get("cmd"), body.get("query", ""), body.get("value"), body.get("delta"), body.get("seq"))
    except NavidromeError as e:
        raise HTTPException(502, str(e))
    except (TypeError, ValueError):
        raise HTTPException(400, "bad value")
    return {"say": say, "state": state()}

RATE_EVENTS = {"love", "down", "skip", "full", "dislike"}

@protected.post("/music/rate")
def music_rate(body: dict, x_profile: str = Header(""), me: dict = Depends(users.member)):
    """For a player that isn't the dashboard's (the phones' own): what happened to a song, for the profile of X-Profile.
    {"event": love|down|skip|full|dislike, "track": {id, title|name, artist, artistId, album, albumId, duration}}."""
    ev, t = body.get("event"), body.get("track") or {}
    if ev not in RATE_EVENTS or not isinstance(t, dict): raise HTTPException(400, "bad event")
    sid = _id(t.get("id"), "track id")
    tr = {"id": sid, "title": str(t.get("title") or t.get("name") or "")[:200], "artist": str(t.get("artist") or "")[:200],
          "artistId": str(t.get("artistId") or "")[:100], "album": str(t.get("album") or "")[:200], "albumId": str(t.get("albumId") or "")[:100],
          "duration": t.get("duration") if isinstance(t.get("duration"), (int, float)) else 0, "cover": ""}
    PROFILE.set(taste_of(me, x_profile))
    if ev == "love":
        if sid in taste()["likes"]: return {"ok": True, "already": True}
        try: _sub("star", id=sid)
        except NavidromeError as e: raise HTTPException(502, str(e))
    _note(tr, ev)
    return {"ok": True}

_aclient = httpx.AsyncClient(timeout=httpx.Timeout(20, read=60))
LOW_BR = (64, 96, 128, 192)   # br= on a stream link only ever lowers the quality, so it's outside the signature
PASS = ("content-type", "content-length", "content-range", "accept-ranges", "content-encoding", "last-modified", "etag")

TC_DIR = os.path.expanduser("~/.cache/karu-music/streams")   # whole converted songs, for Safari (music_media)
TC_MAX = 3 << 30                                              # bytes kept at most; the least recently played go first
_tc_locks = {}

def _tc_path(key): return os.path.join(TC_DIR, key + ".mp3")

def _tc_prune():
    try: fs = [(e.stat().st_mtime, e.stat().st_size, e.path) for e in os.scandir(TC_DIR) if e.name.endswith(".mp3")]
    except OSError: return
    total = sum(f[1] for f in fs)
    for _, size, path in sorted(fs):
        if total <= TC_MAX: break
        try: os.remove(path); total -= size
        except OSError: pass

async def _transcoded(params, key):
    """The whole song as Navidrome converts it, saved once (one conversion at a time per song); None if that fails."""
    path = _tc_path(key)
    lock = _tc_locks.setdefault(key, asyncio.Lock())
    async with lock:
        if os.path.exists(path): return path
        os.makedirs(TC_DIR, exist_ok=True)
        tmp = f"{path}.{secrets.token_hex(3)}.part"
        try:
            async with _aclient.stream("GET", f"{ND}/rest/stream", params=params) as r:
                if r.status_code != 200 or not r.headers.get("content-type", "").startswith("audio"): return None
                with open(tmp, "wb") as f:
                    async for b in r.aiter_raw(): f.write(b)
            if os.path.getsize(tmp) < 1024: return None
            os.replace(tmp, path)
        except Exception:
            return None
        finally:
            if os.path.exists(tmp): os.remove(tmp)
            _tc_locks.pop(key, None)
    await asyncio.to_thread(_tc_prune)
    return path

@public.get("/music/media/{kind}/{mid}")
async def music_media(kind: str, mid: str, e: int, s: str, request: Request, br: int = 0):
    if kind not in ("stream", "cover") or not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}", mid): raise HTTPException(404)
    good = hmac.new(KEY, f"{kind}:{mid}:{e}".encode(), hashlib.sha256).hexdigest()[:32]
    if e < time.time() or not hmac.compare_digest(good, s): raise HTTPException(403, "link expired")
    params = {**_auth(), "id": mid}
    if kind == "cover": params["size"] = 400
    else: params["format"] = "mp3"  # not "raw": browsers can't play some library formats (old .wma rips) --
                                     # Navidrome passes through untouched (no re-encode) when the source is
                                     # already mp3/compatible, and only actually transcodes the rest
    if kind == "stream" and br in LOW_BR: params["maxBitRate"] = br   # the phone on mobile data: smaller files, so
                                                                     # it can download songs ahead on a weak signal
    hdrs = {"Range": request.headers["range"]} if "range" in request.headers else {}
    tkey = f"{mid}-{params.get('maxBitRate', 'mp3')}"
    if kind == "stream" and hdrs and os.path.exists(_tc_path(tkey)):   # converted before: whole, so it can jump
        os.utime(_tc_path(tkey)); return FileResponse(_tc_path(tkey), media_type="audio/mpeg", headers={"Cache-Control": "no-store"})
    try:
        r = await _aclient.send(_aclient.build_request("GET", f"{ND}/rest/{'stream' if kind == 'stream' else 'getCoverArt'}",
                                                        params=params, headers=hdrs), stream=True)
    except Exception:
        raise HTTPException(502, "music server unreachable")
    ct = r.headers.get("content-type", "")
    if r.status_code not in (200, 206) or ct.startswith(("application/json", "text/xml", "application/xml")):
        await r.aclose(); raise HTTPException(404 if r.status_code in (200, 404) else 502, "media not found")
    if kind == "stream" and hdrs and r.status_code == 200 and "content-length" not in r.headers:
        # Navidrome is converting it as it goes (a smaller file, or not mp3): no length and no jumping to a byte. Safari
        # (every iPhone) only plays sound it can ask for in pieces and stumbles back to the song's start without them,
        # so for a browser asking for pieces the whole conversion is kept on disk once (a few seconds) and served from there.
        await r.aclose()
        path = await _transcoded(params, tkey)
        if path: return FileResponse(path, media_type="audio/mpeg", headers={"Cache-Control": "no-store"})
        raise HTTPException(502, "music server unreachable")
    out = {k: r.headers[k] for k in PASS if k in r.headers}
    out["Cache-Control"] = "private, max-age=3600" if kind == "cover" else "no-store"
    return StreamingResponse(r.aiter_raw(), status_code=r.status_code, headers=out, background=BackgroundTask(r.aclose))

