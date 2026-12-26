<h1 align="center">Karu Music</h1>

<p align="center"><b>Your own songs, in an app you'll like using.</b><br>On the web and on Android, from a small computer at home.</p>

<p align="center"><img src="docs/pictures/phones.png" alt="The player, the home page and the albums" width="860"></p>

Put your music on your own server and get what the big apps do well: mixes that learn, a radio that keeps going, playlists
from a sentence. No subscription, no ads, nobody watching what you play.

## What it does

- **It learns.** Songs you finish, like or skip change what comes next. You can see everything it noted, and make it forget.
- **Playlists from a sentence.** "Something calm for cooking", made from your own library.
- **A profile for each friend.** Send an invite: they get their own queue, likes and history, and see nothing else of your server.
- **Listen together**, share playlists, and keep music on the phone for the road.
- **Friends can send songs.** They wait in a folder until you add them.
- **The good details:** lyrics, crossfade, even volume, a sleep timer, and pictures that move with the music.

## The Android app

<p align="center"><img src="docs/pictures/android.png" alt="The Android app: Home, the mixes and moods, and the library" width="760"></p>

A real app, not the web page in a frame. It plays with the screen off, takes music along for the road, and tells you when a
friend shares a playlist. One build works for everyone: paste the invite and you're in. [Get it on your phone](docs/ANDROID.md).

## Start

You need Linux, Python 3.11 or newer, and [Navidrome](https://www.navidrome.org), the music server it plays from.

**1. Install.**

```bash
git clone https://github.com/artalemus-collab/karu-music.git
cd karu-music
./install.sh
```

**2. Start Navidrome** with your songs in `~/music` (skip this if you already run it):

```bash
docker compose -f deploy/navidrome.yml up -d
```

Open <http://127.0.0.1:4533/music>, make your account, then give Karu Music that login:

```bash
(umask 077; echo '{"user": "YOUR NAME", "pass": "YOUR PASSWORD"}' > data/navidrome.json)
```

**3. Run it.**

```bash
cd server && ../venv/bin/uvicorn app:app --host 127.0.0.1 --port 8710 --no-proxy-headers
```

Open <http://127.0.0.1:8710> and paste the key from `data/token`. To start it with the computer: `./install.sh service`.

Your name, the time zone and Navidrome's address are in `config.json`. Everything you can set is at the top of
[`server/config.py`](server/config.py).

## Next

- **Invite friends:** the page `/friends` writes the message to send.
- **Use it on your phone, or away from home:** [docs/INTERNET.md](docs/INTERNET.md)
- **Playlists from a sentence, mixes by style:** install [Ollama](https://ollama.com), then `ollama pull gemma4:e2b`.

For the mixes, the model first sorts your artists by style: `cd server && ../venv/bin/python musicmix.py weekly`. Run it again
when you've added music.

## The Karu family

Three projects. Each works alone, and they get on well together.

- **Karu Music**, this one.
- [**Karu-tube**](https://github.com/artalemus-collab/karu-tube): YouTube where you say what you want more and less of.
- [**Karu**](https://github.com/artalemus-collab/karu-assistant): a talking house assistant with a living dashboard. With Karu Music next to it, you can ask it for a song.

## Thanks

[Navidrome](https://www.navidrome.org) serves the music, [Ollama](https://ollama.com) understands the sentences,
[LRCLIB](https://lrclib.net) has the lyrics and [FastAPI](https://fastapi.tiangolo.com) carries it all.

The songs, artists and covers in the pictures are made up.

## Licence

[GNU AGPL 3.0](LICENSE). Use it, change it, share it. If you run a changed version for other people, share your changes with them too.
