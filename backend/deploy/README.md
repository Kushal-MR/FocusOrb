# Running FocusOrb on the home server

For Linux Mint 22 / Ubuntu 24.04, without Docker. Postgres and the server run as normal systemd services and give way to anything else that needs the CPU or disk. Together they use roughly 350 MB of memory while the computer is on.

## Install or update
On the development computer, build the server and copy everything across (`hp` is an SSH alias):

```
cd backend
./gradlew bootJar
ssh hp mkdir -p focusorb-setup
scp deploy/* hp:focusorb-setup/
scp build/libs/backend-0.0.1-SNAPSHOT.jar hp:focusorb-setup/focusorb.jar
ssh -t hp "cd focusorb-setup && sudo bash install.sh"
```

Running it again updates the server and keeps the data. To load an existing backup into an empty database, add the file: `sudo bash install.sh history.dump`.

## Reach it over Tailscale
`sudo tailscale serve --bg 8090` gives the server an `https://` address that only your own Tailscale devices can open. The setting survives a restart.

## Connect a device
`sudo focusorb-register-device phone` prints a token once. Use a separate name and token for each phone or browser.

## Backups
While the computer is on, it saves a backup to `/var/backups/focusorb` within about 30 minutes of any new upload, keeping the newest 14 days that had one. Those files are on the same disk as the database, so copy them to another computer now and then:

```
scp "hp:/var/backups/focusorb/*.dump" <folder>
```

## Look after it
| Task | Command |
|---|---|
| Is it running? | `systemctl status focusorb` |
| Recent log | `journalctl -u focusorb -n 50` |
| Stop or start | `sudo systemctl stop focusorb` / `start` |
