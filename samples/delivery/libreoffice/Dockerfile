# LibreOffice without a screen, to recalculate the cost model and read back its values (cost_model_test.py).
# Only a test tool: nothing of it reaches an image of the platform.
FROM debian:trixie-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends libreoffice-calc-nogui python3-uno \
 && rm -rf /var/lib/apt/lists/*
COPY recalc.py /recalc.py
USER 1000:1000
ENV HOME=/tmp
ENTRYPOINT ["python3", "/recalc.py"]
