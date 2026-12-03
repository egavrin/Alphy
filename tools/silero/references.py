"""Reference files for the Silero device tests (SileroVoiceTest), made by the official Python package.

Usage: python references.py <v5_6_ru.pt> <export_dir> <test_assets_dir>

T1 (silero/t1.json and silero/t1_<n>.pcm, 16-bit little endian at 24 kHz): three sentences spoken by the official apply_tts
with speaker xenia at 24000 Hz, with the token ids, sentence type ids, and durations that the package gave its model. The number
sentence keeps its raw text and the text with the number in words: apply_tts drops digits, so it gets the words.
T2 (silero/t2.json): the stress marks of the package accentor (AccentorNgram, no homograph model) for common words and sentences.
Every T1 sentence and T2 item must give the same marks with and without the homograph model, or the script fails or drops it.
The script also checks the exported graphs (ONNX Runtime, the chunked vocoder path of the app) and a Python copy of the n-gram
lookup against the TorchScript accentor, and prints the values.
"""
import json, os, random, re, struct, sys
import numpy as np, onnxruntime as ort, torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from export import load_package  # noqa: E402

SPEAKER, SPEAKER_ID, RATE = 'xenia', 4, 24000
# Chunks of the app (SileroVoice.kt): the first core has 40 frames, then 200, each with 32 context frames on both sides.
FIRST, CORE, CONTEXT, SAMPLES = 40, 200, 32, 300
T1 = [
    {'raw': 'Мне 25 лет, и я люблю читать книги.', 'text': 'Мне двадцать пять лет, и я люблю читать книги.'},
    {'raw': 'Почему небо днём голубое?', 'text': 'Почему небо днём голубое?'},
    {'raw': 'Когда тёплый весенний ветер приносит в лес первые грозы, деревья быстро покрываются молодыми зелёными листьями, '
            'а птицы начинают строить гнёзда и петь по утрам.'},
]


def chunks(frames):
    a, out = 0, []
    while a < frames:
        b = min(frames, a + (FIRST if a == 0 else CORE)); out.append((a, b)); a = b
    return out


def run_graphs(d, seq, tids):
    so = ort.SessionOptions(); so.intra_op_num_threads = 2
    ac = ort.InferenceSession(f'{d}/acoustic.onnx', so); vc = ort.InferenceSession(f'{d}/vocoder.onnx', so)
    mel = ac.run(None, {'seq': np.array([seq]), 'spk': np.array([SPEAKER_ID]), 'type_ids': np.array([tids])})[0]
    F = mel.shape[2]; parts = []
    for a, b in chunks(F):
        s, e = max(0, a - CONTEXT), min(F, b + CONTEXT)
        pcm = vc.run(None, {'mel': np.ascontiguousarray(mel[:, :, s:e])})[0]
        parts.append(pcm[(a - s) * SAMPLES:(b - s) * SAMPLES])
    return np.concatenate(parts), F


def corr(a, b):
    n = min(len(a), len(b)); return float(np.corrcoef(a[:n], b[:n])[0, 1])


def word_ngrams(word):
    t = f'<{word}>'
    grams = [t[i:i + n] for n in range(1, len(word) + 4) for i in range(len(t) - n + 1)]
    return grams + ([word] if len(word) < 1 else [])


def python_logits(m, words):
    """The Python copy of NewFastTextEmbeddingBag and the two classifiers, checked against the TorchScript model."""
    d = m.embedding.ngram_dict; W = m.embedding.weight
    rows = []
    for w in words:
        ids = [d[g] for g in word_ngrams(w) if g in d] or [d['UNK']]
        rows.append(W[ids].mean(0))
    x = torch.stack(rows)
    return m.stress_clf(x), m.yo_clf(x)


