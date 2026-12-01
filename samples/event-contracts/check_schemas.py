"""Cross-check the Kafka topology against the Protobuf event schemas (Day 4).

Compiles nothing itself: it reads a descriptor set produced by protoc or buf, and
configs/kafka/topics.yaml, then checks that
  1. every topic record type exists in package fraud.events.v1,
  2. field 1 of every event record is `header` of type fraud.events.v1.EventHeader,
  3. the topic key field exists in the record (searched up to 3 levels of nesting),
  4. every event record (a message whose field 1 is the header) is used by some topic,
     except those listed in NOT_PUBLISHED.

Usage:
  python -m grpc_tools.protoc -I api-specs/protobuf --include_imports \
      --descriptor_set_out=/tmp/events.desc \
      api-specs/protobuf/fraud/common/v1/*.proto api-specs/protobuf/fraud/events/v1/*.proto
  python samples/event-contracts/check_schemas.py /tmp/events.desc configs/kafka/topics.yaml
Exit code 1 on any failure.
"""
import sys
import yaml
from google.protobuf import descriptor_pb2

PKG = "fraud.events.v1"
NOT_PUBLISHED = {"AuditRecord"}  # stored form, returned by the regulatory API only

desc_path, topics_path = sys.argv[1], sys.argv[2]
fds = descriptor_pb2.FileDescriptorSet()
fds.ParseFromString(open(desc_path, "rb").read())

messages = {}  # full name -> DescriptorProto
for f in fds.file:
    for m in f.message_type:
        messages[f"{f.package}.{m.name}"] = m

cfg = yaml.safe_load(open(topics_path))
errors = []


def find_field(msg, name, depth=3):
    for fld in msg.field:
        if fld.name == name:
            return True
        if depth > 0 and fld.type == fld.TYPE_MESSAGE:
            sub = messages.get(fld.type_name.lstrip("."))
            if sub is not None and find_field(sub, name, depth - 1):
                return True
    return False


used = set()
for t in cfg["topics"]:
    full = f"{PKG}.{t['record']}"
    used.add(t["record"])
    m = messages.get(full)
    if m is None:
        errors.append(f"{t['name']}: record {full} not found")
        continue
    f1 = next((f for f in m.field if f.number == 1), None)
    if f1 is None or f1.name != "header" or f1.type_name.lstrip(".") != f"{PKG}.EventHeader":
        errors.append(f"{t['record']}: field 1 must be header of type {PKG}.EventHeader")
    if not find_field(m, t["key"]):
        errors.append(f"{t['name']}: key field '{t['key']}' not found in {t['record']}")

for full, m in messages.items():
    if not full.startswith(PKG + "."):
        continue
    name = m.name
    f1 = next((f for f in m.field if f.number == 1), None)
    is_event = f1 is not None and f1.name == "header"
    if is_event and name not in used and name not in NOT_PUBLISHED:
        errors.append(f"event record {name} is not used by any topic")

print(f"topics checked: {len(cfg['topics'])}; distinct records: {len(used)}; messages in {PKG}: "
      f"{sum(1 for k in messages if k.startswith(PKG + '.'))}")
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All schema checks passed.")