#!/usr/bin/env python3
"""Synthesize all Sihir Jari sound assets (SFX + music loop) with numpy.

Outputs 16-bit mono WAV files at 22050 Hz into app/src/main/res/raw/.
No downloads — everything is generated from oscillators and filtered noise.
Run: python3 tools/make_sounds.py
"""
import os
import wave

import numpy as np

SR = 22050
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
OUT = os.path.join(ROOT, "app", "src", "main", "res", "raw")
os.makedirs(OUT, exist_ok=True)

rng = np.random.default_rng(1234)


def save(name, x, peak=0.8):
    x = np.asarray(x, dtype=np.float64)
    m = np.max(np.abs(x)) if len(x) else 0.0
    if m > 0:
        x = x / m * peak
    pcm = (np.clip(x, -1.0, 1.0) * 32767).astype("<i2")
    path = os.path.join(OUT, name + ".wav")
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())
    print(f"{name}.wav  {len(x) / SR:.2f}s  peak={peak}")


def t_of(dur):
    return np.arange(int(SR * dur)) / SR


def sweep_freq(f0, f1, dur):
    """Exponential frequency sweep phase array."""
    t = t_of(dur)
    k = np.log(f1 / f0) / dur
    phase = 2 * np.pi * f0 * (np.exp(k * t) - 1) / k
    return phase


def lowpass_var(x, fc0, fc1):
    """One-pole lowpass with cutoff sweeping fc0 -> fc1 (python loop, short clips only)."""
    y = np.empty_like(x)
    acc = 0.0
    n = len(x)
    for i in range(n):
        fc = fc0 * (fc1 / fc0) ** (i / max(1, n - 1))
        a = 1.0 - np.exp(-2 * np.pi * fc / SR)
        acc += a * (x[i] - acc)
        y[i] = acc
    return y


def moving_avg(x, win):
    if win <= 1:
        return x
    kernel = np.ones(win) / win
    return np.convolve(x, kernel, mode="same")


# ---------------------------------------------------------------- cast_fire
dur = 0.45
t = t_of(dur)
noise = rng.standard_normal(len(t))
whoosh = lowpass_var(noise, 2800.0, 250.0)
env_w = np.minimum(1.0, t / 0.03) * np.exp(-t * 5.5)
thump = np.sin(sweep_freq(130.0, 45.0, dur)) * np.exp(-t * 7.0)
save("cast_fire", whoosh * env_w * 0.9 + thump * 0.8)

# ---------------------------------------------------------------- cast_lightning
dur = 0.35
t = t_of(dur)
noise = rng.standard_normal(len(t))
hp = noise - moving_avg(noise, 12)  # crude highpass
crack = hp * np.exp(-t * 16.0)
for off in (0.03, 0.09, 0.16, 0.24):  # crackle pops
    i0 = int(off * SR)
    seg = int(0.02 * SR)
    if i0 + seg < len(crack):
        crack[i0:i0 + seg] += rng.standard_normal(seg) * np.exp(-t_of(0.02) * 90) * 0.9
zap = np.sin(sweep_freq(190.0, 60.0, dur)) * np.exp(-t * 11.0) * 0.5
save("cast_lightning", crack + zap)

# ---------------------------------------------------------------- cast_freeze
dur = 0.6
t = t_of(dur)
out = np.zeros(len(t))
for start, freq in ((0.0, 1568.0), (0.12, 1319.0), (0.24, 1047.0)):
    i0 = int(start * SR)
    tt = t_of(dur - start)
    tone = (np.sin(2 * np.pi * freq * tt)
            + 0.45 * np.sin(2 * np.pi * (freq + 2.5) * tt)   # shimmer beat
            + 0.30 * np.sin(2 * np.pi * freq * 2.0 * tt))    # octave partial
    tone *= np.exp(-tt * 5.5)
    out[i0:] += tone * 0.7
save("cast_freeze", out)

# ---------------------------------------------------------------- hit
dur = 0.08
t = t_of(dur)
save("hit", np.sin(sweep_freq(880.0, 420.0, dur)) * np.exp(-t * 55.0))

# ---------------------------------------------------------------- enemy_die
dur = 0.25
t = t_of(dur)
body = np.sin(sweep_freq(320.0, 55.0, dur)) * np.exp(-t * 9.0)
puff = moving_avg(rng.standard_normal(len(t)), 30) * np.exp(-t * 14.0) * 0.8
save("enemy_die", body + puff)

# ---------------------------------------------------------------- player_hurt
dur = 0.35
t = t_of(dur)
saw1 = 2.0 * ((t * 110.0) % 1.0) - 1.0
saw2 = 2.0 * ((t * 116.5) % 1.0) - 1.0
buzz = moving_avg(saw1 + saw2, 6) * np.minimum(1.0, t / 0.006) * np.exp(-t * 6.5)
save("player_hurt", buzz)

