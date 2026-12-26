"""Mixes: playlists of similar music that blend languages (French, English, ...) and leave out the styles in "never_picked" (config.json).

Library tags are too messy to group by (a third of the songs have no genre, or "genre"/"Other"), so each ARTIST
gets a profile from the local model instead: style, energy, language, and whether it's a blocked style. Profiles
are made once and kept in data/music_profiles.json (new artists are added on the next run; the music files and
their tags are never touched). music.py reads the same file to keep blocked styles out of shuffle/auto-continue.

    python musicmix.py profile    # profile artists that don't have one yet (slow-ish: local model on CPU)
    python musicmix.py build      # (re)write every mix as a Navidrome playlist
    python musicmix.py show       # what each mix would contain, without writing anything
    python musicmix.py weekly     # profile + build, logged to data/musicmix.log (cron runs this Sundays 04:00)
"""
import os, re, sys, json, random, collections
import config
import httpx
import music
try: import live                # inside Karu, the house assistant: whoever is talking to it goes first
except ImportError:
    class live:
        @staticmethod
        def wait(max_s=0): return 0

OLLAMA = config.service("ollama")
MODEL = "gemma4:e2b"   # the brain's model: already loaded, so no swapping; labelled a test set as well as qwen2.5:7b
KEEP_ALIVE = "60m"     # same as brain.py, so profiling doesn't shorten how long the brain's model stays loaded
BATCH = 6              # ~8 s a batch: a chat message to Karu waits at most that long (Ollama runs one request at a time)
PROFILES = music.PROFILES_FILE

STYLES = ["rock", "indie", "metal", "punk", "reggae", "chanson", "folk", "celtic", "pop", "blues_jazz", "calm_electronic",
          "soundtrack", "classical", "kids", "comedy", "rap", "rnb", "dance", "other"]
BLOCKED_STYLES = {"rap", "rnb", "dance"}

# name -> styles it draws from; energy is 1 calm .. 3 loud
MIXES = {
    "Rock Classics Mix": {"styles": {"rock", "punk", "blues_jazz"}},
    "Reggae & Dub Mix": {"styles": {"reggae"}},
    "Chanson, Folk & Celtic Mix": {"styles": {"chanson", "folk", "celtic"}},
    "Indie & Alternative Mix": {"styles": {"indie"}},
    "Pop & Variété Mix": {"styles": {"pop"}},
    "Calm Electronic Mix": {"styles": {"calm_electronic"}},
    "Heavy Mix": {"styles": {"metal"}},
}
# the model's clear mistakes, fixed by hand: a word-run of the artist's name -> fields to set (applied on every profile run)
OVERRIDES = {
    "malte marten": {"style": "calm_electronic", "energy": 1, "lang": "inst"},   # handpan/meditation, not dance
    "nena": {"style": "pop", "lang": "de"},
    "p nk": {"style": "pop"},
}
UNKNOWN = {"style": "other", "energy": 2, "lang": "?"}   # an artist without a profile yet
MIX_SIZE = 80
MIN_SIZE = 15          # a mix with fewer songs than this isn't written
MAX_SHARE = 0.75       # no language more than 3/4 of a mix ...
MIN_MIX = 40           # ... unless that would leave fewer songs than this
PER_ARTIST = 5         # most songs one artist can have in a mix
WINDOW = 10            # ... and at most 2 of them within any 10 songs in a row

PROMPT = """You label music artists for a home music library. For each artist return:
- style: one of """ + ", ".join(STYLES) + """
  (calm_electronic = trip-hop, lounge, chill, ambient; dance = dance-pop, disco, house, techno, club, eurodance;
   rnb = R&B, soul, neo-soul; rap = rap and hip-hop of any language; chanson = French chanson / variété française;
   celtic = celtic, pagan or medieval folk; indie = alternative / indie rock and pop; blues_jazz = blues, jazz, rock'n'roll roots)
  An artist mainly known for R&B or soul (Alicia Keys, Beyoncé, Usher) is rnb, not pop. A disco or dance-pop act
  (Boys Town Gang, Samantha Fox, Eurodance groups) is dance.
- energy: 1 (calm), 2 (medium) or 3 (loud/intense)
- lang: main singing language as a 2-letter code (fr, en, de, es, ja, ...); "inst" only if they have no vocals at all
Use what you know about the artist first; the library genres and titles are hints and are often wrong.
Answer with only a JSON object: {"artists": [{"n": <number>, "style": ..., "energy": ..., "lang": ...}, ...]}

"""


