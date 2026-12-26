# Security

Reviewed 2026-12-21 and 22 by Claude, Codex and Gemini, with every finding checked against the code. No system is uncrackable. The aim is that each realistic attack is blocked, and that one mistake does not expose everything.

## What is protected, and from whom
The archive holds sleep times, heart rate, focus sessions and which apps distracted you. Losing it matters as much as leaking it.

| Who | What stops them |
|---|---|
| Someone on the internet | The server has no public address. It listens only on the laptop itself, and Tailscale passes on requests from your own devices |
| Another device on your Tailscale network | Every `/api` request needs a 256-bit token. Only its hash is stored |
| Someone with a leaked token | A phone token can only upload and a browser token can only read. `focusorb-revoke-device` stops it at once |
| A hostile request | Size, item, token-count and time limits, one upload at a time, and no form or file parsing |
| A hostile web page | Strict Content-Security-Policy, no framing, no caching. The browser forgets the token when the tab closes unless you choose otherwise |
| Another app on the phone | The token is encrypted with a Keystore key, nothing private is exported, and backups of the phone exclude it |
| Someone holding your unlocked phone | Changing the server address asks for the screen lock. The address is always visible under Sync |
| Someone who takes a backup file | Encryption with `age`, **once you turn it on** |
| A bug in the server | systemd limits it to its own files, with no privileges and no view of other programs |
| Tampered build tools | GitHub Actions pinned to commits, the backend's Gradle download checked by hash, read-only CI permissions |

## Found and fixed in this review
| Problem | Fix |
|---|---|
| A record deleted and written again by OnePlus Health was refused forever. All 598 sleep sessions and 236,359 heart-rate records in the test copy use reusable IDs | A deletion now blocks only versions up to its own time |
| One 2 MB upload could use up the server's memory | JSON token limit, one upload at a time, clean restart if memory ever runs out |
| One small upload with thousands of invalid values could block all uploads for minutes | Refused before validation |
| Requests **without** a token could make the server read a body of any size | Form and file parsing turned off |
| Any token could both read and write | Scopes |
| Replacing a token could leave an uploaded batch stuck on the phone | Registering a name again keeps the same device |
| An interrupted restore could keep half the history, or old tokens | The dump is unpacked first, then loaded in one transaction that also revokes tokens |
| A backup could miss an upload that finished while it ran | It compares upload counts taken before the dump |
| The revoke tool ran as the database administrator | It runs as `focusorb` |
| A wrong clock could block later corrections | Times more than a day ahead are refused |
| A damaged watch message ended the running session; a wrong watch clock could extend it | Unreadable, late and impossible messages are ignored, and the length is capped |
| Release builds logged which app was open | Debug logging is removed from release builds |
| Known flaws in older libraries | Spring Boot 4.2.1, Jackson 3.1.10, Logback 1.6.10, Gradle 9.9.4 |

## Known and accepted for now
| Risk | Why it waits |
|---|---|
| Apps are signed with this PC's debug key | Needs a key rotation, not a new key. See the roadmap: a plain new key would erase the watch's stars |
| The server owns its own tables, so a server bug could change the schema | Separate database roles need testing on the real laptop |
| While FocusOrb is stopped, another program on the laptop could take port 8090 and receive the phone's token | Needs malware already running there. The fix is a port below 1024, together with `tailscale serve` |
| Pressing Retry on an old parked batch can hide a record that was rewritten since | Rare, the data stays in the database, and the next rewrite shows it again |
| An upload authenticated before revocation can still finish | The next request is blocked. A second check would need to run inside the write transaction |
| Reusing one Health Connect ID across record types can block a later deletion | This needs an inconsistent upload. Deletes already reject the wrong type |
| One rejected item parks the whole batch with it | Nothing is lost and Sync shows it. Splitting the batch is planned |
| A holder of the upload token can add false data | Data cannot be proven true. Revoke the token and restore a backup |
| If the laptop's clock is more than a day behind, uploads are parked | Visible under Sync, and Retry sends them again |
| The development database has a default password | It listens only on the PC. Delete its copy of your history once the laptop has proven itself |

## Your checklist
1. On the laptop: `sudo apt update && sudo apt upgrade`, then install this version.
2. Run `sudo focusorb-devices` to see the names in use. Register the phone again **under its current name** with `upload`, which replaces its old token at once, and enter the new token on the phone. Register `browser read`. Then revoke only old names you no longer use.
3. Turn on backup encryption and copy one backup off the laptop (`backend/deploy/README.md`).
4. Back up `C:\Users\<you>\.android\debug.keystore`. Without it, neither app can ever be updated in place.
5. Run `tailscale funnel status` and check that nothing is shared publicly.
6. In the Tailscale admin page, remove devices you no longer use.
