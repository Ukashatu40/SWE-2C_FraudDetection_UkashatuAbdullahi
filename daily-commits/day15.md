# Day 15: Final Assembly, Review and Board Presentation

Commit tag: Day15_Final_Assembly
Date: 2026-12-22
Hours worked: [fill]

## Work done

- [Master Architecture Document](../docs/MASTER_ARCHITECTURE.md): the whole design in 15 sections with an overview diagram, the decision path, detection, security, operations, delivery, migration, the case studies, an answer for each Board member (p.19) and the risks. Its ADR index and day map are generated
- [ERROR_DETECTION.md](../docs/ERROR_DETECTION.md): five main findings in the brief and twelve further ones, each with its pages, the evidence and the correction in this design; external claims checked against their sources on 2026-12-22
- [Rubric self-review](../docs/RUBRIC_SELF_REVIEW.md) against the six levels of p.20 and the seven dimensions of p.43, with the badges of p.21 and the submission rules
- Names checked across documents: `samples/assembly/check_consistency.py` with `configs/assembly/consistency.yaml` compares service names, topics, DLQs, attributes and ADR references in every document with the registries, and checks that the synchronous calls have no cycle. 6 planted mistakes
- `check_links.py` now also checks `#anchors` against the headings of the target document
- Consolidated PDF (p.37): `configs/assembly/master.yaml` places every Markdown document under `docs/` and `diagrams/` in exactly one of 18 parts labelled by day; `assemble.py` checks that and fills the generated sections; `build_pdf.mjs` prints it with Chrome, with diagrams drawn, links inside the PDF, bookmarks and a manifest of the sources
- Board presentation in `presentation/` (p.36, p.40): 14 timed slides and 2 backup slides, written by `samples/assembly/build_deck.cjs` with pptxgenjs; speaker notes in the deck and in `speaker-notes.md`; the PDF printed by LibreOffice in a container; the script fails above 15 minutes of notes
- Two new checks in the runner (38 in all): the Board presentation and the master document with its submission files
- Rolling release: the proof that no accepted payment is lost is written out step by step in `configs/delivery/pipeline.yaml`, tied to the code and the test that shows it
- Corrections found by the checks: ADR-001 to ADR-006 now name their day; a rule lifecycle topic that does not exist (`fraud.rules.lifecycle`) replaced by the audit entry it is; the Cosmos case uses the verified figures; ADR-029 counts 15 deployable units

## Decisions

- One consolidated PDF, not two: the brief allows one or two, and one PDF keeps every cross-reference a link. The deck has its own PDF in `presentation/`
- Every document is printed whole; nothing is summarised for the PDF. The master document is the summary, at the front
- A diagram much wider than high is turned a quarter on its page instead of shrunk; a table that would not fit the page may break long names. Chrome shrinks every page of a PDF to its widest element, so nothing may be wider than the page (checked)
- The deck asks the Board for three decisions: phases 0 to 2 (18 weeks, the monolith keeps deciding), the Neo4j licence, and the cut-over gate
- The speaker notes are timed at 130 words a minute, so that 13.4 minutes of notes leave time for slide changes within 15

## Results

- `check_consistency.py`: 383 files, 15 services, 13 topics, 10 DLQs, 37 attributes and fields, 18 synchronous calls without a cycle; 0 problems; 6 of 6 planted mistakes found
- `assemble.py --check`: 18 parts, 247 documents, 28 machine-readable deliverables; 0 problems
- Consolidated PDF: 525 A4 pages, 76 diagrams (30 turned), 25 wide tables, not encrypted; every one of the 247 documents found in its text
- Deck: 16 slides, 13.4 minutes of notes; the file passes the OOXML validation; every slide looked at in the PDF
- Every number on the slides was compared with the document it comes from. Two slides were wrong and are corrected: the PCI DSS scope includes api-gateway (ADR-018), and the shadow phase influences no outcome (migration, rule 2)

## Problems

- The first PDF printed the C4 container diagram at a size nobody could read; landscape pages for wide diagrams then shrank the text of every page, because Chrome lays a PDF out at one width. Fixed by turning wide diagrams and by keeping every element within the page width
- Tables split words in the middle ("PostgreS QL"); only names inside table cells may now break anywhere, and only in tables that would not fit
- The overview diagram of the master document failed on dots in edge labels; the builder now counts a Mermaid error picture as a failure
- LibreOffice needed its own profile directory in the container (as on Day 14)

## Open

- The deck has not been rehearsed aloud; the timing is from word counts. The video of p.36 (optional) is not made
- The scores of the rubric self-review are my estimate, not a measurement
- The owner reviews ERROR_DETECTION.md, the RTM and the AI usage log, fills the hours, and confirms how the daily commits were timed (14 day tags on 8 calendar dates)
- Transfer of the repository to ZethetaIntern (p.37) is the owner's step; the repository is public and the owner will make it private before the submission

## After the push

The platform job of CI had failed since Day 10 and the image jobs since Day 14; nobody had looked. Fixed and checked locally:

