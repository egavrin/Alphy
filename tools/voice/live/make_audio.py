"""Makes the recordings of talks.json with the Silero voice (stage-0 audition model) at 16 kHz into audio/.

Step 1, in the audition venv (torch):   python make_audio.py synth
Step 2, in the keyword venv (scipy):    python make_audio.py resample
Each talk uses its own voice. The name is written «+Алфи» for its stress. Commands come in the voice of each talk.
"""
import json, os, sys, wave
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
# The folder that holds the Silero v5_6_ru model file under audition/silero/ (see docs/voice-integration.md): set SILERO_STAGE0.
STAGE0 = os.environ.get("SILERO_STAGE0", os.path.join(HERE, "..", "stage-0"))
RAW, OUT = os.path.join(HERE, "audio-24k"), os.path.join(HERE, "audio")
data = json.load(open(os.path.join(HERE, "talks.json")))


def phrases():
    for talk in data["talks"]:
        late = talk["late"]
        named = "Алфи, " + late[0].lower() + late[1:]
        items = {"ask": talk["ask"], "follow": talk["follow"], "late": late, "lateNamed": named, **data["commands"]}
        for role, text in items.items():
            yield f"{talk['id']}-{role}", talk["voice"], text


def synth():
    import torch
    model = torch.package.PackageImporter(os.path.join(STAGE0, "audition/silero/v5_6_ru.pt")).load_pickle("tts_models", "model")
    os.makedirs(RAW, exist_ok=True)
    index = {}
    for name, voice, text in phrases():
        audio = model.apply_tts(text=text.replace("Алфи", "+Алфи"), speaker=voice, sample_rate=24000).numpy()
        with wave.open(os.path.join(RAW, name + ".wav"), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(24000)
            w.writeframes(np.clip(audio * 32767, -32768, 32767).astype("<i2").tobytes())
        index[name] = {"voice": voice, "text": text}
    json.dump(index, open(os.path.join(RAW, "index.json"), "w"), ensure_ascii=False, indent=1)


def resample():
    from scipy.signal import resample_poly
    os.makedirs(OUT, exist_ok=True)
    index = json.load(open(os.path.join(RAW, "index.json")))
    for name in index:
        with wave.open(os.path.join(RAW, name + ".wav")) as w:
            x = np.frombuffer(w.readframes(w.getnframes()), "<i2").astype(np.float32) / 32768
        y = resample_poly(x, 2, 3)
        with wave.open(os.path.join(OUT, name + ".wav"), "wb") as w:
            w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000)
            w.writeframes(np.clip(y * 32767, -32768, 32767).astype("<i2").tobytes())
    json.dump({"talks": data["talks"], "commands": data["commands"], "files": index},
              open(os.path.join(OUT, "talks.json"), "w"), ensure_ascii=False, indent=1)


{"synth": synth, "resample": resample}[sys.argv[1]]()
