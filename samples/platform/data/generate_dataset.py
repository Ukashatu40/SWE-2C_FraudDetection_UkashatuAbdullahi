"""Generate 31 days of synthetic transactions for the rule backtest. Run from the repository root.

Usage: generate_dataset.py [output directory]
Writes transactions.bin (length-delimited EnrichedTransaction), labels.csv (label and daily batch features) and
identities.bin (length-delimited CustomerProfileUpdated: phone, email and home address of every customer).

The same seed always gives the same data. Everything is invented (SIMULATED): the attack patterns follow the brief
(pp.18, 24), the normal customers include habits that look suspicious, and one fraud pattern is built to look normal.
The rules were written before this generator and were not tuned to it.
"""
import csv
import datetime as dt
import pathlib
import random
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[3]
OUT = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "samples/platform/data/out"
SEED, DAYS, CARDS = 463549, 31, 8000
START = dt.datetime(2026, 11, 1, tzinfo=dt.timezone.utc)

stubs = tempfile.mkdtemp()
protos = [str(ROOT / "api-specs/protobuf/fraud" / p) for p in ("common/v1/common.proto", "events/v1/envelope.proto", "events/v1/profile_events.proto")]
subprocess.run([sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT / 'api-specs/protobuf'}", f"--python_out={stubs}", *protos], check=True)
sys.path.insert(0, stubs)
from fraud.common.v1 import common_pb2 as pb  # noqa: E402
from fraud.events.v1 import profile_events_pb2 as profile_pb  # noqa: E402

rnd = random.Random(SEED)
HOME = {"IN": 5.5, "SG": 8, "AE": 4}  # hours ahead of UTC
MCCS = ["5411", "5812", "5541", "4111", "5912", "5311", "5732", "4900"]
TOURISM = {"IN": ["SG", "AE", "TH", "GB"], "SG": ["MY", "TH", "IN", "ID"], "AE": ["IN", "GB", "SA", "OM"]}
rows = []  # (time, transaction, label, pattern, is_new_country, is_new_mcc, ecom_share)
cards = []


class Card:
    def __init__(self, n):
        self.id = f"card-{n:05d}"
        self.market = rnd.choices(list(HOME), [80, 12, 8])[0]
        self.mean = rnd.lognormvariate(7.2, 0.7)  # rupees
        self.spread = rnd.uniform(0.4, 1.1)
        self.ecom = 0.03 if rnd.random() < 0.15 else rnd.uniform(0.1, 0.9)
        self.product = rnd.choices(["CLASSIC", "PLATINUM", "CORPORATE"], [60, 35, 5])[0]
        self.age = rnd.randint(130, 3000) if rnd.random() < 0.93 else rnd.randint(20, 119)
        self.rate = rnd.choice([0.5, 0.8, 1.2, 2.0]) * (3 if self.product == "CORPORATE" else 1)
        self.device = f"dev-{n:05d}"
        self.ip = f"ip-{n:05d}"
        self.night_owl = rnd.random() < 0.05
        self.vpn = rnd.random() < 0.06
        # The profile describes the past, so it is measured from draws and not copied from the parameters.
        past = [self.amount() for _ in range(60)]
        self.avg = sum(past) / len(past)
        self.sd = (sum((x - self.avg) ** 2 for x in past) / len(past)) ** 0.5
        self.hours = sorted({self.hour() for _ in range(60)})
        self.used_mccs = set(rnd.choices(MCCS, k=20)) | ({"7995"} if rnd.random() < 0.04 else set())

    def amount(self):
        return max(10.0, self.mean * rnd.lognormvariate(-self.spread**2 / 2, self.spread))

    def hour(self):
        return int(rnd.gauss(23 if self.night_owl else 15, 3.5)) % 24


def add(card, time, amount, channel, mcc, merchant, country=None, *, label=0, pattern="", device=None, new_device=False, ip=None, anonymous=False, browser="Chrome", terminal=""):
    country = country or card.market
    online = channel == pb.CHANNEL_ECOMMERCE
    tx = pb.EnrichedTransaction()
    c = tx.core
    c.transaction_id = f"tx-{len(rows):07d}"
    c.card_number_hash, c.channel, c.market = card.id, channel, card.market
    c.entry_mode = pb.ENTRY_MODE_ONLINE if online else pb.ENTRY_MODE_CHIP
    c.transaction_time.FromDatetime(time)
    c.received_at.CopyFrom(c.transaction_time)
    c.merchant.merchant_id, c.merchant.mcc, c.merchant.country, c.merchant.terminal_id = merchant, mcc, country, terminal
    if online:
        c.device_fingerprint_hash = device or card.device
        tx.device.is_new_device, tx.device.browser, tx.device.fingerprint_match_score = new_device, browser, 0.3 if new_device else 0.97
        tx.ip.ip_hash, tx.ip.country, tx.ip.is_vpn = ip or card.ip, card.market, anonymous or card.vpn
    p = tx.profile
    p.home_country, p.card_age_days = card.market, card.age
    p.avg_amount_90d_minor, p.stddev_amount_90d_minor = int(card.avg * 100), int(card.sd * 100)
    p.usual_hours.extend(card.hours)
    tx.card.product_type, tx.card.issuing_country, tx.card.is_international = card.product, card.market, country != card.market
    tx.base_amount.amount_minor, tx.base_amount.currency = int(amount * 100), "INR"
    rows.append((time, tx, label, pattern, country != card.market, mcc not in card.used_mccs, round(card.ecom, 3)))


def local(card, day, hour):
    return START + dt.timedelta(days=day, hours=(hour - HOME[card.market]) % 24, seconds=rnd.randrange(3600))


def ordinary(card, day, country=None):
    online = rnd.random() < card.ecom
    mcc = rnd.choice(sorted(card.used_mccs)) if rnd.random() < 0.97 else rnd.choice(["7995", "4829", "6051", *MCCS])
    amount = card.amount() * (rnd.uniform(3, 9) if rnd.random() < 0.004 else 1)  # a planned large purchase now and then
    new_phone = online and rnd.random() < 0.006
    shared = online and int(card.id[-5:]) % 40 < 3  # families of three share a device
    add(card, local(card, day, card.hour()), amount, pb.CHANNEL_ECOMMERCE if online else rnd.choices([pb.CHANNEL_POS, pb.CHANNEL_ATM], [9, 1])[0], mcc,
        f"m-{rnd.randrange(900):04d}", None if online else country, new_device=new_phone, device=f"family-{int(card.id[-5:]) // 40}" if shared else None)


cards = [Card(n) for n in range(CARDS)]
for card in cards:
    trip = (rnd.randrange(DAYS - 4), rnd.choice(TOURISM[card.market])) if rnd.random() < 0.06 else None
    for day in range(DAYS):
        abroad = trip[1] if trip and trip[0] <= day < trip[0] + 4 else None
        for _ in range(min(12, int(rnd.expovariate(1 / card.rate)))):
            ordinary(card, day, abroad)
        if rnd.random() < 0.003:  # a shopping trip: many shops in a short time
            start = local(card, day, 15)
            for i in range(rnd.randint(4, 8)):
                add(card, start + dt.timedelta(minutes=6 * i), card.amount(), pb.CHANNEL_POS, rnd.choice(MCCS), f"mall-{i}")
for day in range(0, DAYS, 7):  # a small-ticket merchant (songs, fares) that many people use at the same time
    start = START + dt.timedelta(days=day, hours=12)
    for card in rnd.sample(cards, 60):
        add(card, start + dt.timedelta(seconds=rnd.randrange(1500)), rnd.uniform(20, 99), pb.CHANNEL_ECOMMERCE, "5815", "m-songs")


def fraud_time():
    return START + dt.timedelta(days=rnd.uniform(1.2, DAYS - 1))


def victims(n):
    return rnd.sample(cards, n)


for wave in range(3):  # leaked cards: tested at one merchant, then used for electronics (p.18)
    start, shop = fraud_time(), f"m-test-{wave}"
    for i, card in enumerate(victims(120)):
        tested = start + dt.timedelta(seconds=i * rnd.uniform(3, 6))
        add(card, tested, rnd.uniform(1, 10), pb.CHANNEL_ECOMMERCE, "5999", shop, label=1, pattern="card_testing", device=f"bot-{wave}-{i % 60}", new_device=True, ip=f"bot-ip-{wave}-{i % 80}", browser="HeadlessChrome/140")
        if rnd.random() < 0.35:
            add(card, tested + dt.timedelta(hours=rnd.uniform(1, 20)), rnd.uniform(15000, 90000), pb.CHANNEL_ECOMMERCE, "5732", f"m-{rnd.randrange(900):04d}", label=1, pattern="card_testing_cash_out",
                device=f"thief-{rnd.randrange(40)}", new_device=True, anonymous=rnd.random() < 0.6)
for card in victims(6):  # cloned cards at cash machines in several countries at once (p.24)
    start = fraud_time()
    for i in range(12):
        add(card, start + dt.timedelta(minutes=3 * i), rnd.uniform(8000, 25000), pb.CHANNEL_ATM, "6011", f"atm-{i}", rnd.choice(["IN", "GB", "US", "TH", "AE", "NL"]), label=1, pattern="multi_country_atm", terminal=f"atm-{i}")
for card in victims(60):  # cloned card in a shop abroad
    for i in range(rnd.randint(1, 3)):
        add(card, fraud_time() if i == 0 else rows[-1][0] + dt.timedelta(minutes=25), rnd.uniform(5000, 60000), pb.CHANNEL_POS, rnd.choice(["5311", "5732"]), f"m-abroad-{rnd.randrange(50)}", rnd.choice(["US", "GB", "XA", "XB"]), label=1, pattern="cloned_card_abroad")
for card in victims(80):  # account takeover from a new device
    start = fraud_time()
    for i in range(rnd.randint(1, 4)):
        add(card, start + dt.timedelta(minutes=8 * i), card.avg * rnd.uniform(3, 14), pb.CHANNEL_ECOMMERCE, rnd.choice(["5732", "6051", "5311"]), f"m-{rnd.randrange(900):04d}", label=1, pattern="account_takeover",
            device=f"ato-{card.id}", new_device=True, anonymous=rnd.random() < 0.7)
for card in victims(50):  # stolen card, spent quickly
    start = fraud_time()
    for i in range(rnd.randint(5, 14)):
        add(card, start + dt.timedelta(minutes=1.5 * i), card.avg * rnd.uniform(0.8, 4), pb.CHANNEL_POS, rnd.choice(MCCS), f"m-{rnd.randrange(900):04d}", label=1, pattern="stolen_card_spree")
for n in range(25):  # synthetic identity: three months of good behaviour, then cash-out (p.18)
    card = Card(CARDS + n)
    card.age = rnd.randint(88, 110)
    start = fraud_time()
    for i in range(rnd.randint(3, 6)):
        add(card, start + dt.timedelta(minutes=40 * i), rnd.uniform(40000, 95000), pb.CHANNEL_ECOMMERCE, rnd.choice(["6051", "4829"]), f"m-{rnd.randrange(900):04d}", label=1, pattern="synthetic_identity")
for card in victims(150):  # patient fraud that copies the cardholder. Rules are not expected to find it
    start = fraud_time()
    for i in range(rnd.randint(1, 3)):
        add(card, start + dt.timedelta(hours=5 * i), card.amount(), pb.CHANNEL_ECOMMERCE, rnd.choice(sorted(card.used_mccs)), f"m-{rnd.randrange(900):04d}", label=1, pattern="low_and_slow")

rows.sort(key=lambda r: (r[0], r[1].core.transaction_id))

# Who is behind each card, and where goods are sent (p.11). This part has its own random numbers and changes no value that
# a rule or a model reads. The fraud patterns share addresses and phones because the brief says that rings do so. A graph
# that finds them shows that it works, not how often real rings behave like this.
who = random.Random(SEED + 1)
LOCKERS, OFFICES, DROPS = 60, 150, 20  # places that many honest people share, and addresses of fraudsters


def address(ref, country):
    return pb.AddressRef(address_hash=f"addr-{ref}", city="sample", state="sample", country=country, postal_code="000000")


def family(n):
    return f"f{n // 40}" if n % 40 < 3 else f"f{n // 40}b" if n % 40 in (5, 6) and n % 80 < 40 else None  # the second kind shares a home, not a device


identities = []
home = {}
synthetic = sorted({r[1].core.card_number_hash for r in rows if r[3] == "synthetic_identity"})
for card_id, market in sorted({(r[1].core.card_number_hash, r[1].core.market) for r in rows}):
    n = int(card_id[-5:])
    ring = synthetic.index(card_id) // 5 if card_id in synthetic else None  # five rings of five
    f = family(n)
    home[card_id] = f"ring-{ring}" if ring is not None else f"home-{f or n}"
    phone = f"ring-{ring}-{n % 2}" if ring is not None else f"{f}" if f and who.random() < 0.4 else f"{n}"
    event = profile_pb.CustomerProfileUpdated(customer_hash=f"cust-{n:05d}", profile_version=1)
    event.header.occurred_at.FromDatetime(START)
    event.contacts.phones.add(phone_hash=f"phone-{phone}", carrier="sample", country=market)
    event.contacts.emails.add(email_hash=f"mail-{n}", domain="throwaway.example" if ring is not None else "mail.example", disposable=ring is not None)
    event.contacts.home_addresses.append(address(home[card_id], market))
    identities.append(event)
drop_of = {}
for _, tx, label, pattern, *_ in rows:
    core = tx.core
    n = int(core.card_number_hash[-5:])
    tx.profile.customer_hash, tx.profile.account_hash = f"cust-{n:05d}", f"acct-{n:05d}"
    if core.channel != pb.CHANNEL_ECOMMERCE or core.merchant.mcc in ("5815", "6051", "4829") or pattern == "card_testing":
        continue  # nothing is shipped
    if pattern in ("card_testing_cash_out", "account_takeover", "low_and_slow"):
        place = drop_of.setdefault(core.card_number_hash, f"drop-{who.randrange(DROPS)}" if who.random() < 0.6 else f"locker-{who.randrange(LOCKERS)}")
    else:
        place = who.choices([home[core.card_number_hash], f"locker-{n % LOCKERS}", f"office-{n % OFFICES}", f"gift-{who.randrange(10**6)}"], [80, 9, 8, 3])[0]
    core.shipping_address.CopyFrom(address(place, core.market))
OUT.mkdir(parents=True, exist_ok=True)


def varint(n):
    out = bytearray()
    while n > 127:
        out.append(n & 127 | 128)
        n >>= 7
    return bytes(out + bytes([n]))


with open(OUT / "transactions.bin", "wb") as data, open(OUT / "labels.csv", "w", newline="", encoding="utf-8") as labels:
    writer = csv.writer(labels, lineterminator="\n")
    writer.writerow(["transaction_id", "fraud", "pattern", "is_new_country", "is_new_mcc", "ecom_share_90d"])
    for _, tx, label, pattern, new_country, new_mcc, share in rows:
        body = tx.SerializeToString(deterministic=True)
        data.write(varint(len(body)) + body)
        writer.writerow([tx.core.transaction_id, label, pattern, str(new_country).lower(), str(new_mcc).lower(), share])
with open(OUT / "identities.bin", "wb") as data:
    for event in identities:
        body = event.SerializeToString(deterministic=True)
        data.write(varint(len(body)) + body)
fraud = sum(r[2] for r in rows)
print(f"{len(rows)} transactions, {fraud} fraudulent ({fraud / len(rows):.2%}), {len(cards)} cards, {DAYS} days, seed {SEED} -> {OUT}")
