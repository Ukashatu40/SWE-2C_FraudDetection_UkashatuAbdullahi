# LibreOffice Impress without a screen, to print the Board presentation as PDF (samples/assembly/build_deck.cjs --pdf).
# Carlito and Caladea have the widths of Calibri and Cambria, so the PDF breaks lines where PowerPoint does.
# Only a build tool: nothing of it reaches an image of the platform.
FROM debian:trixie-slim
RUN apt-get update \
 && apt-get install -y --no-install-recommends libreoffice-impress-nogui fonts-crosextra-carlito fonts-crosextra-caladea fonts-dejavu-core \
 && rm -rf /var/lib/apt/lists/*
USER 1000:1000
ENV HOME=/tmp
WORKDIR /work
ENTRYPOINT ["soffice", "-env:UserInstallation=file:///tmp/lo-profile", "--headless", "--norestore", "--convert-to", "pdf", "--outdir", "/work"]
