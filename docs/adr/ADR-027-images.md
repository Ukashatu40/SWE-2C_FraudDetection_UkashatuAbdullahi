# ADR-027: Images under 100 MB compressed: a jlink runtime, trimmed jars and distroless

Status: Accepted (Day 14)
Related: ADR-001, ADR-018, ADR-020, brief p.16 (A4.1). Source: [services.yaml](../../configs/delivery/services.yaml). Generator: [delivery_lib.py](../../samples/delivery/delivery_lib.py). Results: [images.md](../11-infrastructure/images.md)

## Context

p.16 asks for multi-stage images under 100 MB, distroless or Alpine, user 1000, `/healthz`, `EXPOSE` and labels for version, commit and build date. ADR-001 chose Java 25 and Spring Boot and said that the size would be measured on Day 14, and the reason recorded if it is missed.

A plain Spring Boot image on a full JRE is 300 to 400 MB. Our services also carry gRPC with Netty, Protobuf, the Kafka client, and in two cases large native libraries: ONNX Runtime ships its native code for six platforms in one jar (anomaly-detection) and the Envoy control-plane API jar of gateway-guard holds 32 MB of generated classes, of which the guard uses a few hundred.

The brief does not say how size is measured. A registry stores and transfers compressed layers; `docker images` shows the unpacked size. They differ by about 1.5 times.

## Decision

1. **The limit is checked on the compressed size**, the bytes a node pulls (`docker save | gzip -6`), and the unpacked size is reported beside it. Both are in [images.md](../11-infrastructure/images.md); a reader who means the other one can see it.
2. **A runtime made by jlink** with only the 14 modules the services need (listed in services.yaml; `java.desktop` because Spring uses `java.beans`), `--strip-debug`, no man pages or header files, `libjvm.so` stripped, and the desktop native libraries removed (AWT, fonts, images, sound). The same runtime for every service, so it is one shared layer.
3. **TrimJars**, a dependency-free Java program in the build stage ([TrimJars.java](../../samples/platform/container/TrimJars.java)):
   - removes native code for other platforms than linux-x86_64 from every jar;
   - `--shrink <jar>`: keeps only classes reachable from our code (constant pool walk) in large generated jars (Envoy API, Google common protos, our contracts). Every kept class is loaded and initialised in the build; a missing class fails the build, not the pod;
   - `--extract <jar>=<dir>`: moves native libraries out of a jar into a directory of the image, because the pods have a `noexec` `/tmp` and ONNX Runtime would otherwise unpack its library there (anomaly-detection failed to start before this);
   - keeps the file permissions of a rewritten jar. The first version wrote mode 600 owned by root, and rule-engine failed with `NoClassDefFoundError` as user 1000. The image test now lists every file under `/app` that user 1000 cannot read.
4. **distroless `base-nossl-debian13:nonroot`** (glibc, no shell, no package manager; Java brings its own TLS). anomaly-detection uses `cc-debian13` for the C++ runtime that ONNX Runtime needs.
5. **Layers in the order of change**: runtime, dependencies, configuration and model, application classes. A code change replaces only the last few megabytes.
6. **HEALTHCHECK without a shell**: a 2 KB Java class ([Healthz.java](../../samples/platform/container/Healthz.java)) calls `/healthz`, because distroless has no curl.
7. **Versions with fixed vulnerabilities are pinned** in the parent pom when the scan finds a fixed HIGH or CRITICAL finding (Guava, lz4-java, snappy-java on Day 14). The scan of the pipeline fails on such findings.
8. **The model and the configuration are in the image.** A model change is a release with a canary (ADR-028), not a file that changes under a running pod.

## Alternatives considered

- **GraalVM native image.** Images of 60 to 90 MB and start-up in milliseconds, but gRPC, Netty, the Kafka client, the Neo4j driver and ONNX Runtime all need reflection configuration, and a native build of eight services takes long on every commit. Start-up is not our problem: pods start in seconds and take calls after `/readyz`. Kept as an option for the two largest images.
- **Alpine with musl.** Smaller base, but ONNX Runtime and Netty's native transport are built for glibc; a musl JRE is another build to trust.
- **Measure the unpacked size.** Two images would be above 100 MB unpacked even after trimming; meeting the letter would mean removing features, for a number nothing pulls or stores.
- **ProGuard over all jars.** Shrinks more, but it renames and removes members that Spring, gRPC and Protobuf find by reflection; the rules would be long and brittle. TrimJars removes whole classes only, and only in the jars named.

## Consequences

- Sizes, start-up time and memory are in [images.md](../11-infrastructure/images.md), MEASURED on a laptop and repeated by the image test of the pipeline. All 8 images: 78.8 to 98.3 MB compressed, 114 to 164 MB unpacked.
- What the trimming changed (compressed, MEASURED): gateway-guard 119.9 to 87.1 MB (Envoy API jar 32.0 to 1.3 MB); anomaly-detection 101.8 to 98.3 MB, and it starts now (ONNX Runtime library outside `/tmp`). anomaly-detection is the closest to the limit: its unpacked size of 164 MB is the ONNX library and the models.
- TrimJars is a piece of build code we own. Its safety net is the load of every kept class in the build and the gRPC call to every image in the image test.
- A new dependency that is large can push an image over the limit; the image test fails then, and the choice is to trim it or to record the reason here.
