"""Float16 storage: writes <export_dir>/fp16/ with the vocoder graph whose large weights are stored as float16 and cast to float32
at load, and the float32 acoustic graph. Prints the audio length and the signal-to-noise ratio against the float32 graphs for the
T1 sentences. The app ships these two files. Measured on 2026-12-03: float16 storage of the acoustic graph too (predictors kept
float32) gave 27.6 dB on the long T1 sentence, under the 30 dB bar, so the acoustic graph stays float32.

Usage: python fp16.py <export_dir> <test_assets_dir>
"""
import json, os, shutil, sys
import numpy as np, onnx
from onnx import helper, numpy_helper, TensorProto

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from references import run_graphs  # noqa: E402


def half(src, dst):
    m = onnx.load(src)
    g = m.graph; keep, casts = [], []
    for init in g.initializer:
        a = numpy_helper.to_array(init)
        if a.dtype == np.float32 and a.size >= 1024 and not init.name.startswith('pred.'):
            h = numpy_helper.from_array(a.astype(np.float16), init.name + '_f16')
            keep.append(h); casts.append(helper.make_node('Cast', [h.name], [init.name], to=TensorProto.FLOAT))
        else:
            keep.append(init)
    del g.initializer[:]; g.initializer.extend(keep)
    nodes = list(g.node); del g.node[:]; g.node.extend(casts + nodes)
    onnx.save(m, dst)


def snr_db(a, ref):
    n = min(len(a), len(ref)); e = a[:n] - ref[:n]
    return float(10 * np.log10((ref[:n] ** 2).sum() / max((e ** 2).sum(), 1e-20)))


if __name__ == '__main__':
    d, assets = sys.argv[1], sys.argv[2]
    h = f'{d}/fp16'; os.makedirs(h, exist_ok=True)
    half(f'{d}/vocoder.onnx', f'{h}/vocoder.onnx')
    shutil.copyfile(f'{d}/acoustic.onnx', f'{h}/acoustic.onnx')
    print('vocoder', os.path.getsize(f'{d}/vocoder.onnx'), '->', os.path.getsize(f'{h}/vocoder.onnx'))
    for n, item in enumerate(json.load(open(f'{assets}/silero/t1.json'))):
        a, _ = run_graphs(d, item['seq'], item['type_ids']); b, _ = run_graphs(h, item['seq'], item['type_ids'])
        print(n, dict(len_f32=len(a), len_f16=len(b), snr_db=round(snr_db(b, a), 1)))
