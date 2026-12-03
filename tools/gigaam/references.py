"""Reference files for the GigaAM and Silero VAD device tests (LocalSpeechTest).

Usage: python references.py <sherpa_model_dir> <features.onnx> <test_assets_dir> <long_1> <long_2> <long_3>

<sherpa_model_dir> is the sherpa-onnx build sherpa-onnx-nemo-transducer-punct-giga-am-v4-ru-en-2026-11-28 (the same
encoder.int8.onnx, decoder.onnx, joiner.onnx, and tokens.txt as the app). <long_n> are three longer synthetic recordings
in any format that ffmpeg reads. Needs sherpa-onnx, kaldi-native-fbank, onnxruntime, soundfile, torch, and silero-vad.

Writes into <test_assets_dir>:
- gigaam/long-<n>.wav: the long recordings as 16 kHz mono PCM16.
- gigaam/parity.json: the text of sherpa-onnx (OfflineRecognizer, nemo_transducer) for the 10 short requests in voice/ and the
  3 long recordings.
- gigaam/features.f32: the kaldi-native-fbank features of voice/explain-atom.wav with the options that sherpa-onnx sets for
  GigaAM, [T, 64] float32 little endian.
- gigaam/vad.json: for each phrase case, the speech start and end (in samples) that VADIterator of the official silero-vad
  package reports with threshold 0.5, min_silence_duration_ms 500, and speech_pad_ms 0, and the sample count at which it
  reports the end. A case is zero samples for lead_ms, short requests joined by pause_ms of zeros, then 1.5 s of zeros.

The script also runs the app pipeline in Python (the mirrored frames, features.onnx, the greedy RNN-T loop), prints each text
that differs from sherpa-onnx, and fails when its features differ from kaldi-native-fbank by 0.01 or more.
"""
import json, os, subprocess, sys
import numpy as np, onnxruntime as ort, soundfile as sf

SHORT = ['explain-moon', 'teach-japanese', 'show-rainbow', 'explain-atom', 'teach-times-seven', 'ask-largest-planet',
         'ask-photosynthesis', 'ask-seven-times-eight', 'ask-fall-asleep', 'explain-heart']
RATE, SHIFT, FRAME, BLANK, MAX_SYMBOLS = 16000, 160, 400, 1024, 10
PAUSE_MS, TAIL = 500, 24000
# Phrase cases: one request; one request after 700 ms of silence; two requests with a 300 ms pause inside (it must not end there).
VAD_CASES = [{'parts': ['explain-moon'], 'pause_ms': 0, 'lead_ms': 0}, {'parts': ['show-rainbow'], 'pause_ms': 0, 'lead_ms': 0},
             {'parts': ['teach-japanese'], 'pause_ms': 0, 'lead_ms': 700},
             {'parts': ['ask-seven-times-eight'], 'pause_ms': 0, 'lead_ms': 0},
             {'parts': ['explain-atom', 'explain-heart'], 'pause_ms': 300, 'lead_ms': 0}]


def read16(path):
    x, sr = sf.read(path, dtype='int16')
    assert sr == RATE and x.ndim == 1, path
    return x


