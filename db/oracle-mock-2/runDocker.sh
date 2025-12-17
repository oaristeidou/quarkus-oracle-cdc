#!/bin/bash
# Build the Docker image
docker build -t oracle-db-diff-2 .

# Run the container
docker rm -f oracle-diff-container-2 >/dev/null 2>&1 || true
docker run -d \
  --name oracle-diff-container-2 \
  -e ORACLE_PASSWORD=Oracle123 \
  -e ENABLE_ARCHIVELOG=true \
  -p 1522:1521 \
  -p 5502:5500 \
  oracle-db-diff-2