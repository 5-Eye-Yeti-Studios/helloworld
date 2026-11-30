# Pocket Whisper helper (Termux)

> **You no longer need Termux.** Whisper is built into 5IY Pocket. In a drawing with a 3D rig, open
> **Face ☺ › Voice-over and lip sync… › Whisper on this phone…**, then either download Whisper small
> or base (once), or choose a whisper.cpp model file you already have (`ggml-….bin`, such as
> `ggml-small.en-q5_1.bin`). This helper is only for people who'd rather keep using Whisper in Termux.

5IY Pocket lip-syncs voice-overs. Whisper, running in Termux on the same phone, hears the words in a
take and when each was said. Pocket then puts the right mouth on each frame and writes the take's
script. `pocket_whisper.py` is the small helper that lets Pocket ask Whisper. It only listens on
`127.0.0.1`, so nothing leaves the phone.

## Set it up (once)

1. You need Whisper installed in Termux: `openai-whisper`, or `faster-whisper`.
2. In Pocket, open a drawing with a 3D rig and tap **Face ☺**, then **Voice-over and lip sync…**, then
   **Whisper in Termux…**, then **Save the helper to Downloads**. That writes `pocket_whisper.py` to
   Downloads. (Or copy this folder's `pocket_whisper.py` there yourself.)
3. In Termux, give it access to your storage (once): `termux-setup-storage`

## Each time you record

Start the helper in Termux and leave it running:

```
termux-wake-lock
python ~/storage/downloads/pocket_whisper.py --model base.en
```

`termux-wake-lock` stops Android from putting Termux to sleep. It prints **Ready** when Whisper has
loaded. In Pocket, **Whisper in Termux… › Test** checks that Pocket can reach it.

### Choosing a model and engine

| Option | What it does |
|---|---|
| `--model base.en` | Quick, English only. This is the default. |
| `--model tiny.en` | Quicker still, less accurate. |
| `--model small` | Slower; works in other languages. |
| `--engine openai` | Use openai-whisper only. |
| `--engine faster` | Use faster-whisper only. |
| `--port 8178` | The port to listen on (8178 is the default). If you change it, change Pocket's **Address** to match. |

### Starting it from Pocket (optional)

Pocket's **Start it in Termux from here** button needs two things:

- `allow-external-apps = true` in `~/.termux/termux.properties`
- Pocket given Termux's "Run commands in Termux environment" permission in Android's settings

## What it does

- `GET /ping` answers `{"ok": true, "engine": …, "model": …}`.
- `POST /transcribe` takes a 16-bit mono WAV (any sample rate; Pocket sends 16 kHz). An optional
  `?language=xx` picks the language. It answers with `{"text": …, "words": [{"w": "hello", "s": 0.21, "e": 0.52}, …]}`:
  each word with its start and end in seconds.

The audio is passed to Whisper directly, so ffmpeg isn't needed.

## Without Whisper

Pocket still lip-syncs, more roughly:

- **Type the words:** Pocket lines them up with the loud parts of your voice.
- **Rough mouths from loudness:** the mouth opens wider the louder you speak, and its shape follows
  how bright the sound is.
