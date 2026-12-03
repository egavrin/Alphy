"""The reference data of the device tests of the local decision model (LocalDecisionsTest, T1 and T2).

The reference is the `decide.py` of the model folder (the reference runtime of that model, in the form of MODEL_JSON.md), not the
training code. So a new model folder of the same form gives new fixtures with no change here.

T1: token ids of the Python `tokenizers` library for at least 500 texts.
T2: for each case, the packed row (a CRC-32 of the ids, its length, the marker positions) and the answer of each question (choice,
    probability, margin, and the take of decide.py with its go_to rule). The cases are the inputs of `final-example.json` and of
    `test-inputs.json` of the model folder.

Usage (run with a Python environment that has tokenizers, onnxruntime, numpy; the paths are arguments):
  <venv>/bin/python -I tools/decisions/make_parity.py --model-dir <model folder> --out app/src/androidTest/assets/decisions
"""
import argparse, importlib.util, json, os, random, zlib
import numpy as np


def crc(ids):
    return zlib.crc32(np.asarray(ids, dtype="<i4").tobytes()) & 0xFFFFFFFF


def decider(folder):
    """The Decider of decide.py in [folder], unchanged: all optimizations and the default kernels. On an Apple M4 these are the KleidiAI
    kernels, as on the arm64 emulator; the 4-bit graph gives other numbers without them (MODEL_JSON.md, "Graph and answer")."""
    spec = importlib.util.spec_from_file_location("decide", os.path.join(folder, "decide.py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.Decider(folder, threads=1)


def tokenizer_texts(cfg, cases):
    texts = ["", " ", "  ", "a  b", " lead", "trail ", "a\n\nb", "x\n\n\n\ny", "<mask>a<eos>b<unused5>", "▁▁x", "▁",
             "\t\tz", "\t" * 40, "\n" * 40, " " * 40, "▁" * 40, "<bos>", "<bos", "<<mask>>", "<unk>", "[@BOS@]", "<2mass>",
             "hello world 12345", "привет, мир!", "😀🫠🧑‍🚀👍🏽", "日本語のテキストと漢字", "한국어 텍스트", "\x00\x01\x7f",
             "​", "﻿hi", "é", "ﬁ", "café naïve", "1.5e10 3,14 -42 +7 1/2 50%", "@#$%^&*()_+{}|:\"<>?~`",
             "Кровь\nс\nмалым", "ёЁйЙ", "\r\n", "a b", "\U0001F9D1‍\U0001F680", "\U000E0001", "ab" * 400, "Покажи шаг 2. ёж🦔"]
    for q in cfg["questions"]:
        texts.append(q["head"])
        texts += [o["text"] or o["value"] for o in q["options"]]
    seen = set(texts)
    for case in cases:
        for t in (case["scene"], case["words"], case["hint"]):
            if t and t not in seen:
                seen.add(t); texts.append(t)
    words = [c["words"] for c in cases]
    rnd = random.Random(20261203)
    ranges = [(0x20, 0x7E), (0xA0, 0x24F), (0x400, 0x4FF), (0x370, 0x3FF), (0x590, 0x6FF), (0x900, 0x97F), (0x3040, 0x30FF),
              (0x4E00, 0x4FFF), (0x1F300, 0x1FAFF), (0x2000, 0x206F)]
    for _ in range(120):
        parts = []
        for _ in range(rnd.randint(0, 80)):
            r = rnd.random()
            if r < 0.15:
                parts.append(rnd.choice([" ", "  ", "\n", "\n\n", "\t", ".", ",", "?", "<mask>", "<eos>"]))
            elif r < 0.4:
                parts.append(rnd.choice(words))
            else:
                lo, hi = rnd.choice(ranges)
                parts.append(chr(rnd.randint(lo, hi)))
        texts.append("".join(parts))
    return texts


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--model-dir", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    d = decider(args.model_dir)
    example = json.load(open(os.path.join(args.model_dir, "final-example.json")))
    inputs = json.load(open(os.path.join(args.model_dir, "test-inputs.json")))
    cases = [{"scene": e["input"]["scene"], "words": e["input"]["words"], "hint": e["input"]["hint"]} for e in example["examples"]]
    cases += [{"scene": i["scene"], "words": i["words"], "hint": i["hint"]} for i in inputs]
    # decide.py packs the worked examples as the model job did.
    for e in example["examples"]:
        row, groups = d.pack(e["input"]["scene"], e["input"]["hint"], e["input"]["words"])
        assert row == e["input_ids"] and [p for _, pos, _ in groups for p in pos] == e["marker_pos"], e["id"]
    os.makedirs(args.out, exist_ok=True)

    texts = tokenizer_texts(d.cfg, cases)
    ids = [d.tok.encode(t, add_special_tokens=False).ids for t in texts]
    json.dump({"texts": texts, "ids": ids}, open(os.path.join(args.out, "tokenizer-parity.json"), "w"), ensure_ascii=False)
    print("tokenizer texts", len(texts), "longest", max(map(len, ids)))

    out = []
    for case in cases:
        answers, detail = d.decide(case["scene"], case["hint"], case["words"], detail=True)
        for a in answers.values():
            p = sorted(a["probs"], reverse=True)
            a["margin"] = p[0] - p[1]
        row = detail["row"]
        out.append({**case, "rows": [{"length": len(row), "crc": crc(row), "markers": detail["marker_pos"]}],
                    "answers": {q: {k: a[k] for k in ("choice", "p", "margin", "probs", "taken")} for q, a in answers.items()}})
    fixture = {"name": d.cfg["version"], "model": d.cfg, "cases": out}
    json.dump({"graph": d.cfg["files"]["graph"], "version": d.cfg["version"], "fixtures": [fixture]},
              open(os.path.join(args.out, "model-parity.json"), "w"), ensure_ascii=False)
    margins = [a["margin"] for c in out for a in c["answers"].values()]
    print(d.cfg["version"], "cases", len(out), "answers", len(margins), "smallest margin", round(min(margins), 5),
          "longest row", max(c["rows"][0]["length"] for c in out))


if __name__ == "__main__":
    main()