def all_songs(): return music.all_songs()


def _by_artist(songs):
    """profile key -> its songs (see music.profile_key: artist, artist named in the title, or album)."""
    d = collections.defaultdict(list)
    for s in songs:
        k = music.profile_key(s)
        if k: d[k].append(s)
    return d


def _title_key(s):
    t = re.sub(r"^\d{1,3}\s*[-.]\s*", "", s.get("title") or "")
    return music._norm(re.sub(r"\(.*?\)|\[.*?\]", "", t))


def _label(k, songs):
    """What to call a profile key when asking the model."""
    if k.startswith("n:"): return music.title_artist(songs[0])
    if k.startswith("al:"): return f'unknown artist, album "{songs[0].get("album", "")}"'
    if k.startswith("s:"): return f'unknown artist, song "{re.sub(r"^\d{1,3}\s*[-.]\s*", "", songs[0].get("title", ""))}"'
    return songs[0].get("artist", "?")


def _hint(name, songs):
    genres = collections.Counter(s.get("genre") for s in songs if s.get("genre") and music._norm(s.get("genre")) not in music.JUNK_GENRES)
    titles = list(dict.fromkeys(s.get("title", "") for s in songs))[:3]
    albums = list(dict.fromkeys(s.get("album", "") for s in songs))[:2]
    g = ", ".join(x for x, _ in genres.most_common(3)) or "none"
    return f'{name} | genres: {g} | albums: {"; ".join(albums)} | songs: {"; ".join(titles)}'


def _ask(lines):
    text = PROMPT + "\n".join(f"{i + 1}. {l}" for i, l in enumerate(lines))
    live.wait()   # (the owner talking to Karu goes first)
    r = httpx.post(OLLAMA + "/api/chat", timeout=300, json={
        "model": MODEL, "messages": [{"role": "user", "content": text}], "stream": False, "format": "json", "think": False,
        "keep_alive": KEEP_ALIVE, "options": {"temperature": 0, "num_ctx": 4096}})
    r.raise_for_status()
    d = json.loads(r.json()["message"]["content"])
    out = {}
    for a in d.get("artists", []):
        try: i = int(a.get("n")) - 1
        except (TypeError, ValueError): continue
        style = str(a.get("style", "")).strip().lower()
        if not 0 <= i < len(lines) or style not in STYLES: continue
        try: energy = max(1, min(3, int(a.get("energy", 2))))
        except (TypeError, ValueError): energy = 2
        out[i] = {"style": style, "energy": energy, "lang": str(a.get("lang", "")).strip().lower()[:4] or "?"}
    return out


def load():
    try:
        with open(PROFILES) as f: return json.load(f)
    except (FileNotFoundError, ValueError):
        return {}


def save(p):
    tmp = PROFILES + ".tmp"
    with open(tmp, "w") as f: json.dump(p, f, indent=1, ensure_ascii=False, sort_keys=True)
    os.replace(tmp, PROFILES)


