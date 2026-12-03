"""Exports the Silero v5_6_ru voice for the app: two ONNX graphs and the accentor data.

Usage: python export.py <v5_6_ru.pt> <out_dir>

acoustic.onnx: token ids, speaker id, sentence type ids -> mel [1, 192, F]. Inside: both predictors, the duration and pitch glue
of the TorchScript forward (no SSML, no emphasis), the encoder, the length regulator, and the decoder.
vocoder.onnx: mel [1, 192, F] -> PCM [F * 300] at 24 kHz. Inside: the vocoder, the inverse real DFT as one matrix product with
the window folded in, the overlap-add and its window envelope, and band 0 of the PQMF filter with its tanh guard.
The app runs the vocoder in chunks with context frames, so the PQMF tanh guard looks at one chunk, not the whole sentence.
accentor.bin and accentor_ngrams.txt: the stress accentor of the package (see SileroAccentor.kt for the format).
The exported files are adapted from the Silero model, so they are under its license, CC BY-NC-SA 4.0: no commercial use.
"""
import math, os, struct, sys
import numpy as np, torch, torch.nn as nn, torch.nn.functional as F

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from silero_eager import build  # noqa: E402

NFFT, HOP = 2400, 600


def load_package(path):
    imp = torch.package.PackageImporter(path)
    model = imp.load_pickle('tts_models', 'model')
    return model, model.packages[0]


class Acoustic(nn.Module):
    def __init__(s, G):
        super().__init__(); s.pred, s.enc, s.dec = G['pred'], G['enc'], G['dec']

    def forward(s, seq, spk, type_ids):
        ld, p = s.pred(seq, spk, type_ids, torch.zeros_like(seq))
        d = torch.round(torch.clamp(torch.exp(ld) - 1, min=0))[0]
        L = d.shape[0]; i = torch.arange(L)
        inf = torch.full_like(d, float('inf'))
        # cap_sos 5 and fx_durs of the TorchScript forward: last token 7, eos-1 forced to 13, eos-2 capped at 13
        cap = torch.where(i == 0, 5.0, torch.where(i == L - 1, 7.0, torch.where(i == L - 3, 13.0, inf)))
        d = torch.where(i == L - 2, 13.0, torch.minimum(d, cap))
        p = torch.where(p.abs() < 0.001, 0.0, p)
        e = s.enc(seq, spk, p)[0]
        x = torch.repeat_interleave(e, d.long(), dim=0).unsqueeze(0)
        return s.dec(x)


