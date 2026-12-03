# Nexa VPN

Standalone Android client project using the official Psiphon Android tunnel library (`ca.psiphon:psiphontunnel:2.0.44`). This project lives under `psiphon-client/` so it is isolated from the legacy app in the repository.

## Build

Open this directory in Android Studio and build the `app` debug variant. CI workflow will be added after the Android VPN service integration is complete.

## Important

Psiphon provides country/egress-region selection through its tunnel configuration; it does not publish a user-selectable public inventory of individual server IPs or guarantee residential/datacenter labels. Those categories remain unavailable until a separate verified provider is integrated.

The Psiphon library is GPL-3.0. Review its license and notices before distributing a derived app.
