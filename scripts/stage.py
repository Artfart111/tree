"""Stage 1 base, 2 rising, 3 topping, 4 falling. Same rules as Stages in Stage.kt; shown and filtered on, never scored."""
import math

import numpy as np

CONFIRM, LEVEL, SIZE, MIN_WEEKS = 6, 0.2, 6.0, 200


def ema(c, p):
    o = np.full(len(c), np.nan)
    if len(c) < p:
        return o
    k = 2 / (p + 1)
    e = o[p - 1] = c[:p].mean()
    for i in range(p, len(c)):
        e = o[i] = c[i] * k + e * (1 - k)
    return o


def rsi(c):
    o = np.full(len(c), 50.0)
    u = d = 0.0
    for i in range(1, len(c)):
        x, a = c[i] - c[i - 1], 1 / min(i, 14)
        u, d = u * (1 - a) + max(x, 0) * a, d * (1 - a) + max(-x, 0) * a
        if u + d > 0:
            o[i] = 100 * u / (u + d)
    return o


def fold_live(days, bars):
    """Yahoo adds the live quote as an extra row; put it into the week it belongs to."""
    if len(bars) > 1 and (days[-1] - days[-2]).days < 7:
        a, b = bars[-2], bars[-1]
        return bars[:-2] + [(max(a[0], b[0]), min(a[1], b[1]), b[2])]
    return bars


def stage(bars):
    """Stage now from weekly [(high, low, close)], oldest first; 0 when the history is too short."""
    n = len(bars)
    if n < MIN_WEEKS:
        return 0
    c = np.array([b[2] for b in bars], float)
    low = np.array([b[1] if b[1] > 0 else b[2] for b in bars], float)
    high = np.maximum(np.array([b[0] for b in bars], float), c)
    before = np.concatenate([c[:1], c[:-1]])
    total = np.cumsum(np.clip(np.maximum(high - low, np.maximum(abs(high - before), abs(low - before))) / before, 0, 1))
    swing = [(total[i] - (total[i - 156] if i >= 156 else 0)) / min(i + 1, 156) for i in range(n)]
    short, long, r = ema(c, 40), ema(c, 200), rsi(c)
    clip = lambda x: max(-1.0, min(1.0, x))  # noqa: E731

    live, cur, cand, k = [0] * n, 0, 0, 0
    for i in range(60, n):
        m = max(swing[i], 0.004) / 0.055
        far = 0 if np.isnan(long[i]) else c[i] / long[i] - 1
        trend = (20 * clip((c[i] / short[i] - 1) / 0.15 / m) + 20 * clip((short[i] / short[i - 13] - 1) / 0.08 / m) + 10 * clip(far / 0.25 / m)) / 50
        w = r[max(30, i - 260):i]
        sd = w.std() if len(w) >= 100 else 0
        score = (50 * trend + 15 * (clip((r[i] - w.mean()) / sd / 1.5) if sd > 0 else 0)) / 65
        want = 2 if score > LEVEL else 4 if score < -LEVEL else 1 if cur in (4, 1) else 3
        if want == cur:
            cand = k = 0
        else:
            cand, k = want, k + 1 if want == cand else 1
            if k >= CONFIRM or cur == 0:
                cur, cand, k = want, 0, 0
        live[i] = cur
    if live[-1] in (1, 3):
        return live[-1]
    ts = trends(live, high, low, swing)
    if len(ts) == 1:
        return 2 if ts[0][0] else 4
    up, start = ts[-1]
    t = turn(ts, len(ts) - 1, high, low)
    return (2 if up else 4) if n - 1 >= max(start, t + 2) else (1 if up else 3)


def turn(ts, k, high, low):
    a, b = ts[k - 1][1], ts[k][1] + 1
    return a + int(np.argmin(low[a:b]) if ts[k][0] else np.argmax(high[a:b]))


def trends(live, high, low, swing):
    """[(rising, first week)]; moves smaller than SIZE usual weekly swings join the trend around them."""
    ts = []
    for i, v in enumerate(live):
        if v and (not ts or (v == 2 and not ts[-1][0]) or (v == 4 and ts[-1][0])):
            ts.append((v in (2, 3) if not ts else v == 2, i))
    while len(ts) > 2:
        small, at = SIZE, -1
        for k in range(1, len(ts) - 1):
            a, b = turn(ts, k, high, low), turn(ts, k + 1, high, low)
            size = (math.log(high[b] / low[a]) if ts[k][0] else math.log(high[a] / low[b])) / max(swing[a], 0.004)
            if size < small:
                small, at = size, k
        if at < 0:
            break
        del ts[at:at + 2]
    return ts
