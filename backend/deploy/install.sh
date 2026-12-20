#!/bin/bash
# Installs or updates FocusOrb on Linux Mint 22 / Ubuntu 24.04, without Docker.
#
#   sudo ./install.sh                  install, or update to the focusorb.jar beside this script
#   sudo ./install.sh history.dump     the same, and load this history into an empty database
#
# Safe to run again: it keeps the database, the password and the registered devices.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
dump=${1:-}
[ "$(id -u)" = 0 ] || { echo "Run this with sudo." >&2; exit 1; }
[ -f "$here/focusorb.jar" ] || { echo "focusorb.jar must be next to this script." >&2; exit 1; }
[ -z "$dump" ] || dump=$(realpath -e "$dump")
cd /
step() { echo; echo "==> $*"; }

step "1/6 Installing Postgres 17 and Java 25"
export DEBIAN_FRONTEND=noninteractive
if [ ! -e /usr/lib/postgresql/17/bin/postgres ]; then
    # Mint offers Postgres 16, and a backup made by 17 may not load into an older version.
    # This adds the Postgres project's own package source, signed with its key.
    apt-get update -q
    apt-get install -yq postgresql-common ca-certificates
    echo "deb [signed-by=/usr/share/postgresql-common/pgdg/apt.postgresql.org.asc] https://apt.postgresql.org/pub/repos/apt noble-pgdg main" \
        > /etc/apt/sources.list.d/pgdg.list
    apt-get update -q
fi
apt-get install -yq postgresql-17 openjdk-25-jre-headless curl
systemctl enable --now postgresql

step "2/6 Creating the focusorb user and folders"
id focusorb > /dev/null 2>&1 || useradd --system --home-dir /nonexistent --shell /usr/sbin/nologin focusorb
install -d -m 755 /opt/focusorb
install -d -m 700 /etc/focusorb
# Your own account can read the backups, so they can be copied to another computer.
install -d -m 2750 -o focusorb -g "$(id -gn "${SUDO_USER:-root}")" /var/backups/focusorb

step "3/6 Creating the database"
as_postgres() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qAt "$@"; }
if [ ! -f /etc/focusorb/focusorb.env ]; then
    password=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
    [ -n "$(as_postgres -c "SELECT 1 FROM pg_roles WHERE rolname = 'focusorb'")" ] || as_postgres -c "CREATE ROLE focusorb LOGIN"
    # Passed through stdin, because other users can see a program's arguments.
    echo "ALTER ROLE focusorb PASSWORD '$password';" | as_postgres
    (umask 077; cat > /etc/focusorb/focusorb.env << ENV
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/focusorb
SPRING_DATASOURCE_USERNAME=focusorb
SPRING_DATASOURCE_PASSWORD=$password
# Only this computer can connect directly. Tailscale adds HTTPS and passes requests on.
SERVER_ADDRESS=127.0.0.1
SERVER_PORT=8090
ENV
    )
fi
[ -n "$(as_postgres -c "SELECT 1 FROM pg_database WHERE datname = 'focusorb'")" ] || as_postgres -c "CREATE DATABASE focusorb OWNER focusorb"

if [ -n "$dump" ]; then
    if [ -n "$(as_postgres -d focusorb -c "SELECT 1 FROM pg_tables WHERE schemaname = 'public' LIMIT 1")" ]; then
        echo "The database already has data, so $dump was NOT loaded."
    else
        echo "Loading your history. On a hard drive this can take a few minutes."
        # All or nothing: a failed load leaves the database empty, ready for another try.
        runuser -u focusorb -- pg_restore --single-transaction --no-owner --no-privileges -d focusorb < "$dump"
        # The copied tokens belonged to the test server. Register new ones for this server.
        as_postgres -d focusorb -c "UPDATE device SET revoked_at = now() WHERE revoked_at IS NULL"
        as_postgres -d focusorb -c "ANALYZE"
    fi
fi

step "4/6 Installing the server"
install -m 644 "$here/focusorb.jar" /opt/focusorb/focusorb.jar.new
mv /opt/focusorb/focusorb.jar.new /opt/focusorb/focusorb.jar
install -m 755 "$here/focusorb-backup" "$here/focusorb-register-device" /usr/local/bin/
install -m 644 "$here/focusorb.service" "$here/focusorb-backup.service" "$here/focusorb-backup.timer" /etc/systemd/system/
systemctl daemon-reload
systemctl enable -q focusorb focusorb-backup.timer
systemctl restart focusorb focusorb-backup.timer

step "5/6 Waiting for the server to answer"
for _ in $(seq 90); do
    if curl -fs http://127.0.0.1:8090/actuator/health > /dev/null; then up=1; break; fi
    sleep 2
done
[ -n "${up:-}" ] || { echo "It did not start. See: journalctl -u focusorb -n 50" >&2; exit 1; }

step "6/6 Backing up"
systemctl start focusorb-backup
ls -lh /var/backups/focusorb

echo
echo "FocusOrb is running. In the database:"
as_postgres -d focusorb -F ' ' -c "SELECT count(*), 'heart-rate records' FROM hc_heart_rate_record UNION ALL SELECT count(*), 'sleep sessions' FROM hc_sleep_session"
