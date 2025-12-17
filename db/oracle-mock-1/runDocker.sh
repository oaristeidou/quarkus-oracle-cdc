#!/bin/bash
# Build the Docker image
docker build -t oracle-db-diff-1 .

# Run the container
docker rm -fv oracle-diff-container-1 >/dev/null 2>&1 || true
docker run -d \
  --name oracle-diff-container-1 \
  -e ORACLE_PASSWORD=Oracle123 \
  -e ENABLE_ARCHIVELOG=true \
  -p 1521:1521 \
  -p 5500:5500 \
  oracle-db-diff-1