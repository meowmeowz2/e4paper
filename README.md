# e4paper P2P + E4PaperLogin

This branch contains two independent Paper plugins:

- **e4paper** — the e4all direct P2P host.
- **E4PaperLogin** — a standalone password-authentication companion plugin.

E4PaperLogin does not depend on e4paper and can be installed by itself on any compatible offline-mode Paper 1.21.11 server. It does not hook into, change, or require P2P or relay networking.

## E4PaperLogin

### Features

- Players start registration with `/register`, then enter and confirm their password in private chat prompts.
- Returning players use `/login`, then enter their password in a private chat prompt.
- Players can change passwords with `/changepassword`, then enter the current and new passwords in private chat prompts.
- Players can lock their current session with `/logout`.
- Unauthenticated players are frozen and cannot interact, chat, use other commands, pick up or drop items, use inventories, fight, or teleport.
- Login attempts are limited per connection; repeated failures disconnect the player.
- Passwords are stored as salted PBKDF2-HMAC-SHA256 hashes, never plaintext.
- Account records are keyed by the UUID Paper supplies in offline mode.

### Existing player data

**E4PaperLogin never changes player UUIDs.** On an offline-mode server, Paper supplies the existing offline UUID for the player's exact username. The login account database uses that UUID as its key. It does not migrate, rename, copy, or overwrite world player-data files.

Keep the server in offline mode as before. Do not switch online-mode just to install this plugin. Back up your server before installing any authentication plugin, as you should before any server change.

### Commands

| Command | Purpose |
| --- | --- |
| `/register` | Start account registration; enter the password in private prompts |
| `/login` | Start login; enter the password in a private prompt |
| `/changepassword` | Change password through private prompts |
| `/logout` | Lock the current session |

Passwords are never passed as command arguments, so the password itself is not included in the slash-command text. Password chat messages are cancelled before public chat broadcast. Passwords must be at least 8 characters by default. Settings and messages are configurable in `plugins/E4PaperLogin/config.yml`.

Account hashes are stored in `plugins/E4PaperLogin/accounts.properties`. Back up this file; losing it means players must register again. Do not share it publicly.

### Install standalone

1. Download the **e4paper-login** build artifact from the GitHub Actions run for this branch.
2. Put `e4paper-login-1.0.0.jar` in the server's `plugins` folder.
3. Keep Paper in offline mode, as it already is for offline UUID compatibility.
4. Start the server. Players use `/register` once, then `/login` on later joins.

No e4paper P2P plugin, client mod, proxy, or relay is required.

## Build

Requires JDK 21 and Gradle 9.2.1 or newer.

Build the P2P plugin:
```sh
gradle build
```

Build only the standalone login plugin:
```sh
gradle :login-plugin:build
```

The standalone login JAR is produced in `login-plugin/build/libs/`. GitHub Actions publishes it separately as the `e4paper-login` artifact.
