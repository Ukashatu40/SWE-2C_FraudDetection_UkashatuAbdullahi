"""The alerting pipeline of the Target case (brief p.22-23), on an invented timeline. Run from anywhere.

  (a) Correlation      malware reports of terminals -> one incident per signature
  (b) escalate()       incident -> who is called
  (c) TerminalBreaker  infected terminals stop taking cards, other ways to pay stay open

State is kept as a stream processor would keep it: per key, with event time and bounded windows.
"""
import collections
import dataclasses
import random

MINUTE, HOUR, DAY = 60, 3600, 86400


@dataclasses.dataclass
class Incident:
    key: str
    opened: int
    terminals: dict = dataclasses.field(default_factory=dict)  # terminal -> store
    last: int = 0
    reports: int = 0
    level: str = ""  # the highest level that was sent

    @property
    def stores(self):
        return len(set(self.terminals.values()))


class Correlation:
    """First per store, then per signature. A report that arrives twice, or every five minutes, counts once."""

    STORE_WINDOW, STORE_COUNT = HOUR, 2  # "multiple terminals in the same store within an hour" [PDF p.22]
    SPREAD_WINDOW, SPREAD_STORES = DAY, 4  # one terminal in each of several stores is a campaign as well, if the signature is new (ASSUMED)
    MIXED_COUNT = 4  # terminals of one store with different signatures: malware that changes its hash (ASSUMED)
    QUIET = DAY  # an incident without a new report for so long is closed by a person, not reopened by the machine

    def __init__(self, known=()):
        self.known = set(known)  # signatures of the last 30 days. Old malware is in four stores on any day
        self.by_store = collections.defaultdict(dict)  # store -> (terminal, signature) -> latest report
        self.by_signature = collections.defaultdict(dict)  # signature -> terminal -> (store, latest report)
        self.incidents = {}

    def on_report(self, store, terminal, signature, t):
        """Returns the incident that the report belongs to, or None."""
        here, everywhere = self.by_store[store], self.by_signature[signature]
        here[(terminal, signature)] = max(t, here.get((terminal, signature), t))
        everywhere[terminal] = (store, t)
        for k in [k for k, at in here.items() if at <= t - self.STORE_WINDOW]:
            del here[k]
        for k in [k for k, (_, at) in everywhere.items() if at <= t - self.SPREAD_WINDOW]:
            del everywhere[k]

        same = {term for term, s in here if s == signature}
        if signature in self.incidents and t - self.incidents[signature].last < self.QUIET:
            key, members = signature, {terminal: store}
        elif len(same) >= self.STORE_COUNT or signature not in self.known and len({s for s, _ in everywhere.values()}) >= self.SPREAD_STORES:
            key, members = signature, {term: s for term, (s, _) in everywhere.items()}
        elif len(unexplained := {term for term, _ in here if not any(term in i.terminals for i in self.incidents.values())}) >= self.MIXED_COUNT:
            key, members = f"store {store}", dict.fromkeys(unexplained, store)
        else:
            return None
        incident = self.incidents.setdefault(key, Incident(key, t))
        incident.terminals.update(members)
        incident.last, incident.reports = t, incident.reports + 1
        return incident


def escalate(incident):
    """The message for a new level, or None. Every level is sent once. Same limits as the alerts TerminalIncidentOpen and TerminalIncidentSpreads."""
    level = "security" if incident.stores > 3 or len(incident.terminals) > 50 else "P1 and case"
    if level == incident.level or incident.level == "security":
        return None
    incident.level = level
    return f"{level}: {len(incident.terminals)} terminals in {incident.stores} stores"


class TerminalBreaker:
    """A circuit breaker around a terminal. Only a person closes it again, because malware does not heal by waiting."""

    TRIAL_PAYMENTS = 20

    def __init__(self):
        self.state, self.trial = {}, collections.Counter()

    def open(self, terminals):
        for t in terminals:
            self.state[t] = "open"

    def replaced(self, terminal, confirmed_by):
        if len(set(confirmed_by)) < 2:
            raise PermissionError("two persons have to confirm")
        self.state[terminal], self.trial[terminal] = "trial", 0

    def on_payment(self, terminal, entry):
        """entry: chip, contactless, stripe, or a way without the terminal (upi, wallet-online, link)."""
        state = self.state.get(terminal, "closed") if entry in ("chip", "contactless", "stripe") else "closed"
        if state == "open":
            return "declined: use another terminal, UPI or a payment link"
        if state == "trial":
            if entry == "stripe":
                return "declined: stripe data can be copied"
            self.trial[terminal] += 1
            if self.trial[terminal] >= self.TRIAL_PAYMENTS:
                del self.state[terminal]
        return "screened as usual"


