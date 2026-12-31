# e4paperclient

A standalone Fabric client module for connecting to e4paper servers.

## Compatibility contract

The client deliberately uses the same public backend endpoints as e4all:

- Invite codes: `https://e4all-invite-code-worker.e4all.workers.dev`
- P2P signaling: `https://e4all-signaling-v2.e4all.workers.dev`
- Game ALPN: `e4mc-dialtone`

The invite resolver and signaling HTTP request formats mirror the active e4all client implementation. No separate signaling worker or invite service is deployed.

## Build

From the repository root:

```sh
./gradlew :client-fabric:build
```

Requires Java 21.

## Current implementation status

Implemented:
- Fabric 1.21.11 client module and metadata.
- Shared e4all service endpoint constants.
- e4all long-code and short-code parsing.
- Short invite resolution using the shared invite worker.
- Signaling candidate publication, ready signaling, and candidate snapshot retrieval.
- Pinned Iroh native staging with SHA-256 verification using the same native lock as e4paper.

Not yet implemented:
- Minecraft Netty channel bridge and actual multiplayer join flow.
- Guest-side signaling WebSocket lifecycle and hole-punch orchestration.
- Saved server UI and Simple Voice Chat client transport.

The module is intentionally not advertised as join-ready until those pieces are implemented and tested.
