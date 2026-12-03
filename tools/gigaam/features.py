"""Exports the feature step of the GigaAM v4 recognizer as a small ONNX graph (app/src/main/assets/gigaam/features.onnx).

Usage: python features.py <out_file>

The app gives the graph the frames of the audio, [T, 400] float32 samples in [-1, 1]: 25 ms frames every 10 ms, with the
edges of the audio mirrored as Kaldi does for snip_edges=false (LocalSpeechRecognizer.frames). The graph gives the log-mel
features [1, 64, T] that the encoder takes. The parameters are the ones that sherpa-onnx sets for a GigaAM model
(offline-recognizer-transducer-nemo-impl.h, features.h): no dither, no DC removal, no pre-emphasis, a periodic Hann window of 400
samples, a 400-point DFT (no padding to a power of two), 64 Kaldi mel bins from 0 to 8000 Hz, the power spectrum, and
log(max(energy, FLT_EPSILON)). Inside: the real DFT as two matrix products with the window folded in, the mel matrix, the
floor, and the log. references.py checks the graph against kaldi-native-fbank with the same options.
"""
import sys
import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

N, BINS, RATE, LOW, HIGH = 400, 64, 16000, 0.0, 8000.0


def window():
    # kaldi-native-fbank "hann" is the periodic window: 0.5 - 0.5 cos(2 pi i / N)
    return 0.5 - 0.5 * np.cos(2 * np.pi * np.arange(N) / N)


def mel(f):
    return 1127.0 * np.log(1.0 + f / 700.0)


def mel_matrix():
    """Kaldi MelBanks: triangles on the mel scale over the FFT bins below the Nyquist bin, which gets no weight."""
    fft_bins = N // 2
    width = RATE / N
    low, high = mel(LOW), mel(HIGH)
    delta = (high - low) / (BINS + 1)
    m = np.zeros((fft_bins + 1, BINS))
    for b in range(BINS):
        left, center, right = low + b * delta, low + (b + 1) * delta, low + (b + 2) * delta
        for i in range(fft_bins):
            x = mel(width * i)
            if left < x < right:
                m[i, b] = (x - left) / (center - left) if x <= center else (right - x) / (right - center)
    return m.astype(np.float32)


def dft_matrices():
    k = np.arange(N // 2 + 1)
    n = np.arange(N)[:, None]
    angle = 2 * np.pi * n * k / N
    w = window()[:, None]
    return (w * np.cos(angle)).astype(np.float32), (w * -np.sin(angle)).astype(np.float32)


def numpy_features(frames):
    """The same computation in numpy, for references.py."""
    cos, sin = dft_matrices()
    power = (frames @ cos) ** 2 + (frames @ sin) ** 2
    return np.log(np.maximum(power @ mel_matrix(), np.finfo(np.float32).eps)).T[None].astype(np.float32)


def build():
    cos, sin = dft_matrices()
    nodes = [
        helper.make_node('MatMul', ['frames', 'cos'], ['re']),
        helper.make_node('MatMul', ['frames', 'sin'], ['im']),
        helper.make_node('Mul', ['re', 're'], ['re2']),
        helper.make_node('Mul', ['im', 'im'], ['im2']),
        helper.make_node('Add', ['re2', 'im2'], ['power']),
        helper.make_node('MatMul', ['power', 'mel'], ['energy']),
        helper.make_node('Max', ['energy', 'eps'], ['floored']),
        helper.make_node('Log', ['floored'], ['logmel']),
        helper.make_node('Transpose', ['logmel'], ['t'], perm=[1, 0]),
        helper.make_node('Unsqueeze', ['t', 'axis'], ['features']),
    ]
    inits = [numpy_helper.from_array(cos, 'cos'), numpy_helper.from_array(sin, 'sin'),
             numpy_helper.from_array(mel_matrix(), 'mel'),
             numpy_helper.from_array(np.array(np.finfo(np.float32).eps, np.float32), 'eps'),
             numpy_helper.from_array(np.array([0], np.int64), 'axis')]
    graph = helper.make_graph(nodes, 'gigaam_features',
                              [helper.make_tensor_value_info('frames', TensorProto.FLOAT, ['T', N])],
                              [helper.make_tensor_value_info('features', TensorProto.FLOAT, [1, BINS, 'T'])], inits)
    model = helper.make_model(graph, opset_imports=[helper.make_opsetid('', 17)])
    model.ir_version = 8
    onnx.checker.check_model(model)
    return model


if __name__ == '__main__':
    onnx.save(build(), sys.argv[1])