def frames(x):
    """The frames of LocalSpeechRecognizer: 400 samples every 160, centered as Kaldi snip_edges=false, mirrored at the edges."""
    n, t = len(x), (len(x) + SHIFT // 2) // SHIFT
    idx = np.arange(t)[:, None] * SHIFT + (SHIFT // 2 - FRAME // 2) + np.arange(FRAME)[None]
    while (idx < 0).any() or (idx >= n).any():
        idx = np.where(idx < 0, -idx - 1, idx)
        idx = np.where(idx >= n, 2 * n - 1 - idx, idx)
    return x[idx].astype(np.float32)


def knf_features(x):
    import kaldi_native_fbank as knf
    o = knf.FbankOptions()
    o.frame_opts.dither = 0; o.frame_opts.snip_edges = False; o.frame_opts.remove_dc_offset = False
    o.frame_opts.preemph_coeff = 0; o.frame_opts.window_type = 'hann'; o.frame_opts.round_to_power_of_two = False
    o.mel_opts.low_freq = 0; o.mel_opts.high_freq = 8000; o.mel_opts.num_bins = 64; o.mel_opts.is_librosa = False
    fb = knf.OnlineFbank(o); fb.accept_waveform(RATE, x.tolist()); fb.input_finished()
    return np.stack([np.array(fb.get_frame(i), np.float32) for i in range(fb.num_frames_ready)])


class App:
    """The app pipeline: features.onnx, the encoder, and the greedy loop of sherpa-onnx (blank last, at most 10 symbols a frame)."""
    def __init__(self, d, features):
        s = lambda p: ort.InferenceSession(p, providers=['CPUExecutionProvider'])
        self.feat, self.enc, self.dec, self.join = s(features), s(f'{d}/encoder.int8.onnx'), s(f'{d}/decoder.onnx'), s(f'{d}/joiner.onnx')
        self.tokens = {int(i): t for t, i in (l.split() for l in open(f'{d}/tokens.txt', encoding='utf-8'))}

    def features(self, x):
        return self.feat.run(None, {'frames': frames(x.astype(np.float32) / 32768)})[0]

    def text(self, x):
        f = self.features(x)
        enc = self.enc.run(None, {'audio_signal': f, 'length': np.array([f.shape[2]], np.int64)})[0]
        h = c = np.zeros((1, 1, 320), np.float32)

        def step(y, h, c):
            return self.dec.run(None, {'x': np.array([[y]], np.int32), 'unused_x_len.1': np.array([1], np.int32), 'h.1': h, 'c.1': c})
        d, _, h, c = step(BLANK, h, c)
        out = []
        for t in range(enc.shape[2]):
            for _ in range(MAX_SYMBOLS):
                y = int(np.argmax(self.join.run(None, {'enc': enc[:, :, t:t + 1], 'dec': d})[0]))
                if y == BLANK: break
                out.append(y); d, _, h, c = step(y, h, c)
        return ''.join(self.tokens[i] for i in out).replace('▁', ' ').strip()


def sherpa(d):
    import sherpa_onnx
    rec = sherpa_onnx.OfflineRecognizer.from_transducer(encoder=f'{d}/encoder.int8.onnx', decoder=f'{d}/decoder.onnx',
        joiner=f'{d}/joiner.onnx', tokens=f'{d}/tokens.txt', num_threads=2, model_type='nemo_transducer')

    def text(x):
        s = rec.create_stream(); s.accept_waveform(RATE, x.astype(np.float32) / 32768); rec.decode_stream(s)
        return s.result.text
    return text


def vad_case(voice, case):
    pause = np.zeros(RATE * case['pause_ms'] // 1000, np.int16)
    parts = [np.zeros(RATE * case['lead_ms'] // 1000, np.int16)]
    for i, name in enumerate(case['parts']):
        if i: parts.append(pause)
        parts.append(read16(f'{voice}/{name}.wav'))
    return np.concatenate(parts + [np.zeros(TAIL, np.int16)])


def vad_reference(x):
    import torch
    from silero_vad import VADIterator, load_silero_vad
    it = VADIterator(load_silero_vad(), threshold=0.5, sampling_rate=RATE, min_silence_duration_ms=PAUSE_MS, speech_pad_ms=0)
    events = []
    for i in range(0, len(x) - 511, 512):
        e = it(torch.from_numpy(x[i:i + 512].astype(np.float32) / 32768))
        if e: events.append({**e, 'at': i + 512})
    return events


def main(model, features, assets, longs):
    os.makedirs(f'{assets}/gigaam', exist_ok=True)
    voice = f'{assets}/voice'
    for n, src in enumerate(longs, 1):
        subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', src, '-ac', '1', '-ar', str(RATE), '-sample_fmt', 's16',
                        f'{assets}/gigaam/long-{n}.wav'], check=True)
    files = [f'voice/{s}.wav' for s in SHORT] + [f'gigaam/long-{n}.wav' for n in range(1, len(longs) + 1)]
    ref, app = sherpa(model), App(model, features)
    items = []
    for f in files:
        x = read16(f'{assets}/{f}')
        text, mine = ref(x), app.text(x)
        # A feature difference of 2e-4 against kaldi-native-fbank can change one punctuation mark, so only the log shows it.
        print(f, '|', text, '|', 'same' if text == mine else f'APP: {mine}')
        items.append({'file': f, 'text': text, 'samples': len(x)})
    json.dump({'items': items}, open(f'{assets}/gigaam/parity.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

    x = read16(f'{voice}/explain-atom.wav')
    k = knf_features(x.astype(np.float32) / 32768)
    mine = app.features(x)[0].T
    print('features', k.shape, 'max diff', float(np.abs(k - mine).max()))
    assert k.shape == mine.shape and np.abs(k - mine).max() < 0.01
    k.astype('<f4').tofile(f'{assets}/gigaam/features.f32')

    cases = []
    for case in VAD_CASES:
        events = vad_reference(vad_case(voice, case))
        print(case, events)
        start = next(e['start'] for e in events if 'start' in e)
        end = next(e for e in events if 'end' in e)
        cases.append({**case, 'start': start, 'end': end['end'], 'ended_at': end['at']})
    json.dump({'pause_ms': PAUSE_MS, 'tail_samples': TAIL, 'cases': cases}, open(f'{assets}/gigaam/vad.json', 'w'), indent=1)


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:])
