# e4paper P2P

A Paper 1.21.11 plugin implementing the host side of e4all's direct P2P transport.

## Client compatibility

Players connect with the **actual e4all Fabric mod** for Minecraft 1.21.11. This branch does not provide a custom client mod and does not implement the e4mc relay transport.

## Current implementation

- Uses the e4all Iroh native transport and the same game ALPN, `e4mc-dialtone`.
- Creates a direct-only Iroh endpoint (relay URLs are never configured).
- Accepts the e4all bidirectional game stream and bridges it to the existing local Paper TCP listener.
- Discovers direct LAN and global IPv6 candidates using the actual Iroh UDP listening port.
- Uses in-socket STUN to discover the public reflexive address without guessing from the Paper TCP port.
- Embeds candidate metadata and a signaling session ID in e4all-compatible `v1_` long connection codes.
- Connects to the e4all signaling Worker over WebSocket, publishes host candidates, receives guest candidates, and coordinates UDP hole-punch timing.
- Keeps signaling metadata-only; Minecraft game traffic is never sent through the signaling service.
- Publishes the endpoint ticket as a `v1_` long connection code.
- Creates a reusable `XXXX-XXXX` short invite through the e4all invite-code Worker, saved for up to 30 days.
- Rebinds the saved code to the current P2P ticket after a server restart and refreshes its active lease while the host is running.
- Stores the invite owner token in the plugin data folder so the same short code can be reused safely.
- Bundles pinned upstream e4all native binaries; Gradle verifies their SHA-256 hashes during build.

Direct candidate discovery and signaling-assisted UDP hole punching are best-effort. They improve connectivity where both networks permit direct UDP traffic, but they cannot overcome every CGNAT, symmetric-NAT, firewall, or IPv4/IPv6 mismatch. This branch remains direct-only and has no relay fallback. The new networking path still needs a live end-to-end test with e4all 3.x clients and a Paper 1.21.11 server.

## Premium authentication compatibility

For LibreLogin premium autologin / other online-mode encryption handshakes, set `network-compression-threshold=-1` in the Paper server's `server.properties`, then fully restart Paper. e4all Dialtone does not support Minecraft compression, and Minecraft enables compression after the encryption handshake, when packet contents are no longer inspectable by the bridge. The P2P bridge now passes the encrypted stream through unchanged after the client's Login Encryption Response. This setting disables Minecraft packet compression server-wide, including for non-P2P players.

Keep Paper in offline mode when using LibreLogin; do not enable Paper online-mode as a workaround.

## Build

Requires JDK 21 and Gradle 9.2.1 or newer.

    gradle build

The Paper plugin jar is produced in `build/libs/`.

## Install

1. Put the e4paper jar in the Paper server's `plugins` directory.
2. Start Paper 1.21.11.
3. Install the actual e4all Fabric 1.21.11 mod on the joining clients.
4. Use `/e4paper status` to retrieve the host's current codes, or `/e4paper code` to show the short invite. The short-code service URL can be changed with `invite-code-service-url`; set it to an empty value to disable short codes. The signaling endpoint is configured with `signaling-service-url`; set it to an empty value to disable signaling while keeping long codes. STUN servers are configured with `stun-servers`.

Commands: `/e4paper start`, `/e4paper stop`, and `/e4paper status`.
