# Nexa VPN

Standalone Android VPN client project using the official Psiphon Android tunnel library and its tun2socks native packet router. The app is isolated under `psiphon-client/`; legacy project files in the repository root are not part of this app.

## Build

- Open `psiphon-client/` in Android Studio, or run `gradle assembleDebug` from this directory.
- GitHub Actions builds the debug APK on pushes to `dev` and uploads it as the `NexaVPN-debug` artifact.
- The official Psiphon Android source is pinned as a Git submodule at `psiphon-client/psiphon-upstream`; checkout with submodules enabled.
- Android NDK 27.2.12479018 is used to compile the official tun2socks native component.

## Psiphon service configuration

The public Psiphon library is only the tunnel engine. A production client also needs the client-specific configuration issued by Psiphon Inc. (ClientVersion, PropagationChannelId, SponsorId, signed remote server-list URLs and signing public key, plus related parameters). These values are intentionally not fabricated or replaced with empty values. Until valid values are provisioned and injected into the app build, the APK can be built and the VPN interface can be initialized, but it cannot establish a usable Psiphon server connection.

## Server types

Psiphon provides egress-region selection; it does not expose a guaranteed inventory of individual residential or datacenter endpoints. Those server categories must remain unavailable until a separate provider supplies verifiable endpoints and access credentials.

## Licensing

The Psiphon-derived Android tunnel/native components are GPL-3.0. See `PSIPHON-LICENSE.txt` and the upstream repository. Distribution of a derived binary requires compliance with the license, including corresponding source obligations.


CI status: debug APK compilation is validated by the repository GitHub Actions workflow; successful output is attached as a workflow artifact when the build completes.
