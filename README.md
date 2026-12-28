# e4paper

**e4all 2.6.1-beta, ported to Paper 1.21.11.**

A dedicated-server plugin based on the relay-hosting portion of e4all. It connects Paper to the e4mc relay and forwards incoming relay streams to the server's local TCP listener.

## Deliberate scope

- **Relay-only.** No Iroh, Dialtone, direct peer-to-peer connections, or P2P voice transport.
- Paper 1.21.11 / Java 21.
- Normal Minecraft TCP gameplay through a QUIC stream bridge; players do not need a client mod for ordinary gameplay.

## Current implementation status

- [x] Gradle/Paper plugin scaffold.
- [x] /e4paper start, /e4paper stop, and /e4paper status.
- [x] e4mc broker lookup and QUIC relay connection/control protocol.
- [x] Incoming relay stream to local Paper TCP bridge.
- [x] Public domain assignment notification.
- [x] Async Mojang UUID lookup/cache utility.
- [ ] Full offline-mode login integration and UUID substitution.
- [ ] Reconnect/retry handling and robust tunnel lifecycle management.
- [ ] End-to-end integration testing against a live e4mc relay.

This is an in-progress port, not a release-ready plugin. The UUID lookup utility is not yet connected to Paper's login pipeline. Bukkit events do not let a plugin toggle online-mode at runtime or replace the login GameProfile UUID. Offline mode must currently be configured in server.properties before startup; Paper-specific login integration is still needed for UUID Fixer parity.

## Build

Requires JDK 21 and Gradle 8.14+.

    gradle build

The shaded plugin jar is written to build/libs/.

## Install

1. Build the plugin.
2. Put the shaded jar in the Paper server's plugins directory.
3. Start the server once to generate plugins/e4paper/config.yml.
4. Configure the relay and local server address if needed.
5. Use /e4paper status to inspect the tunnel.

Hosting can be disabled with host-enabled: false, and automatic startup can be disabled with auto-start: false.

## Upstream

Based on e4all 2.6.1-beta at commit 5ad565dfb3c78abbefae828ee6acca21b92755b7.

The upstream e4all project is MIT-licensed. e4paper's port-specific code is also released under the MIT License.