# ---------------------------------------------------------------- fizzle
dur = 0.15
t = t_of(dur)
dull = moving_avg(rng.standard_normal(len(t)), 60)
save("fizzle", dull * np.exp(-t * 22.0), peak=0.45)

# ---------------------------------------------------------------- wave_up
dur = 0.5
t = t_of(dur)
out = np.zeros(len(t))
for start, freq, ndur in ((0.0, 220.0, 0.24), (0.18, 329.63, 0.32)):
    i0 = int(start * SR)
    tt = t_of(ndur)
    saw = 2.0 * ((tt * freq) % 1.0) - 1.0
    tone = moving_avg(saw, 5) + 0.6 * np.sin(2 * np.pi * freq * tt)
    tone *= np.minimum(1.0, tt / 0.01) * np.exp(-tt * 4.0)
    out[i0:i0 + len(tt)] += tone * 0.6
save("wave_up", out)

# ---------------------------------------------------------------- game_over
dur = 0.9
t = t_of(dur)
out = np.zeros(len(t))
for start, freq in ((0.0, 392.0), (0.24, 311.13), (0.48, 233.08)):
    i0 = int(start * SR)
    ndur = dur - start
    tt = t_of(ndur)
    saw = 2.0 * ((tt * freq) % 1.0) - 1.0
    tone = np.sin(2 * np.pi * freq * tt) + 0.35 * moving_avg(saw, 5)
    tone *= np.minimum(1.0, tt / 0.01) * np.exp(-tt * 3.2)
    out[i0:] += tone * 0.65
save("game_over", out)

# ---------------------------------------------------------------- ui_click
dur = 0.05
t = t_of(dur)
save("ui_click", np.sin(2 * np.pi * 1250.0 * t) * np.exp(-t * 85.0), peak=0.6)

# ---------------------------------------------------------------- music_loop
LOOP = 16.0
TAIL = 2.0
total = LOOP + TAIL
t = t_of(total)

# low drone: root A1 + fifth E2 + octave
drone = (0.50 * np.sin(2 * np.pi * 55.0 * t)
         + 0.22 * np.sin(2 * np.pi * 82.41 * t)
         + 0.14 * np.sin(2 * np.pi * 110.0 * t))

# pad chords, 4 s each, wrapping back to Am for the tail (seamless loop)
chords = [
    (110.00, 164.81, 220.00),   # Am
    (87.31, 130.81, 174.61),    # F
    (130.81, 164.81, 196.00),   # C
    (98.00, 146.83, 196.00),    # G
    (110.00, 164.81, 220.00),   # Am again (tail)
]
pad = np.zeros(len(t))
xf = 1.0  # crossfade between chords
for ci, chord in enumerate(chords):
    seg_start = ci * 4.0
    for freq in chord:
        tone = np.sin(2 * np.pi * freq * t + freq)  # phase offset per partial
        env = np.zeros(len(t))
        a0 = seg_start - (xf if ci > 0 else 0.0)
        a1 = seg_start + 4.0
        idx = (t >= a0) & (t <= a1)
        tt = t[idx] - seg_start
        e = np.ones(idx.sum())
        rise = np.clip((tt + (xf if ci > 0 else 0.0)) / (1.6 if ci == 0 else 2.2), 0, 1)
        fall = np.clip((4.0 - tt) / 2.2, 0, 1)
        e = np.minimum(rise, fall) ** 1.5
        env[idx] = e
        pad += tone * env * 0.16
    # slow swell shimmer on top partial
    freq = chord[2] * 2
    tone = np.sin(2 * np.pi * freq * t + 1.7)
    env = np.zeros(len(t))
    idx = (t >= seg_start) & (t <= seg_start + 4.0)
    tt = t[idx] - seg_start
    env[idx] = (np.sin(np.pi * tt / 4.0) ** 2) * (0.5 + 0.5 * np.sin(2 * np.pi * 0.25 * t[idx]))
    pad += tone * env * 0.03

# soft pulse every 2 s (period divides the loop length)
pulse = np.zeros(len(t))
for p0 in np.arange(0.0, total, 2.0):
    i0 = int(p0 * SR)
    tt = t_of(0.28)
    th = np.sin(sweep_freq(72.0, 40.0, 0.28)) * np.exp(-tt * 13.0)
    pulse[i0:i0 + len(tt)] += th * 0.35

music = drone * 0.5 + pad + pulse

# seamless loop: equal-power crossfade of the tail (same content as head) into the head
n_loop = int(LOOP * SR)
n_tail = int(TAIL * SR)
head = music[:n_loop].copy()
tailseg = music[n_loop:n_loop + n_tail]
fade = np.arange(n_tail) / n_tail
head[:n_tail] = (head[:n_tail] * np.cos(fade * np.pi / 2)
                 + tailseg * np.sin(fade * np.pi / 2))
save("music_loop", head, peak=0.35)

print("done ->", OUT)
