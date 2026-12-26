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

as_postgres() { runuser -u postgres -- psql -v ON_ERROR_STOP=1 -qAt "$@"; }
as_focusorb() { runuser -u focusorb -- "$@"; }
query() { as_focusorb psql -X -v ON_ERROR_STOP=1 -qAt -d focusorb "$@"; }
database_exists() {
    database=$(as_postgres -c "SELECT 1 FROM pg_database WHERE datname = 'focusorb'")
}
require_empty() {
    tables=$(as_postgres -d focusorb -c "SELECT 1 FROM pg_catalog.pg_tables WHERE schemaname = 'public' LIMIT 1")
    if [ -n "$tables" ]; then
        echo "The database already has data. Cannot load $dump." >&2
        exit 1
    fi
}

# Check an existing installation before changing packages, files or credentials.
if [ -n "$dump" ] && [ -e /usr/lib/postgresql/17/bin/postgres ]; then
    database_exists
    if [ -n "$database" ]; then require_empty; fi
fi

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
work=$(mktemp -d)
chmod 711 "$work"
restart_old=false
part=
cleanup() {
    if $restart_old; then systemctl start focusorb || echo "Could not restart focusorb." >&2; fi
    rm -rf "$work"
    if [ -n "$part" ]; then rm -f "$part"; fi
}
trap cleanup EXIT
if [ ! -f /etc/focusorb/focusorb.env ]; then
    password=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
    role=$(as_postgres -c "SELECT 1 FROM pg_roles WHERE rolname = 'focusorb'")
    [ -n "$role" ] || as_postgres -c "CREATE ROLE focusorb LOGIN"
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
database_exists
[ -n "$database" ] || as_postgres -c "CREATE DATABASE focusorb OWNER focusorb"

if [ -n "$dump" ]; then
    require_empty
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

step "4/6 Installing the server"
# A new version may change the database when it starts, so keep a copy from just before.
archive=$(query -c "SELECT 1 FROM pg_tables WHERE tablename = 'upload_batch'")
if [ -n "$archive" ] && ! cmp -s "$here/focusorb.jar" /opt/focusorb/focusorb.jar; then
    if [ ! -f /etc/focusorb-backup-recipients ] && ls /var/backups/focusorb/*.age > /dev/null 2>&1; then
        echo "Backups here are encrypted, but /etc/focusorb-backup-recipients is missing. Put it back first." >&2
        exit 1
    fi
    # A fresh restore has no service yet. Stop accepting uploads before an update snapshot.
    if [ -f /opt/focusorb/focusorb.jar ]; then
        systemctl stop focusorb
        restart_old=true
    fi
    dir=/var/backups/focusorb
    before="$dir/before-update-$(date -u +%F-%H%M%S-%N).dump"
    source="$work/before.dump"
    (umask 077; as_focusorb pg_dump -Fc -d focusorb > "$source")
    pg_restore -f /dev/null "$source"
    if [ -f /etc/focusorb-backup-recipients ]; then
        age -e -R /etc/focusorb-backup-recipients -o "$source.age" "$source"
        source=$source.age
        before=$before.age
    fi
    # Link a complete file into place without replacing even a coincident name.
    part=$(mktemp "$dir/before-update-XXXXXXXX.part")
    install -m 640 -o focusorb "$source" "$part"
    ln "$part" "$before"
    rm "$part"
    part=
    find "$dir" -maxdepth 1 -type f \( -name 'before-update*.dump' -o -name 'before-update*.dump.age' \) \
        -printf '%T@ %p\n' | sort -nr | tail -n +6 | cut -d' ' -f2- | xargs -r rm --
fi
install -m 755 "$here/focusorb-backup" "$here/focusorb-register-device" "$here/focusorb-devices" "$here/focusorb-revoke-device" /usr/local/bin/
install -m 644 "$here/focusorb.service" "$here/focusorb-backup.service" "$here/focusorb-backup.timer" /etc/systemd/system/
systemctl daemon-reload
# The server itself comes last: if anything above fails, the old one is still in place and starts again.
install -m 644 "$here/focusorb.jar" /opt/focusorb/focusorb.jar.new
mv /opt/focusorb/focusorb.jar.new /opt/focusorb/focusorb.jar
restart_old=false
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