def profile(limit=None, log=print):
    """Profile every artist without one (each batch is saved right away, so it can be stopped and resumed)."""
    prof = load()
    songs = _by_artist(all_songs())
    todo = [(aid, _label(aid, ss)) for aid, ss in songs.items() if aid not in prof]
    various = lambda aid, n: ":" not in aid and music.is_various(n)   # "n:"/"al:"/"s:" keys are real guesses, ask about them
    todo = [(aid, n) for aid, n in todo if not various(aid, n)] + [(aid, n) for aid, n in todo if various(aid, n)]
    if limit: todo = todo[:limit]
    # a song known only by its title: the small model can't tell who sings "Stir It Up" (it said Creed), so take the
    # profile of the same title by a known artist elsewhere in the library; otherwise "other" (left out of mixes, not blocked)
    titled = {}
    for k, ss in songs.items():
        if ":" not in k and k in prof and prof[k]["style"] != "other":
            for x in ss: titled.setdefault(_title_key(x), k)
    for k, n in [(k, n) for k, n in todo if k.startswith("s:")]:
        tk = _title_key(songs[k][0])
        src = titled.get(tk) if len(tk.split()) >= 2 else None   # one word ("War") matches the wrong song too often
        prof[k] = {**(prof[src] if src else UNKNOWN), "name": n + (f" (as by {prof[src]['name']})" if src else "")}
    todo = [(k, n) for k, n in todo if not k.startswith("s:")]
    log(f"{len(todo)} artists to profile ({len(prof)} done before)")
    for attempt in range(3):   # the small model sometimes leaves one out of a batch: those get another go
        left = [(aid, n) for aid, n in todo if aid not in prof]
        if not left: break
        if attempt: log(f"retrying {len(left)} the model skipped")
        for b in range(0, len(left), BATCH):
            chunk = left[b:b + BATCH]
            for aid, name in chunk:
                if various(aid, name):   # compilations: nothing useful to say about the "artist"
                    prof[aid] = {"name": name, "style": "other", "energy": 2, "lang": "?"}
            chunk = [(aid, n) for aid, n in chunk if aid not in prof]
            if chunk:
                try: res = _ask([_hint(n, songs[aid]) for aid, n in chunk])
                except Exception as e:
                    log(f"  model error {type(e).__name__}"); continue
                for i, (aid, name) in enumerate(chunk):
                    if i in res: prof[aid] = {"name": name, **res[i]}
            save(prof)
            log(f"  {min(b + BATCH, len(left))}/{len(left)}")
    fixed = apply_overrides(prof)
    if fixed: save(prof); log(f"overrides applied to {fixed}")
    return prof


def apply_overrides(prof):
    n = 0
    for p in prof.values():
        nm = " " + music._norm(p.get("name")) + " "
        for k, v in OVERRIDES.items():
            if f" {k} " in nm and any(p.get(f) != x for f, x in v.items()): p.update(v); n += 1
    return n


def _songs_for(styles, prof, songs):
    out = []
    for s in songs:
        p = prof.get(music.profile_key(s))
        if not p or p["style"] not in styles or music.blocked(s): continue
        if (s.get("duration") or 0) < 60: continue   # intros, skits, sound clips
        out.append(s)
    return out


def artist_key(s):
    """One key per artist however it's spelled: "Upsetters" / "The Upsetters", "Debout sur le Zinc" / "... zinc"."""
    a = s.get("artist") or ""
    return music._norm(music.title_artist(s) if music.is_various(a) else a) or s.get("artistId")


def arrange(songs, prof, n=MIX_SIZE, rng=random, max_share=None):
    """Order songs so languages alternate, no artist plays twice in a row (or more than 2 times in WINDOW songs or
    PER_ARTIST in all), and energy moves at most one step at a time when it can. With max_share, the most common
    language is held to that share of the songs, unless that would make it shorter than MIN_MIX."""
    cands = list({s["id"]: s for s in songs}.values())   # duplicates (same id) out
    seen_titles, uniq = set(), []
    for s in rng.sample(cands, len(cands)):              # the same song on two albums: keep one
        k = (artist_key(s), music._norm(re.sub(r"\(.*?\)|\[.*?\]|-.*remaster.*", "", s.get("title", ""), flags=re.I)) or s["id"])
        if k not in seen_titles: seen_titles.add(k); uniq.append(s)
    cands = uniq
    P = lambda s: prof.get(music.profile_key(s)) or UNKNOWN
    A = artist_key
    L = lambda s: P(s)["lang"] if P(s)["lang"] not in ("?", "inst") else None   # no language: fits anywhere
    # what each language can actually supply, given the per-artist cap
    by_artist = collections.Counter((L(s), A(s)) for s in cands)
    avail = collections.Counter()
    for (l, _), k in by_artist.items():
        if l: avail[l] += min(k, PER_ARTIST)
    cap = {}
    if max_share and len(avail) >= 2:   # the main language may not crowd out the rest (while the mix stays long enough)
        top, k = avail.most_common(1)[0]; others = sum(avail.values()) - k
        cap[top] = max(MIN_MIX - others, int(others * max_share / (1 - max_share)))
        avail[top] = min(k, cap[top])
        n = min(n, sum(avail.values()) + sum(1 for s in cands if not L(s)))
    # each language's share of the mix follows its share of what's available, spread evenly (a scarce language
    # every few songs all the way through, not all of it up front)
    total = sum(avail.values())
    target = {l: k / total for l, k in avail.items()} if len(avail) >= 2 else {}
    seq, per = [], collections.Counter()
    while len(seq) < n and cands:
        last = seq[-1] if seq else None
        recent = collections.Counter(A(s) for s in seq[-(WINDOW - 1):])
        share = collections.Counter(L(s) for s in seq)
        n_lang = sum(v for l, v in share.items() if l)
        best, best_score = None, None
        for c in cands:
            a = A(c); p = P(c); l = L(c)
            if (last and A(last) == a) or recent[a] >= 2 or per[a] >= PER_ARTIST: continue
            if l in cap and share[l] >= cap[l]: continue
            score = rng.random()
            if last and abs(p["energy"] - P(last)["energy"]) > 1: score += 1.5
            if target and l in target:
                score += 4 * ((share[l] + 1) / (n_lang + 1) - target[l])
                if target[l] <= 0.7 and len(seq) >= 2 and all(L(x) == l for x in seq[-2:]): score += 2
            if best_score is None or score < best_score: best, best_score = c, score
        if best is None: break
        seq.append(best); per[A(best)] += 1; cands.remove(best)
    return seq


