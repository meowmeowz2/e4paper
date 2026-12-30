# e4paper P2P

A Paper 1.21.11 plugin implementing the host side of e4all's direct P2P transport.

## Client compatibility

Players connect with the **actual e4all Fabric mod** for Minecraft 1.21.11. This branch does not provide a custom client mod and does not implement the e4mc relay transport.

## Current implementation

- Uses the e4all Iroh native transport and the same game ALPN, `e4mc-dialtone`.
- Creates a direct-only Iroh endpoint (relay URLs are never configured).
- Accepts the e4all bidirectional game stream and bridges it to the existing local Paper TCP listener.
- Publishes the endpoint ticket as a `v1_` long connection code.
- Bundles pinned upstream e4all native binaries; Gradle verifies their SHA-256 hashes during build.

The current P2P implementation is an initial interoperability layer. It still needs a live end-to-end test with e4all 3.x clients and a Paper 1.21.11 server. Short invite-code publishing, STUN candidate discovery, and the e4all P2P voice transport are not implemented yet.

## Build

Requires JDK 21 and Gradle 9.2.1 or newer.

    gradle build

The Paper plugin jar is produced in `build/libs/`.

## Install

1. Put the e4paper jar in the Paper server's `plugins` directory.
2. Start Paper 1.21.11.
3. Install the actual e4all Fabric 1.21.11 mod on the joining clients.
4. Use `/e4paper status` to retrieve the host's current long connection code.

Commands: `/e4paper start`, `/e4paper stop`, and `/e4paper status`.
