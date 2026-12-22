"""Day 15 consistency check (brief p.36): service names and data flows match across all documents.

Checks, against the registries named in configs/assembly/consistency.yaml:
  1. every registry of services holds exactly the business services (plus the platform units it names);
  2. every hyphenated service-like word in documents, diagrams and configuration is a service or a listed exception;
  3. every word of the form fraud.x.y is a topic, a DLQ, a span attribute, a log field or a listed exception;
  4. every title-case "... Service" in text is a listed exception (our services are named by id);
  5. every ADR-NNN that is mentioned exists;
  6. every topic in the registry has a producer, and its producers and consumers are services;
  7. the synchronous calls between services (gRPC and HTTP, from the communication matrix of Day 10) have no cycle,
     so no service waits on itself (badge Decomposition Master, p.21). Events may loop; calls may not.
The Kafka edges of the C4 container diagram are compared with the registry by samples/event-model/check_c4.py.
Planted mistakes (--self-test) must each be found.  Run from the repository root.
"""
import pathlib
import re
import sys

import yaml

CONFIG = yaml.safe_load(open("configs/assembly/consistency.yaml"))
SKIP = {".git", ".venv", "node_modules", "target", "__pycache__"}
SERVICE_WORD = re.compile(
    r"(?<![\w/.<-])([a-z]+(?:-[a-z]+){0,3}-(?:service|svc|engine|scoring|detection|analysis|store|ingestion|profile|"
    r"management|compliance|data|gateway|guard|probe|api|preview|upkeep))(?![\w/<>-]|\.md|\.ya?ml|\.java|\.py)")
TOPIC_WORD = re.compile(r"(?<![\w.])(fraud\.[a-z][a-z0-9_-]*(?:\.[a-z][a-z0-9_-]*)+)")
DISPLAY = re.compile(r"\b(?!(?:The|A|An|This|That|Each|Every|Our) )((?:[A-Z][a-zA-Z]+ ){1,3}Service)\b")
ADR = re.compile(r"ADR-(\d{3})")
MD_LINK_TARGET = re.compile(r"\]\([^)]*\)")


def load(path):
    return yaml.safe_load(open(path))


def names(node, key=None):
    """Service names of a registry, whether it is a mapping, a list of names or a list of entries."""
    if isinstance(node, dict):
        return set(node)
    return {n if isinstance(n, str) else n[key or ("name" if "name" in n else "service")] for n in node}


def registry():
    delivery = names(load("configs/delivery/services.yaml")["services"])
    business = names(load("configs/observability/sla.yaml")["services"])
    tracing = load("configs/observability/tracing.yaml")
    logging = load("configs/observability/logging.yaml")
    topics = load("configs/kafka/topics.yaml")
    fields = {f["name"] for section in ("mandatory", "in_a_trace", "optional") for f in logging.get(section) or [] if isinstance(f, dict)}
    return {
        "delivery": delivery,
        "business": business,
        "topics": {t["name"]: t for t in topics["topics"]},
        "dlq": set(topics["dlq_topics"]),
        "attributes": {a["name"] for a in tracing["attributes"]} | fields,
    }


def text_files():
    roots = ["docs", "diagrams", "configs", "api-specs", "samples/kubernetes", "samples/helm"]
    singles = [pathlib.Path(p) for p in ("README.md", "PROJECT_STATUS.md")]
    found = list(singles)
    for root in roots:
        for p in pathlib.Path(root).rglob("*"):
            if (p.is_file() and p.suffix in {".md", ".yaml", ".yml", ".json", ".proto"} and not SKIP & set(p.parts)
                    and p != pathlib.Path("configs/assembly/consistency.yaml")):
                found.append(p)
    return found


