# Use a lightweight Oracle XE image
#FROM gvenzl/oracle-xe:21-slim
FROM docker.io/gvenzl/oracle-xe:21-slim

USER root

# Set default database password (override at runtime if needed)
# This user/password will be for SYS, SYSTEM, and PDBADMIN.
ENV ORACLE_PASSWORD=Oracle123

# Optionally set DB name and charset
ENV ORACLE_CHARACTERSET=AL32UTF8

# Install libaio (required)
# Use microdnf for Oracle Linux 8 (which this image is based on)
RUN microdnf install libaio wget unzip

# Download and install Oracle Instant Client
WORKDIR /opt/oracle
RUN wget https://download.oracle.com/otn_software/linux/instantclient/191000/instantclient-basic-linux.x64-19.10.0.0.0dbru.zip && \
    unzip instantclient-basic-linux.x64-19.10.0.0.0dbru.zip && \
    rm instantclient-basic-linux.x64-19.10.0.0.0dbru.zip

# Set environment variables so Python can find the library
ENV LD_LIBRARY_PATH=/opt/oracle/instantclient_19_10

# Note: Do NOT set TWO_TASK globally here. It can interfere with non-interactive
# startup scripts by forcing a listener-based connection before services register
# (causing ORA-12514). We instead configure TWO_TASK for interactive shells only
# via /etc/profile.d below so that `sqlplus system/$ORACLE_PASSWORD` defaults to
# XEPDB1 when you exec into the container.

## Install init scripts with correct permissions as root (container runs as oracle later)
# Place SQL in a stable path and use wrapper scripts to ensure PDB connectivity
# Copy SQL once into a custom directory
COPY ./init-db.sql /opt/oracle/scripts/custom/init-db.sql

# Initialize the database schema and seed data on first run using a wrapper that connects to XEPDB1.
# The base image executes scripts (both .sh and .sql) in /container-entrypoint-initdb.d exactly once.
COPY ./init-db.sh /container-entrypoint-initdb.d/01-init-db.sh
RUN chmod 0755 /container-entrypoint-initdb.d/01-init-db.sh && \
    chown oracle:oinstall /container-entrypoint-initdb.d/01-init-db.sh

# Also ensure schema is present on every container start (not only first init) via startup hook.
# The base image executes any scripts under /opt/oracle/scripts/startup on each start.
COPY ./init-db.sh /opt/oracle/scripts/startup/01-init-db.sh
RUN chmod 0755 /opt/oracle/scripts/startup/01-init-db.sh && \
    chown oracle:oinstall /opt/oracle/scripts/startup/01-init-db.sh

# For interactive shells, default SQL*Plus to the PDB XEPDB1.
# This file is sourced on login shells so it won't affect non-interactive
# init/startup scripts used by the base image.
RUN printf "export TWO_TASK=XEPDB1\n" > /etc/profile.d/two-task.sh && \
    chmod 0644 /etc/profile.d/two-task.sh && \
    chown root:root /etc/profile.d/two-task.sh

# Ensure interactive non-login shells (like `docker exec -it ... bash`) also pick up
# /etc/profile.d settings by sourcing them from oracle's ~/.bashrc
# Create home directory if it doesn't exist yet (some base image variants may omit it at build time)
RUN mkdir -p /home/oracle && \
    chown oracle:oinstall /home/oracle && \
    printf '# ~/.bashrc added by project to source /etc/profile.d for interactive shells\n' \
         > /home/oracle/.bashrc && \
    printf 'if [ -f /etc/profile ]; then . /etc/profile; fi\n' >> /home/oracle/.bashrc && \
    printf 'if [ -d /etc/profile.d ]; then\n  for f in /etc/profile.d/*.sh; do [ -r "$f" ] && . "$f"; done\nfi\n' \
         >> /home/oracle/.bashrc && \
    chown oracle:oinstall /home/oracle/.bashrc && \
    chmod 0644 /home/oracle/.bashrc

# Drop privileges for runtime
USER oracle

# Expose Oracle listener and EM Express (if enabled)
EXPOSE 1521 5500

# Use the default entrypoint and CMD provided by the base image