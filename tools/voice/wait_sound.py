"""Writes the wait sound of the voice mode on the phone (split voice design, section 2): a soft tone and a pause, 0.8 s in all.

The engine plays it in a loop from the end of a phrase until the first sentence of the answer starts. It is not speech.
Usage: python3 -I tools/voice/wait_sound.py app/src/main/assets/voice/wait.wav
The output is 24 kHz mono PCM16 WAV with a plain 44-byte header, the rate of the Silero voice.
"""
import math
import struct
import sys
import wave

RATE = 24000
TONE_S = 0.22
PAUSE_S = 0.58
FREQS = (523.25, 784.0)  # C5 and G5: a soft open fifth
LEVEL = 0.12


def samples():
    n = int(TONE_S * RATE)
    fade = int(0.04 * RATE)
    out = []
    for i in range(n):
        env = min(1.0, i / fade, (n - i) / fade)
        value = sum(math.sin(2 * math.pi * f * i / RATE) for f in FREQS) / len(FREQS)
        out.append(int(LEVEL * env * value * 32767))
    out += [0] * int(PAUSE_S * RATE)
    return out


def main(path):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(struct.pack("<%dh" % len(data := samples()), *data))


if __name__ == "__main__":
    main(sys.argv[1])