def main():
    # limits, one by one
    c = Correlation()
    assert c.on_report("s1", "t1", "x", 0) is None and c.on_report("s1", "t1", "x", 300) is None, "one terminal that repeats itself is one report"
    assert c.on_report("s1", "t2", "y", 400) is None, "another signature"
    assert c.on_report("s1", "t3", "x", 300 + HOUR) is None, "more than an hour later"
    assert escalate(c.on_report("s1", "t4", "x", 400 + HOUR)) == "P1 and case: 3 terminals in 1 stores", "the earlier one belongs to it"
    c = Correlation()
    slow = [c.on_report(f"s{i}", f"t{i}", "x", i * 5 * HOUR) for i in range(4)]
    assert slow[:3] == [None] * 3 and escalate(slow[3]).startswith("security"), "one terminal per store, but the fourth store"
    c = Correlation(known={"x"})
    assert [c.on_report(f"s{i}", f"t{i}", "x", i * 5 * HOUR) for i in range(4)] == [None] * 4, "old malware in four stores is an ordinary day"
    c = Correlation()
    changing = [c.on_report("s1", f"t{i}", f"hash-{i}", i * MINUTE) for i in range(4)]
    assert changing[2] is None and changing[3].key == "store s1", "malware with a new hash on every terminal"
    c = Correlation()
    big = [escalate(i) for i in (c.on_report("s1", f"t{n}", "x", n) for n in range(60)) if i]
    assert [m for m in big if m] == ["P1 and case: 2 terminals in 1 stores", "security: 51 terminals in 1 stores"], "exactly one message per level"

    # a campaign among ordinary reports
    rng, reports = random.Random(12), []
    for _ in range(3000):  # thousands of reports a day, mostly unimportant [PDF p.22]
        store = rng.randrange(1800)
        reports.append((rng.randrange(DAY), f"s{store}", f"s{store}-{rng.randrange(10)}", f"old-{rng.randrange(2000)}"))
    for n in range(40):  # from 9:00 on, a new store every 6 minutes, 10 terminals each, every terminal reports every 5 minutes
        for k in range(10):
            first = 9 * HOUR + n * 6 * MINUTE + k * 20
            reports += [(t, f"s{n}", f"s{n}-{k}", "blackpos-like") for t in range(first, 9 * HOUR + 6 * HOUR, 5 * MINUTE)]
    old = {f"old-{i}" for i in range(2000)}

    def day(known):
        correlation, breaker, messages = Correlation(known), TerminalBreaker(), []
        for t, store, terminal, signature in sorted(reports):
            if incident := correlation.on_report(store, terminal, signature, t):
                breaker.open(incident.terminals)
                if message := escalate(incident):
                    messages.append((t, incident.key, message))
        return correlation, breaker, messages
    noisy = len(day(())[2])
    correlation, breaker, messages = day(old)
    campaign = [(t - 9 * HOUR, m) for t, key, m in messages if key == "blackpos-like"]
    assert len(campaign) == 2 and campaign[1][0] <= 20 * MINUTE
    others = len(messages) - len(campaign)
    print("DEBUG", [(k, m) for _, k, m in messages if k != "blackpos-like"])
    print(f"(a) {len(reports)} reports in a day become {len(correlation.incidents)} incidents; the campaign is one of them with {correlation.incidents['blackpos-like'].reports} reports")
    for seconds, message in campaign:
        print(f"(b) {seconds / 60:4.1f} min after the first infection: {message}")
    print(f"    all other messages of the day: {others}. Without the list of known signatures there would be {noisy - len(campaign)}, and nobody would read the two that matter")
    assert others <= 2, "a quiet day stays quiet"

    assert breaker.on_payment("s3-1", "chip").startswith("declined") and breaker.on_payment("s3-1", "upi") == "screened as usual"
    assert breaker.on_payment("s900-1", "chip") == "screened as usual", "another store goes on"
    try:
        breaker.replaced("s3-1", ["anna", "anna"])
        raise SystemExit("one person released a terminal alone")
    except PermissionError:
        pass
    breaker.replaced("s3-1", ["anna", "ben"])
    assert breaker.on_payment("s3-1", "stripe").startswith("declined")
    trial = [breaker.on_payment("s3-1", "chip") for _ in range(TerminalBreaker.TRIAL_PAYMENTS)]
    assert set(trial) == {"screened as usual"} and "s3-1" not in breaker.state
    print(f"(c) {sum(s == 'open' for s in breaker.state.values())} terminals are blocked; UPI and payment links in the same stores go on; a replaced terminal starts with {TerminalBreaker.TRIAL_PAYMENTS} chip payments")
    print("Correlation, escalation and terminal breaker behave as specified.")


if __name__ == "__main__":
    main()