def plan(prof=None, songs=None, rng=random):
    prof = prof if prof is not None else load()
    songs = songs if songs is not None else all_songs()
    return {name: arrange(_songs_for(m["styles"], prof, songs), prof, rng=rng, max_share=MAX_SHARE) for name, m in MIXES.items()}


def build(log=print):
    """Write every mix as a Navidrome playlist of the configured user (replacing an older one of the same name)."""
    prof = load()
    mine = {p["name"]: p for p in music.playlists_all() if str(p.get("owner", "")).lower() == music._me()}
    made = {}
    for name, seq in plan(prof).items():
        if len(seq) < MIN_SIZE:
            log(f"{name}: only {len(seq)} songs, skipped"); continue
        ids = [s["id"] for s in seq]
        if name in mine:   # createPlaylist with playlistId replaces the contents (Subsonic API)
            music._post("createPlaylist", {"playlistId": mine[name]["id"], "songId": ids})
        else:
            music._post("createPlaylist", {"name": name, "songId": ids})
        langs = collections.Counter(prof[music.profile_key(s)]["lang"] for s in seq)
        log(f"{name}: {len(seq)} songs, {len({artist_key(s) for s in seq})} artists, languages {dict(langs.most_common(4))}")
        made[name] = len(seq)
    return made


def show():
    prof = load()
    for name, seq in plan(prof).items():
        print(f"\n== {name} ({len(seq)} songs)")
        for s in seq[:25]:
            p = prof[music.profile_key(s)]
            print(f'  {p["lang"]:>4} e{p["energy"]}  {s.get("artist", "")} - {s.get("title", "")}  [{s.get("genre") or ""}]')


LOG_FILE = config.data("musicmix.log")


def weekly():
    """New artists get a profile, then every mix is rebuilt (fresh order, new songs included). For cron."""
    from datetime import datetime
    def log(msg):
        with open(LOG_FILE, "a") as f: f.write(f"{datetime.now(music.TZ):%Y-%m-%d %H:%M} {msg}\n")
    try:
        profile(log=log)
        try:   # the brain's prompt back in Ollama's cache: profiling took it (its own process, so no timer)
            import brain; brain.warm()
        except Exception: pass
        build(log=log)
    except Exception as e:   # NavidromeError / Ollama down: say so in the log (never the URL: it carries the auth token)
        log(f"failed: {type(e).__name__}: {str(e)[:200] if isinstance(e, music.NavidromeError) else ''}")
        sys.exit(1)


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else ""
    if cmd == "weekly": weekly()
    elif cmd == "profile": profile(int(sys.argv[2]) if len(sys.argv) > 2 else None)
    elif cmd == "build": build()
    elif cmd == "show": show()
    else: print(__doc__)
