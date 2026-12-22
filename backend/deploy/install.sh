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
command -v age > /dev/null || apt-get update -q
# age encrypts the backups once you add a public key (README.md, "Encrypt the backups").
apt-get install -yq postgresql-17 openjdk-25-jre-headless curl age
systemctl enable --now postgresql

step "2/6 Creating the focusorb user and folders"
id focusorb > /dev/null 2>&1 || useradd --system --home-dir /nonexistent --shell /usr/sbin/nologin focusorb
install -d -m 755 /opt/focusorb
install -d -m 700 /etc/focusorb
# Your own account can read the backups, so they can be copied to another computer.
install -d -m 2750 -o focusorb -g "$(id -gn "${SUDO_USER:-root}")" /var/backups/focusorb

step "3/6 Creating the database"
# Only for creating the user and the database. Everything that touches FocusOrb's own tables runs
# as focusorb, so nothing hidden in those tables could ever run with the administrator's rights.
as_postgres() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qAt "$@"; }
as_focusorb() { runuser -u focusorb -- "$@"; }
query() { as_focusorb psql -X -v ON_ERROR_STOP=1 -qAt -d focusorb "$@"; }
work=$(mktemp -d)
chmod 711 "$work"
trap 'rm -rf "$work"' EXIT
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
    if [ -n "$(query -c "SELECT 1 FROM pg_tables WHERE schemaname = 'public' LIMIT 1")" ]; then
        echo "The database already has data, so $dump was NOT loaded."
    else
        echo "Loading your history. On a hard drive this can take a few minutes."
        # All or nothing: a failed load leaves the database empty, ready for another try.
        # The copied tokens belonged to the other server, so the same transaction revokes them.
        # An interruption can then never leave them working here.
        # The whole file is unpacked first: piped straight in, half of a damaged dump would be saved.
        (umask 077; pg_restore --no-owner --no-privileges -f "$work/history.sql" "$dump")
        chown focusorb "$work/history.sql"
        as_focusorb psql -X -q -o /dev/null -v ON_ERROR_STOP=1 --single-transaction -d focusorb \
            -f "$work/history.sql" -c "UPDATE public.device SET revoked_at = now() WHERE revoked_at IS NULL"
        query -c "ANALYZE" 2> /dev/null
    fi
fi

step "4/6 Installing the server"
# A new version may change the database when it starts, so keep a copy from just before.
# Each step must succeed before the previous copy is replaced.
# Running the same version again keeps that copy: after a failed update it is the one you need.
if ! cmp -s "$here/focusorb.jar" /opt/focusorb/focusorb.jar &&
        [ -n "$(query -c "SELECT 1 FROM pg_tables WHERE tablename = 'upload_batch'")" ]; then
    if [ ! -f /etc/focusorb-backup-recipients ] && ls /var/backups/focusorb/*.age > /dev/null 2>&1; then
        echo "Backups here are encrypted, but /etc/focusorb-backup-recipients is missing. Put it back first." >&2
        exit 1
    fi
    before=/var/backups/focusorb/before-update.dump
    (umask 077; as_focusorb pg_dump -Fc -d focusorb > "$work/before.dump")
    pg_restore --list "$work/before.dump" > /dev/null
    if [ -f /etc/focusorb-backup-recipients ]; then
        age -e -R /etc/focusorb-backup-recipients -o "$work/before.dump.age" "$work/before.dump"
        before=$before.age
    fi
    install -m 640 -o focusorb "$work/$(basename "$before" | sed s/-update//)" "$before.part"
    mv "$before.part" "$before"
fi
install -m 644 "$here/focusorb.jar" /opt/focusorb/focusorb.jar.new
mv /opt/focusorb/focusorb.jar.new /opt/focusorb/focusorb.jar
install -m 755 "$here/focusorb-backup" "$here/focusorb-register-device" "$here/focusorb-devices" "$here/focusorb-revoke-device" /usr/local/bin/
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
query -F ' ' -c "SELECT count(*), 'heart-rate records' FROM hc_heart_rate_record UNION ALL SELECT count(*), 'sleep sessions' FROM hc_sleep_session"
