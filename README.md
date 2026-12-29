# e4paper

A Paper 1.21.11 plugin that hosts a Minecraft server through the e4mc relay.

## Simple Voice Chat relay support

This branch adds an optional Simple Voice Chat integration:

- The Paper server runs **e4paper** and the **Simple Voice Chat Paper plugin**.
- Each player using relayed voice runs **Simple Voice Chat for Fabric 1.21.11** and the **e4paper-svc Fabric client mod for 1.21.11**.
- e4paper carries voice packets over the player's authenticated Minecraft connection. That connection is already transported through the e4paper QUIC relay, so the server does not need a publicly reachable SVC UDP port.
- Players without the e4paper-svc client mod can still join for normal Minecraft gameplay. Their voice chat uses SVC's normal UDP transport, which still needs to be reachable from those clients.

The Fabric client mod is in `fabric-client/`. The Paper plugin and client mod are built by the root Gradle build. The SVC API is a compile-time dependency for the Paper plugin and a runtime mod dependency for the client development environment; it is supplied by Simple Voice Chat at runtime.

## Build

Requires JDK 21 and Gradle 8.14.3 or newer.

    gradle build

Artifacts:
- Paper plugin: `build/libs/e4paper-*.jar`
- Fabric client mod: `fabric-client/build/libs/e4paper-svc-*.jar`

## Install

1. Put the shaded e4paper jar in the Paper server's `plugins` directory.
2. Install the Simple Voice Chat Paper plugin in the same `plugins` directory.
3. Start the server and configure e4paper as usual.
4. For each player who wants voice through the relay, install Simple Voice Chat for Fabric 1.21.11 and the e4paper-svc Fabric mod in the client's `mods` directory.
5. Restart/reconnect after installing the mods.

No separate voice bridge plugin is required.

## Voice transport notes

The integration installs a hybrid Simple Voice Chat server socket: regular clients continue using UDP, while e4paper-svc clients use the plugin-message relay path. The Fabric client replaces its SVC socket only when the server advertises the e4paper voice channel. It uses the Minecraft plugin-message channel `e4paper:voice`, with the authenticated player connection as the carrier. The server maps each incoming packet to the sending player's UUID and routes outgoing packets back to that player. Packet queues are bounded and malformed/oversized payloads are ignored.

This is an initial implementation. It still needs an end-to-end test with a live Paper server, Simple Voice Chat, and two clients connected through an actual e4mc relay. Until that test passes, treat the SVC feature as experimental.
