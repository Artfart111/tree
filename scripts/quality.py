"""Business quality 0-100 for fund_scan.py: steady profit growth over many years beats one spectacular year.

Consistency 35%, multi-year growth 25%, net margin 20%, ROE 10%, debt 10%. Same weights in FundScore.quality (Funds.kt).
"""
import valuation as va

FLAT = -0.02       # a dip of up to 2% counts as holding steady
MARGIN_SLIP = -0.005
SHORT_CAP = 50     # under 5 yearly changes nobody can tell steady growth from luck
BANKLIKE = ("Banks", "Insurance", "Capital Markets")


def clamp01(x):
    return max(0.0, min(1.0, x))


def yearly_eps(eps, years=9):
    """EPS summed over whole years back from the latest report, oldest first (about 9 years)."""
    n = va.reports_per_year(eps) if len(eps) >= 8 else None
    if not n:
        return []
    out, k = [], len(eps)
    while k >= n and len(out) < years:
        out.append(sum(e for _, e in eps[k - n:k]))
        k -= n
    return out[::-1]


def profit_years(eps_years, nets):
    """The yearly profits the record is judged on, oldest first, short enough to store; the app draws them as bars."""
    return [float(f"{x:.4g}") for x in (eps_years if len(eps_years) >= len(nets) else nets)]


def changes(v):
    """Yearly growth; from a loss, improving counts as +100% and worsening as -100%."""
    return [max(-1.0, b / a - 1) if a > 0 else (1.0 if b > a else -1.0) for a, b in zip(v, v[1:])]


def middle(v):
    s = sorted(v)
    n = len(s)
    return (s[n // 2] if n % 2 else (s[n // 2 - 1] + s[n // 2]) / 2) if s else None


def steady_growth(v):
    """See _steady. None when most years started from a loss: growth out of a loss is not a percentage."""
    real = [b / a - 1 for a, b in zip(v, v[1:]) if a > 0]
    return _steady(v, [max(-1.0, x) for x in real]) if len(real) >= 2 and len(real) * 2 >= len(v) - 1 else None


def _steady(v, ch):
    """Yearly growth that survives without the latest year: the lower of the middle year and the long trend before it.

    Profits that swing up and down show a healthy-looking middle year, and a boom lifts the trend; the lower one does neither.
    """
    med = middle(ch)
    if len(v) < 6:
        return med
    a, b = (v[0] + v[1]) / 2, (v[-3] + v[-2]) / 2
    if a <= 0:
        return med
    return min(med, (b / a) ** (1 / (len(v) - 3)) - 1 if b > 0 else -1.0)


def debt(industry, de, total_debt, cash, ebitda, equity_assets):
    """(label, value, score 0-1). Every company gets a yardstick that fits, so the app never has to show a dash for
    banks (whose debt is customers' deposits) or for firms whose buybacks pushed book equity below zero."""
    if (industry or "").startswith(BANKLIKE):
        if equity_assets is None:
            return None, None, None
        return "ทุน/สินทรัพย์", f"{equity_assets * 100:.1f}%", clamp01((equity_assets - 0.04) / 0.08)
    if de is not None:
        return "หนี้/ทุน", f"{de:.2f} เท่า", clamp01((2.0 - de) / 2.0)
    if total_debt is None or ebitda is None:
        return None, None, None
    net = total_debt - (cash or 0)
    if net <= 0:
        return "หนี้สุทธิ/กำไรเงินสด", "ไม่มีหนี้สุทธิ", 1.0
    if ebitda <= 0:
        return "หนี้สุทธิ/กำไรเงินสด", "ขาดทุน", 0.0
    return "หนี้สุทธิ/กำไรเงินสด", f"{net / ebitda:.1f} เท่า", clamp01((5.0 - net / ebitda) / 4.0)


def quality(eps_years, nets, revenues, margin, roe, debt_score):
    """(score, steady yearly growth, share of years profit held or rose, text). nets/revenues: fiscal years, oldest first."""
    long = len(eps_years) >= 6
    ch = changes(eps_years if len(eps_years) >= len(nets) else nets)
    if not ch:
        return None, None, None, None
    # Net profit from the statements joins in, so growth per share from buybacks alone does not pass as steady.
    held = ch + (changes(nets) if len(eps_years) >= len(nets) else [])
    up = sum(1 for x in held if x >= FLAT) / len(held)
    med, worst = steady_growth(eps_years if len(eps_years) >= len(nets) else nets), min(ch)
    steady = 0.6 * clamp01((up - 0.4) / 0.6) + 0.4 * clamp01(1 + min(worst, 0) / 0.4)
    ms = [n / r for n, r in zip(nets, revenues) if r and r > 0]
    m = None
    if margin is not None or ms:
        now = margin if margin is not None else ms[-1]
        level = clamp01((now + sum(ms) / len(ms)) / 2 / 0.30) if ms else clamp01(now / 0.30)
        kept = [b - a >= MARGIN_SLIP for a, b in zip(ms, ms[1:])]
        m = 0.6 * level + 0.4 * sum(kept) / len(kept) if kept else level
    parts = [(steady, 0.35), (None if med is None else clamp01(med / 0.15), 0.25), (m, 0.20), (None if roe is None else clamp01(roe / 0.30), 0.10), (debt_score, 0.10)]
    ok = [(a, b) for a, b in parts if a is not None]
    score = 100 * sum(a * b for a, b in ok) / sum(b for _, b in ok)
    if not long:
        score = min(score, SHORT_CAP)
    kept_n = sum(1 for x in ch if x >= FLAT)
    text = f"กำไรไม่ลด {kept_n}/{len(ch)} ปี · " + ("เคยขาดทุน" if med is None else f"โตสม่ำเสมอ {med * 100:+.0f}%/ปี") + f" · แย่สุด {worst * 100:+.0f}%" + ("" if long else " · ประวัติสั้น")
    return score, med, up, text
