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

Running it again updates the server and keeps the data. To load an existing backup into an empty database, add the file: `sudo bash install.sh history.dump`. If the database already contains tables, installation stops.

## Reach it over Tailscale
`sudo tailscale serve --bg 8090` gives the server an `https://` address that only your own Tailscale devices can open. The setting survives a restart.

## Connect a device
Each command prints a token once. Use a separate name for each phone or browser.

```
sudo focusorb-register-device phone upload
sudo focusorb-register-device browser read
```

The phone's token can only upload and the browser's can only read, so a leaked one does less harm. Running the command again with the same name replaces that token.

If a device is lost, `sudo focusorb-revoke-device phone` stops its token at once. `sudo focusorb-devices` lists them all.

## Backups
While the computer is on, it saves a backup to `/var/backups/focusorb` within about 30 minutes of any new upload, keeping the newest 14 days that had one. Those files are on the same disk as the database, so copy them to another computer now and then:

```
scp "hp:/var/backups/focusorb/focusorb-*.dump" <folder>
```

For encrypted backups use `focusorb-*.dump.age` in the command above.

Before installing a different JAR, the installer stops the server and saves `before-update-<date-time>.dump` (or `.dump.age`). It keeps the newest five. Running the same version again makes no new copy.

## Encrypt the backups
Backups hold your sleep and heart-rate history. Encrypted, they are safe to keep on another computer or in a cloud drive.

1. On your own computer, not the server, install [age](https://github.com/FiloSottile/age) and run `age-keygen -pq=false -o focusorb-backup-key.txt`. (`-pq=false` makes the classic key type. Newer versions of age make a type that the server's version can't use.) Keep that file in your password manager. **Without it, the encrypted backups cannot be opened by anyone.**
2. It prints a public key starting with `age1`. On the server, put that line in `/etc/focusorb-backup-recipients`.
3. Run `sudo systemctl start focusorb-backup`, copy the new `.dump.age` file to your computer, and check that it opens: `age -d -i focusorb-backup-key.txt -o history.dump <file>.dump.age`.
4. Only then delete the older, readable `.dump` files.

If the public key file goes missing, scheduled backups refuse to write a readable copy while an encrypted daily file remains or `.last-backup` names one. The installer checks for encrypted files in the backup folder.

To restore on a new server, decrypt the newest file as in step 3 and run `sudo bash install.sh history.dump`. All old tokens stop working there, so register new ones.

## Look after it
| Task | Command |
|---|---|
| Is it running? | `systemctl status focusorb` |
| Recent log | `journalctl -u focusorb -n 50` |
| Security updates | `sudo apt update && sudo apt upgrade` (Postgres, Java and Tailscale) |
| Did the last backup work? | `systemctl status focusorb-backup` |
| Stop or start | `sudo systemctl stop focusorb` / `start` |