- transaction-ingestion answered a replay with another `decided_at` than the first answer: PostgreSQL keeps microseconds and rounds, a Linux clock gives nanoseconds (a Mac gives microseconds, so it passed here). The ledger now stores and returns the time cut to microseconds; the test decisions carry nanoseconds, and the replay test failed before the fix
- The smoke test repeated an unanswered payment for 2.5 s, shorter than the 5 s a circuit stays open; it now repeats for 20 s (60 s on GitHub)
- The graph check of the smoke test took "rules:partial" for "nothing but the graph missing"; it now waits until only the graph is missing
- The image jobs of the delivery workflow ran the image test without its Python packages (grpc); they now install `samples/requirements.txt`
- Second CI run: Envoy's spans were missing from the trace. The collector publishes its port on 127.0.0.1, which Docker Desktop reaches through host.docker.internal but Linux does not (there the name is the bridge). Envoy now joins the network of the trace stack and sends to the collector container directly
- Third CI run: a rule-engine test shut its shadow executor down as soon as the answer arrived; the service starts the shadow rules only after sending the answer, so on a slow machine the work was refused and dropped, as designed. The test now waits up to 5 s for the shadow measurement
- Fourth CI run: a gateway-guard test gave Redis 1 ns to answer and expected nothing; on a slow machine the answer could come first. It now uses a connection whose calls never complete. Pausing the Redis container instead disturbed the next test, so that was not kept. The tightening test gives its factor 1 s instead of 300 ms, so its 200 calls fit on a slow machine. `mvn install`: 239 tests pass
- Fifth CI run: every traced JVM printed "Sharing is only supported for boot loader classes because bootstrap classpath has been appended", a line that is not JSON. The JDK of GitHub has a CDS archive and the agent is on the boot class path; the images have no CDS archive (jlink without `--generate-cds-archive`), so production does not print it. The test starts the JVMs with `-Xshare:off`, as the images run; reproduced and checked in the Temurin 25 container
- `alerting_test.py` (after the smoke test in CI, so not run there since Day 10) failed once locally: a consequence paged before its cause reached Alertmanager. The test divided the P1 group_wait to 1 s, below its own 2 s evaluation; it now keeps at least two evaluations. 20 of 20 twice
- Inhibition, decided by the owner: the decision-path alerts are evaluated every 15 s and the P1 group_wait is 10 s, so a consequence that fired in the same evaluation as its cause could page beside it. `check_monitoring.py` now demands that a hidden alert waits one evaluation longer than every alert that hides it (planted mistake added, 27 found). It found 9 pairs; changed: RiskScoringUnavailable 1m to 1m15s, IngestionUnavailable 1m to 1m30s, ModelInputsMissing 5m to 5m30s, ModelMissesFraud, TerminalIncidentOpen and DeadLetterPresent 0s to 30s, DetectionRateBelowTarget 0s to 1m. The promises of Day 8 (fallbacks.yaml, ml/monitoring.yaml) now say the same times. `alerting_test.py` keeps the order at its shortened scale (2 s per evaluation)
- Sixth CI run: two more lines outside JSON. ONNX Runtime warned about a display adapter of the Azure machine that is not on PCI; its environment now logs errors only (reproduced with a fake adapter in the Temurin 25 container: the warning at the default level, none at ERROR). Netty in gateway-guard loaded its native library, and Java 25 warned about native access: `--enable-native-access=ALL-UNNAMED` is now in every image (services.yaml, Dockerfiles regenerated) and in the gateway-guard of the gateway test, as the smoke test already gave it to the other services. Both lines would have been in the logs of the pods too
- `alerting_test.py` failed once more on a loaded laptop: the P3 digest mail waited 120 s, and needs about 100 s on a quiet one (CredentialGuessing reads a 5-minute rate of a counter that has just started). It now waits up to 240 s. After all changes: `rules_test.py` 76 alerts in 182 cases, `alerting_test.py` 20 of 20, `gateway_test.py` 37 of 37, smoke test 46 of 46
- Seventh CI run: the smoke and alerting tests pass on GitHub. Two problems were left:
  - `gateway_test.py` asked the dashboard as the same person every 0.2 s while it waited for the circuit, which Envoy judges every 10 s. On GitHub the circuit took longer than here, and that person reached the limit of 60 requests a minute first, so the test saw the rate limit and not the circuit. The calls now go to 200 people in turn
  - An image build got HTTP 429 from Maven Central: every image job downloads at the same time. The Maven build inside the images now retries up to 10 times, waiting from 5 s and doubling (resolver 2.0.27, which already retried 3 times by default; services.yaml, Dockerfiles regenerated)
  - `image_test.py` now also demands that every line an image writes is JSON, so the image itself is checked, not only the smoke test. Started without `--enable-native-access`, the anomaly-detection image writes four Java warnings and the check fails; with it, the image passes (98.4 MB compressed, ready 11.8 s). `gateway_test.py` 37 of 37: the circuit opened after 6.3 s and closed 8.7 s after the service was well
- Eighth CI run: the delivery workflow is green, all 8 images with the JSON log check. In the platform job, the ingestion test of Day 10 that had failed once and was not reproduced failed again: 40 payments of one new card at once found the pool with 7 of its 20 connections open, and payments that waited 250 ms for one were refused with UNAVAILABLE, as designed. The two concurrent tests now repeat a refused payment with the same channel_reference, as a channel does. With a pool of 2 connections the old test fails and the new one passes. `mvn install`: 239 tests pass
- Note for local runs: the VS Code Java extension (its own Java 21) builds into the same `target/` folders when a source changes, and cannot compile this Java 25 code; Maven then runs classes that say "Unresolved compilation problem". The checks above ran in a copy of the repository
- Smoke test after the fixes: 46 of 46 checks pass (MEASURED on the laptop, one run: whole decision path p50 18.4 ms, p99 52.2 ms, 0 of 5,000 unanswered; the Day 14 run gave p99 31.8 ms); again 46 of 46 after the network change, the trace with all 8 services and 38 spans

## Next

Owner review, commit, tag Day15_Final_Assembly, push; then the transfer.