class Vocoder(nn.Module):
    def __init__(s, voc, window, H):
        super().__init__(); s.voc = voc
        m = np.arange(NFFT); k = np.arange(NFFT // 2 + 1)
        # Small tables: the graph builds the [2402, 2400] inverse DFT basis from them, so the file does not hold 23 MB of it.
        s.register_buffer('cos', torch.from_numpy(np.cos(2 * np.pi * m / NFFT)).float())
        s.register_buffer('sin', torch.from_numpy(np.sin(2 * np.pi * m / NFFT)).float())
        s.register_buffer('c', torch.from_numpy(np.where((k == 0) | (k == NFFT // 2), 1.0, 2.0) / NFFT).float())
        s.register_buffer('w', window.float().clone())
        s.register_buffer('w2', (window.double() ** 2).float().reshape(4, HOP))
        s.register_buffer('H', H[:1].clone())

    def basis(s):
        """[2402, 2400]: [re | im] @ basis = irfft(re + i*im, 2400) * window."""
        idx = (torch.arange(NFFT // 2 + 1)[:, None] * torch.arange(NFFT)[None, :]) % NFFT
        cw = s.c[:, None] * s.w[None, :]
        return torch.cat([s.cos[idx] * cw, -s.sin[idx] * cw], 0)

    def forward(s, mel):
        re, im = s.voc(mel)
        frames = torch.cat([re, im], 1)[0].transpose(0, 1) @ s.basis()  # [F, 2400]
        Fr = frames.shape[0]
        f = frames.reshape(Fr, 4, HOP)
        y = sum(F.pad(f[:, k], (0, 0, k, 3 - k)) for k in range(4)).reshape(-1)
        ones = torch.ones(Fr, HOP)
        env = sum(F.pad(ones * s.w2[k], (0, 0, k, 3 - k)) for k in range(4)).reshape(-1)
        pad = (NFFT - HOP) // 2
        a48 = y[pad:-pad] / env[pad:-pad]
        x = F.conv1d(a48[None, None], s.H, None, 2, 31)[0, 0]
        return torch.where(x.abs().max() <= 1.0, x, torch.tanh(x))


def export_graphs(M, out):
    G = build(M)
    V = M.vocoder
    ac = Acoustic(G).eval(); vc = Vocoder(G['voc'], V.head.istft.window, V.pqmf_2.H).eval()
    seq = torch.randint(11, 44, (1, 40)); seq[0, 0] = 2; seq[0, -1] = 1
    spk = torch.tensor([4]); tid = torch.zeros(1, 40, dtype=torch.long)
    with torch.no_grad():
        mel = ac(seq, spk, tid)
    L = torch.export.Dim('L', min=3, max=1200); Fr = torch.export.Dim('F', min=1, max=4998)
    torch.onnx.export(ac, (seq, spk, tid), f'{out}/acoustic.onnx', input_names=['seq', 'spk', 'type_ids'], output_names=['mel'],
                      dynamo=True, dynamic_shapes=({1: L}, None, {1: L}), opset_version=18, external_data=False)
    torch.onnx.export(vc, (mel,), f'{out}/vocoder.onnx', input_names=['mel'], output_names=['pcm'],
                      dynamo=True, dynamic_shapes=({2: Fr},), opset_version=18, external_data=False)
    return ac, vc


def export_accentor(pm, out):
    """accentor.bin, little endian: magic 'SACC', version 1, n-gram count N, dim D, scale, zero point, int8 codes [N*D],
    then for stress and yo: 4 layers of (out, in, weight[out*in], bias[out]) as float32, then the exceptions count E and E rows
    of (utf-8 length, utf-8 word, stress char index, yo char index). accentor_ngrams.txt holds the N n-grams, one per line."""
    acc = pm.accentor.accentor
    m = acc.model
    w = m.embedding.weight.detach().double()
    scale, zp = float(m.scale), float(m.zero_point)
    q = np.round(w.numpy() / scale + zp)
    assert np.abs(q.min()) <= 128 and q.max() <= 127, (q.min(), q.max())
    assert torch.equal((scale * (torch.from_numpy(q).float() - zp)).float(), (m.scale * (torch.from_numpy(q).float() - m.zero_point)).float())
    grams = sorted(m.embedding.ngram_dict.items(), key=lambda kv: kv[1])
    assert [i for _, i in grams] == list(range(len(grams)))
    assert all('\n' not in g and g == g.strip() for g, _ in grams)
    with open(f'{out}/accentor_ngrams.txt', 'w', encoding='utf-8') as f:
        f.write('\n'.join(g for g, _ in grams))
    with open(f'{out}/accentor.bin', 'wb') as f:
        f.write(b'SACC'); f.write(struct.pack('<iiiff', 1, q.shape[0], q.shape[1], float(m.scale), float(m.zero_point)))
        f.write(q.astype(np.int8).tobytes())
        for clf in (m.stress_clf, m.yo_clf):
            for layer in (getattr(clf, str(i)) for i in (0, 2, 4, 6)):
                W = layer.weight.detach().float().numpy(); b = layer.bias.detach().float().numpy()
                f.write(struct.pack('<ii', *W.shape)); f.write(W.astype('<f4').tobytes()); f.write(b.astype('<f4').tobytes())
        f.write(struct.pack('<i', len(acc.exceptions)))
        for word, (stress, yo) in acc.exceptions.items():
            b = word.encode('utf-8'); f.write(struct.pack('<i', len(b))); f.write(b); f.write(struct.pack('<ii', stress, yo))


if __name__ == '__main__':
    torch.set_grad_enabled(False)
    package, out = sys.argv[1], sys.argv[2]
    os.makedirs(out, exist_ok=True)
    model, pm = load_package(package)
    model.apply_tts(text='Привет.', speaker='xenia', sample_rate=24000)  # unpacks the quantized weights
    export_graphs(pm.models[0], out)
    export_accentor(pm, out)
    for name in sorted(os.listdir(out)): print(name, os.path.getsize(f'{out}/{name}'))
