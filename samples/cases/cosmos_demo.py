"""The three detectors of the Cosmos Bank case (brief p.24), on a small invented timeline. Run from anywhere.

State is kept as a stream processor would keep it: per key, with event time and a bounded window.
"""
import collections
import math
import statistics


class GeoVelocity:
    """(a) ATM countries per card in the last 60 minutes. Input is partitioned by card, the state is grouped by country."""

    WINDOW, LIMIT = 3600, 2

    def __init__(self):
        self.last_seen = collections.defaultdict(dict)  # card -> country -> time of the latest withdrawal
        self.alerted = {}

    def on_withdrawal(self, card, country, t):
        seen = self.last_seen[card]
        seen[country] = max(t, seen.get(country, t))
        for old in [c for c, at in seen.items() if at <= t - self.WINDOW]:
            del seen[old]
        if len(seen) > self.LIMIT and t - self.alerted.get(card, -math.inf) >= self.WINDOW:
            self.alerted[card] = t  # one alert per card and window, not one per withdrawal
            return f"P1 card {card}: ATM withdrawals in {len(seen)} countries within 60 minutes ({', '.join(sorted(seen))})"


class SwiftMonitor:
    """(b) One transfer against the bank's own 12 months: amount, number per day, destination."""

    SIGMA = 3

    def __init__(self, history):  # (day, country, amount)
        amounts = [math.log(a) for _, _, a in history]  # amounts are skewed, their logarithm is close to normal
        self.mean, self.sd = statistics.fmean(amounts), statistics.stdev(amounts)
        per_day = collections.Counter(d for d, _, _ in history)
        counts = [per_day.get(d, 0) for d in range(365)]
        self.day_mean, self.day_sd = statistics.fmean(counts), statistics.stdev(counts)
        self.countries = collections.Counter(c for _, c, _ in history)
        self.today = collections.Counter()

    def on_transfer(self, day, country, amount):
        self.today[day] += 1
        reasons = []
        z = (math.log(amount) - self.mean) / self.sd
        if z > self.SIGMA:
            reasons.append(f"amount {z:.1f} sigma above the mean")
        z = (self.today[day] - self.day_mean) / self.day_sd
        if z > self.SIGMA:
            reasons.append(f"transfer {self.today[day]} of the day, {z:.1f} sigma above the mean")
        if not self.countries[country]:
            reasons.append(f"no transfer to {country} in 12 months")
        return reasons


class SwitchVersusCore:
    """(c) Every approval of the switch must appear in the core banking log within 30 seconds, and the reverse."""

    LIMIT = 30

    def __init__(self):
        self.waiting = {}  # authorisation -> (side, amount, time)

    def on_entry(self, side, authorisation, amount, t):
        other = self.waiting.get(authorisation)
        if other is None:
            self.waiting[authorisation] = (side, amount, t)
        elif other[0] != side:
            del self.waiting[authorisation]
            if other[1] != amount:
                return f"P1 {authorisation}: amounts differ, {other[0]} {other[1]}, {side} {amount}"

    def on_clock(self, now):
        """Driven by the clock and not by new entries: a log that falls silent is the attack itself."""
        late = [(a, *v) for a, v in self.waiting.items() if now - v[2] >= self.LIMIT]
        for a, *_ in late:
            del self.waiting[a]
        return [f"P1 {a}: {side} entry without a match after {self.LIMIT} s" for a, side, _, _ in late]


def main():
    geo = GeoVelocity()
    assert geo.on_withdrawal("traveller", "IN", 0) is None
    assert geo.on_withdrawal("traveller", "TH", 1800) is None, "two countries are allowed"
    assert geo.on_withdrawal("traveller", "SG", 5500) is None, "the first two are more than an hour old"
    alerts = [geo.on_withdrawal("cloned", c, 60 * i) for i, c in enumerate(["IN", "CA", "HK", "GB", "IN"])]
    assert [bool(a) for a in alerts] == [False, False, True, False, False]
    print("(a)", alerts[2])

    history = [(d, ("US", "AE", "GB")[d % 3], 400_000 * math.exp(0.6 * math.sin(d * 12.9898))) for d in range(0, 365, 2)]
    swift = SwiftMonitor(history)
    assert swift.on_transfer(400, "US", 500_000) == []
    findings = [swift.on_transfer(401, "HK", 46_400_000) for _ in range(3)]
    assert all(findings) and len(findings[2]) == 3
    for i, f in enumerate(findings, 1):
        print(f"(b) P1 SWIFT transfer {i} held: {'; '.join(f)}")

    match = SwitchVersusCore()
    for i in range(3):
        match.on_entry("switch", f"ok-{i}", 5000, i)
        assert match.on_entry("core", f"ok-{i}", 5000, i + 2) is None
    match.on_entry("switch", "proxy-1", 50_000, 10)  # approved by the proxy switch, never sent to the core
    assert match.on_clock(39) == [], "29 seconds is still in time"
    missing = match.on_clock(40)
    assert len(missing) == 1
    print("(c)", missing[0])
    match.on_entry("switch", "changed", 50_000, 50)
    print("(c)", match.on_entry("core", "changed", 500, 51))
    print("All three detectors behave as specified.")


if __name__ == "__main__":
    main()
