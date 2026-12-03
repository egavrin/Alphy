"""Eager PyTorch copy of the Silero v5_6_ru TTS graphs, written from the TorchScript code inside the package.
The official TorchScript does not export, this copy does. Weights are loaded with strict load_state_dict from the TorchScript
module. Batch 1, no padding mask (the original mask is all False).
This file is adapted from the Silero model code, so it is under the license of that model, CC BY-NC-SA 4.0
(app/src/main/assets/licenses/silero-models.txt): no commercial use."""
import torch, torch.nn as nn, torch.nn.functional as F


class PosEnc(nn.Module):
    def __init__(s, pe, scale):
        super().__init__(); s.register_buffer('pe', pe.clone()); s.scale = nn.Parameter(scale.clone())
    def forward(s, x):  # x: [B, L, D]
        return x + s.scale * s.pe[:x.shape[1]].transpose(0, 1)


class FFT(nn.Module):
    def __init__(s, d, h, hid, k):
        super().__init__()
        s.self_attn = nn.MultiheadAttention(d, h, batch_first=True)
        s.conv1 = nn.Conv1d(d, hid, k, padding=k // 2); s.conv2 = nn.Conv1d(hid, d, 1)
        s.norm1 = nn.LayerNorm(d); s.norm2 = nn.LayerNorm(d)
    def forward(s, x):
        x = s.norm1(x + s.self_attn(x, x, x, need_weights=False)[0])
        y = s.conv2(F.relu(s.conv1(x.transpose(1, 2))))
        return s.norm2((x.transpose(1, 2) + y).transpose(1, 2))


def ffts(n, d, h, hid):
    return nn.ModuleList([FFT(d, h, hid, 9) for _ in range(n)])


class ForwardTransformer(nn.Module):
    def __init__(s, src, n, d, hid):
        super().__init__(); s.pos_encoder = PosEnc(src.pos_encoder.pe, src.pos_encoder.scale)
        s.layers = ffts(n, d, 2, hid); s.norm = nn.LayerNorm(d)
    def forward(s, x):
        x = s.pos_encoder(x)
        for l in s.layers: x = l(x)
        return s.norm(x)


class HourGlass(nn.Module):
    def __init__(s, src):
        super().__init__(); s.pos_encoder = PosEnc(src.pos_encoder.pe, src.pos_encoder.scale)
        s.pre_vanilla_layers = ffts(1, 128, 2, 512); s.shorten_layers = ffts(2, 128, 2, 512); s.post_vanilla_layers = ffts(1, 128, 2, 512)
        s.norm = nn.LayerNorm(128); s.upsample = nn.Module(); s.upsample.proj = nn.Linear(128, 384)
    def forward(s, x):
        L = x.shape[1]
        x = s.pre_vanilla_layers[0](s.pos_encoder(x))
        x = F.pad(x, (0, 0, 0, ((L + 2) // 3) * 3 - L))  # pad_to_multiple(3), written so torch.export can prove the shapes
        res = x
        down = F.avg_pool1d(x.transpose(1, 2), 3, 3).transpose(1, 2)
        x = s.shorten_layers[1](down)  # the original also runs shorten_layers[0] on `down` and drops its result
        x = s.upsample.proj(x).reshape(x.shape[0], x.shape[1] * 3, 128) + res
        return s.norm(s.post_vanilla_layers[0](x[:, :L]))


class SeriesPred(nn.Module):
    def __init__(s, src):
        super().__init__()
        s.embedding = nn.Embedding(*src.embedding.weight.shape); s.speaker_embedding = nn.Embedding(*src.speaker_embedding.weight.shape)
        s.emotion_embedding = nn.Embedding(*src.emotion_embedding.weight.shape); s.type_embedding = nn.Embedding(*src.type_embedding.weight.shape)
        s.focus_embedding = nn.Embedding(*src.focus_embedding.weight.shape); s.emphasis_embedding = nn.Embedding(*src.emphasis_embedding.weight.shape)
        s.transformer = ForwardTransformer(src.transformer, 4, 64, 64); s.lin = nn.Linear(64, 1)
    def forward(s, seq, spk, type_ids, focus):
        x = s.embedding(seq) + s.speaker_embedding(spk).unsqueeze(1) + s.type_embedding(type_ids) + s.focus_embedding(focus)
        return s.lin(s.transformer(x))


class Pred(nn.Module):
    def __init__(s, M):
        super().__init__(); s.dur = SeriesPred(M.dur_predictor.dur_pred); s.pitch = SeriesPred(M.pitch_predictor.pitch_pred)
        s.dur.load_state_dict(M.dur_predictor.dur_pred.state_dict()); s.pitch.load_state_dict(M.pitch_predictor.pitch_pred.state_dict())
    def forward(s, seq, spk, type_ids, focus):
        return s.dur(seq, spk, type_ids, focus).squeeze(-1), s.pitch(seq, spk, type_ids, focus).transpose(1, 2)


class Taco(nn.Module):
    def __init__(s, T):
        super().__init__()
        s.embedding = nn.Embedding(*T.embedding.weight.shape); s.speaker_embedding = nn.Embedding(*T.speaker_embedding.weight.shape)
        s.encoder = ForwardTransformer(T.encoder, 4, 128, 512); s.decoder = HourGlass(T.decoder)
        s.pitch_proj = nn.Conv1d(1, 128, 3, padding=1); s.energy_proj = nn.Conv1d(*T.energy_proj.weight.shape[:2][::-1], T.energy_proj.weight.shape[2], padding=T.energy_proj.padding)
        s.lin = nn.Linear(128, 192); s.pitch_strength = float(T.pitch_strength)
        s.load_state_dict(T.state_dict())


class Enc(nn.Module):
    def __init__(s, t): super().__init__(); s.t = t
    def forward(s, seq, spk, pitch):
        x = s.t.encoder(s.t.embedding(seq)) + s.t.speaker_embedding(spk).unsqueeze(1)
        return x + s.t.pitch_proj(pitch).transpose(1, 2) * s.t.pitch_strength


class Dec(nn.Module):
    def __init__(s, t): super().__init__(); s.t = t
    def forward(s, x): return s.t.lin(s.t.decoder(x)).transpose(1, 2)


class Block(nn.Module):
    def __init__(s):
        super().__init__(); s.dwconv = nn.Conv1d(512, 512, 7, padding=3, groups=512); s.norm = nn.LayerNorm(512, eps=1e-6)
        s.pwconv1 = nn.Linear(512, 1536); s.pwconv2 = nn.Linear(1536, 512); s.gamma = nn.Parameter(torch.zeros(512))
    def forward(s, x):
        y = s.pwconv2(F.gelu(s.pwconv1(s.norm(s.dwconv(x).transpose(1, 2)))))
        return x + (s.gamma * y).transpose(1, 2)


class Voc(nn.Module):
    """mel [1,192,F] -> real, imag spectrum [1,1201,F] at 48 kHz (iSTFT and PQMF stay outside)."""
    def __init__(s, V):
        super().__init__()
        s.backbone = nn.Module(); b = s.backbone
        b.embed = nn.Conv1d(192, 512, 7, padding=3); b.norm = nn.LayerNorm(512, eps=1e-6)
        b.convnext = nn.ModuleList([Block() for _ in range(8)]); b.final_layer_norm = nn.LayerNorm(512, eps=1e-6)
        s.out = nn.Linear(512, 2402)
        sd = {k: v for k, v in V.state_dict().items() if k.startswith('backbone.')}
        sd.update({k[len('head.'):]: v for k, v in V.state_dict().items() if k.startswith('head.out.')})
        s.load_state_dict(sd)
    def forward(s, mel):
        b = s.backbone
        x = b.norm(b.embed(mel).transpose(1, 2)).transpose(1, 2)
        for blk in b.convnext: x = blk(x)
        x = s.out(b.final_layer_norm(x.transpose(1, 2))).transpose(1, 2)
        mag, p = torch.chunk(x, 2, 1)
        mag = torch.clamp(torch.exp(mag), max=100.0)
        return mag * torch.cos(p), mag * torch.sin(p)


def build(M):
    t = Taco(M.tacotron).eval()
    return {'pred': Pred(M).eval(), 'enc': Enc(t).eval(), 'dec': Dec(t).eval(), 'voc': Voc(M.vocoder).eval()}