def check(reg, files, config=CONFIG):
    problems = []
    platform = set(config["platform_units"])
    if reg["delivery"] != reg["business"] | platform:
        problems.append(f"services.yaml {sorted(reg['delivery'])} is not the business services plus {sorted(platform)}")
    for r in config["registries"]:
        node = load(r["file"])[r["path"]]
        held = names(node, r.get("key"))
        wanted = reg["business"] | set(r.get("plus", []))
        if held != wanted:
            problems.append(f"{r['file']}: missing {sorted(wanted - held)}, unknown {sorted(held - wanted)}")

    allowed_words = set(config["not_services"]) | reg["delivery"]
    postgres = {f"postgres-{s}" for s in reg["delivery"]}
    topic_patterns = [re.compile(p) for p in config["not_topics"]["patterns"]]
    topic_names = set(reg["topics"]) | reg["dlq"] | reg["attributes"] | set(config["not_topics"]["names"] or {})
    adrs = {p.name[4:7] for p in pathlib.Path("docs/adr").glob("ADR-*.md")}
    for path in files:
        text = path.read_text(encoding="utf-8")
        prose = MD_LINK_TARGET.sub("]", text) if path.suffix == ".md" else text
        for word in set(SERVICE_WORD.findall(prose)):
            if word not in allowed_words and word not in postgres:
                problems.append(f"{path}: '{word}' is not a service of configs/delivery/services.yaml nor a listed exception")
        for word in set(TOPIC_WORD.findall(text)):
            if word not in topic_names and not any(p.search(word) for p in topic_patterns):
                problems.append(f"{path}: '{word}' is not a topic, DLQ, span attribute or log field")
        if path.suffix == ".md":
            for name in set(DISPLAY.findall(text)):
                if name not in config["display_names_allowed"]:
                    problems.append(f"{path}: '{name}': name services by their id (rule-engine), or list the name")
        for number in set(ADR.findall(text)):
            if number not in adrs:
                problems.append(f"{path}: ADR-{number} does not exist")

    for name, topic in reg["topics"].items():
        producers = names(topic.get("producers") or [], "service")
        consumers = names(topic.get("consumers") or [], "service")
        if not producers:
            problems.append(f"topics.yaml {name}: needs a producer")  # no consumer is allowed: replay only (raw)
        for s in producers | consumers:
            if s not in reg["delivery"]:
                problems.append(f"topics.yaml {name}: '{s}' is not a service")
    return problems


def synchronous_calls():
    """Caller to callees, from the model that also generates the mesh policies (samples/security/security_lib.py)."""
    sys.path.insert(0, "samples/security")
    from security_lib import Model

    model = Model()
    return {s: sorted(model.callees(s)) for s in model.services}


def cycle(graph):
    """One cycle of the graph as a list of nodes, or None (depth-first search with three colours)."""
    state, stack = {}, []

    def visit(node):
        state[node] = "open"
        stack.append(node)
        for nxt in graph.get(node, []):
            if state.get(nxt) == "open":
                return stack[stack.index(nxt):] + [nxt]
            if nxt not in state and (found := visit(nxt)):
                return found
        state[node] = "done"
        stack.pop()
        return None

    for node in sorted(graph):
        if node not in state and (found := visit(node)):
            return found
    return None


def self_test(reg):
    """Each planted mistake must be reported once."""
    scratch = pathlib.Path("target/consistency-self-test")
    scratch.mkdir(parents=True, exist_ok=True)
    planted = {
        "a.md": "The fraud-engine calls the scoring.",
        "b.md": "Events go to fraud.rules.lifecycle.",
        "c.md": "The Rule Engine Service evaluates.",
        "d.md": "See ADR-099.",
        "e.yaml": "consumer: rules-engine",
    }
    for name, body in planted.items():
        (scratch / name).write_text(body, encoding="utf-8")
    found = check(reg, sorted(scratch.iterdir()))
    missing = [n for n in planted if not any(f"/{n}:" in p for p in found)]
    for p in scratch.iterdir():
        p.unlink()
    scratch.rmdir()
    if cycle({"rule-engine": ["feature-store"], "feature-store": ["risk-scoring"], "risk-scoring": ["rule-engine"]}) is None:
        missing.append("call cycle")
    return missing


def main():
    reg = registry()
    files = text_files()
    problems = check(reg, files)
    calls = synchronous_calls()
    if found := cycle(calls):
        problems.append(f"synchronous calls form a cycle: {' -> '.join(found)}")
    missed = self_test(reg)
    print(*problems, sep="\n", end="\n" if problems else "")
    if missed:
        print(f"planted mistakes not found: {missed}")
    print(f"consistency: {len(files)} files, {len(reg['delivery'])} services, {len(reg['topics'])} topics, "
          f"{len(reg['dlq'])} DLQs, {len(reg['attributes'])} attributes and fields, "
          f"{sum(map(len, calls.values()))} synchronous calls without a cycle; {len(problems)} problems; "
          f"{6 - len(missed)} of 6 planted mistakes found")
    sys.exit(1 if problems or missed else 0)


if __name__ == "__main__":
    main()
