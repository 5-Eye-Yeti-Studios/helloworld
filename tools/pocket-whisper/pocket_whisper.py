#!/usr/bin/env python3
"""Pocket Whisper helper.

Lets 5IY Pocket, on this same phone, turn a voice-over take into words with
their times, using the Whisper you have installed in Termux. Pocket uses the
times to put the right mouth shape on the right frames, and writes the script.

Run it in Termux and leave it running while you record in Pocket:

    python pocket_whisper.py                 # the "base.en" model
    python pocket_whisper.py --model small   # slower, more accurate, any language

It only listens on 127.0.0.1 (this phone): nothing is sent anywhere.
Uses openai-whisper if it's installed, otherwise faster-whisper.
"""
import argparse
import io
import json
import sys
import time
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse


def load_engine(name, prefer):
    errors = []
    if prefer in ("auto", "openai"):
        try:
            import whisper  # openai-whisper
            model = whisper.load_model(name)

            def run(audio, lang):
                r = model.transcribe(audio, word_timestamps=True, fp16=False, language=lang or None,
                                     condition_on_previous_text=False)
                words = []
                for seg in r.get("segments", []):
                    for w in seg.get("words", []) or []:
                        words.append({"w": w["word"].strip(), "s": round(float(w["start"]), 3), "e": round(float(w["end"]), 3)})
                return r.get("text", "").strip(), words
            return "openai-whisper", run
        except Exception as e:  # not installed, or the model couldn't load
            errors.append("openai-whisper: %s" % e)
    if prefer in ("auto", "faster"):
        try:
            from faster_whisper import WhisperModel
            model = WhisperModel(name, device="cpu", compute_type="int8")

            def run(audio, lang):
                segs, _ = model.transcribe(audio, word_timestamps=True, language=lang or None)
                text, words = [], []
                for seg in segs:
                    text.append(seg.text.strip())
                    for w in seg.words or []:
                        words.append({"w": w.word.strip(), "s": round(float(w.start), 3), "e": round(float(w.end), 3)})
                return " ".join(text), words
            return "faster-whisper", run
        except Exception as e:
            errors.append("faster-whisper: %s" % e)
    sys.exit("Couldn't start Whisper:\n  " + "\n  ".join(errors) +
             "\nInstall one in Termux, e.g.  pip install openai-whisper")


def read_wav(data):
    """16-bit PCM WAV bytes -> mono float32 samples at 16 kHz (what Whisper takes)."""
    import numpy as np
    with wave.open(io.BytesIO(data)) as w:
        ch, width, rate, n = w.getnchannels(), w.getsampwidth(), w.getframerate(), w.getnframes()
        raw = w.readframes(n)
    if width != 2:
        raise ValueError("send 16-bit PCM WAV")
    a = np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0
    if ch > 1:
        a = a.reshape(-1, ch).mean(axis=1)
    if rate != 16000:
        t = np.arange(0, len(a) * 16000 // rate) * (rate / 16000.0)
        a = np.interp(t, np.arange(len(a)), a).astype(np.float32)
    return a


def main():
    ap = argparse.ArgumentParser(description="Whisper for 5IY Pocket's lip sync")
    ap.add_argument("--model", default="base.en", help="tiny, base, small… (.en for English only); default base.en")
    ap.add_argument("--port", type=int, default=8178)
    ap.add_argument("--engine", choices=["auto", "openai", "faster"], default="auto")
    args = ap.parse_args()
    print("Loading Whisper (%s)…" % args.model, flush=True)
    engine, run = load_engine(args.model, args.engine)

    class Handler(BaseHTTPRequestHandler):
        def reply(self, code, obj):
            body = json.dumps(obj).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            if urlparse(self.path).path == "/ping":
                self.reply(200, {"ok": True, "engine": engine, "model": args.model})
            else:
                self.reply(404, {"ok": False})

        def do_POST(self):
            u = urlparse(self.path)
            if u.path != "/transcribe":
                return self.reply(404, {"ok": False})
            try:
                n = int(self.headers.get("Content-Length", "0"))
                audio = read_wav(self.rfile.read(n))
                lang = (parse_qs(u.query).get("language") or [""])[0]
                t0 = time.time()
                text, words = run(audio, lang)
                print("%.1f s of voice -> %d words in %.1f s" % (len(audio) / 16000.0, len(words), time.time() - t0), flush=True)
                self.reply(200, {"ok": True, "engine": engine, "model": args.model, "text": text, "words": words})
            except Exception as e:
                self.reply(500, {"ok": False, "error": str(e)})

        def log_message(self, *a):
            pass

    srv = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print("Ready: Pocket can lip-sync now (127.0.0.1:%d, %s %s). Leave this running; Ctrl+C stops it." % (args.port, engine, args.model), flush=True)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