def main(package, export_dir, assets):
    torch.set_grad_enabled(False)
    out = f'{assets}/silero'; os.makedirs(out, exist_ok=True)
    model, pm = load_package(package)
    model.apply_tts(text='Привет.', speaker=SPEAKER, sample_rate=RATE)
    full, ngram = pm.accentor, pm.accentor.accentor
    tts = pm.models[0]
    cap = {}

    class Spy:
        def __getattr__(self, k): return getattr(tts, k)

        def __call__(self, **kw):
            cap.clear(); cap.update(kw); r = tts(**kw); cap['durs'] = r[1]; return r

    t1 = []
    for n, item in enumerate(T1):
        text = item.get('text', item['raw'])
        prepared = pm.prepare_text_input(text, None)[0]
        assert full(prepared) == ngram(prepared), f'homograph model changes T1 sentence {n}'
        pm.models[0] = Spy()
        audio = model.apply_tts(text=text, speaker=SPEAKER, sample_rate=RATE).numpy()
        pm.models[0] = tts
        seq = cap['sequence'][0].tolist(); tids = cap['type_ids'][0].tolist()
        durs = [int(x) for x in cap['durs'].reshape(-1).tolist()]
        mine, frames = run_graphs(export_dir, seq, tids)
        check = dict(frames=frames, sum_durs=sum(durs), len_ref=len(audio), len_graphs=len(mine), corr=round(corr(mine, audio), 6))
        print('T1', n, json.dumps(check))
        assert sum(durs) == frames and len(mine) == len(audio)
        pcm = np.clip(np.round(audio * 32767), -32768, 32767).astype('<i2')
        pcm.tofile(f'{out}/t1_{n}.pcm')
        t1.append(dict(raw=item['raw'], text=text, accented=ngram(prepared), seq=seq, type_ids=tids, durations=durs,
                       samples=len(audio), speaker=SPEAKER))
    json.dump(t1, open(f'{out}/t1.json', 'w'), ensure_ascii=False, indent=1)

    # T2: words of the package itself. The exceptions, the vocabulary of its homograph tokenizer (model path), one-vowel words,
    # words that get ё, and words with -то.
    rnd = random.Random(5)
    homo = set(full.homosolver.homodict) | set(full.homosolver.yohomodict)
    exc = sorted(w for w in ngram.exceptions if w not in homo and re.fullmatch('[а-яё]+', w))
    vocab = sorted(w for w in full.homosolver.tokenizer.vocab if re.fullmatch('[а-я]{2,}', w) and w not in homo and w not in ngram.exceptions)
    vowels = set('аоуыэиеяёю')
    words = rnd.sample(exc, 60) + rnd.sample(vocab, 160)
    words += rnd.sample([w for w in vocab if sum(c in vowels for c in w) == 1], 15)
    words += [w for w in rnd.sample(vocab, 3000) if 'ё' in ngram(w)][:15]
    words += [f'{w}-то' for w in ('кто', 'что', 'где', 'как', 'когда', 'какой', 'чей', 'куда')] + ['из-за', 'по-русски', 'кое-что']
    words = [w for w in dict.fromkeys(words) if full(w) == ngram(w)]
    sentences = []
    for i in range(24):
        ws = rnd.sample(vocab, rnd.randint(5, 10))
        if i % 3 == 0: ws[0] = ws[0].capitalize()
        s = ' '.join(ws[:3]) + ', ' + ' '.join(ws[3:-1]) + ('-то ' if i % 4 == 1 else ' ') + ws[-1] + rnd.choice(['.', '?', '!', '…'])
        sentences.append(s)
    sentences = [s for s in sentences if full(s) == ngram(s)][:20]
    sl, yl = ngram.model([re.sub(ngram.re_cond, '', w.lower()) for w in words])
    pl, py = python_logits(ngram.model, [re.sub(ngram.re_cond, '', w.lower()) for w in words])
    rel = max(float(((a - b).abs() / a.abs().amax(1, keepdim=True)).max()) for a, b in ((sl, pl), (yl, py)))
    print('T2 python n-gram copy: largest difference relative to the largest output', rel)
    # The outputs reach 1e4 to 1e5, so float32 sums differ in the last bits. The predictions must not differ.
    assert rel < 1e-4 and torch.equal(sl.argmax(1), pl.argmax(1)) and torch.equal(yl.argmax(1), py.argmax(1))
    t2 = dict(words=[[w, ngram(w)] for w in words], sentences=[[s, ngram(s)] for s in sentences])
    print('T2 words', len(t2['words']), 'sentences', len(t2['sentences']))
    assert len(t2['words']) >= 200 and len(t2['sentences']) >= 20
    json.dump(t2, open(f'{out}/t2.json', 'w'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    main(*sys.argv[1:4])
