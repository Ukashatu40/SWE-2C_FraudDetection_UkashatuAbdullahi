# ADR-011: A small evaluator of our own instead of a rule engine product

Status: Accepted (Day 7)
Related: ADR-001 (Java), brief pp.6, 9, 32

## Context

The brief prescribes the rule model: 10 operators, windows, nesting, 5 actions, priorities with short-circuit, chaining and a time limit. Rules are written by analysts, must be explainable, and run in a few milliseconds.

## Options

| Option | For | Against |
|---|---|---|
| Drools | mature, decision tables, tooling | its language allows arbitrary Java in rules; the brief's schema would have to be translated into it; rule order follows from the engine and is harder to explain |
| OPA | strong tooling, separate process | made for access policies; windows and scores are foreign to it; one more network call |
| CEL or a similar expression language | small, safe | expressions are text, so a UI cannot edit them easily; windows and actions still have to be built |
| Own evaluator | exactly the prescribed model; every step can be explained; no code in rules | we maintain it |

## Decision

Own evaluator. The whole rules-core module has about 800 lines of Java, lifecycle included, without a framework. The condition tree compiles to a sealed set of four node types (and, or, not, comparison). Missing values follow three-valued logic. Patterns run on RE2J.

## Consequences

- Rules are data. They cannot run code, loop or open connections, which makes the security review simple.
- Rule sets are evaluated one rule after the other. With 20 rules this takes microseconds. With several thousand, an index over common conditions would be needed. Drools solves this already, so this decision should be revisited above about 1,000 rules (ASSUMED).
- There is no ready-made management UI. The brief expects one, and it would edit the same JSON.
