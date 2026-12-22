# ADR-003: Mermaid for all architecture diagrams

- Status: Accepted (Day 2)
- Date: 2026-11-29
- Source: [PDF] Draw.io or Mermaid, exported as SVG or PNG (p.28); Mermaid renders in GitHub Markdown (p.39)

## Options considered

| Option                          | For                                                | Against                                             |
| ------------------------------- | -------------------------------------------------- | --------------------------------------------------- |
| Mermaid flowcharts styled as C4 | Text in the repo, renders on GitHub, no extra tool | Not native C4 notation; no model-driven consistency |
| Mermaid C4 syntax               | Native C4 shapes                                   | Experimental, limited layout control                |
| Structurizr DSL                 | One model for all levels                           | New tool and workflow to learn and render           |
| Draw.io                         | Full visual control                                | Binary-style files, harder to diff and review       |

## Decision

Mermaid flowcharts with C4 conventions (person, system, container, tags, legend). Source and exported SVG and PNG are committed side by side.

## Consequences

Service names must stay consistent by discipline. A script check over diagram and document names is added later.
