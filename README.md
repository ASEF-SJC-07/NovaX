# NovaX

Android v2ray/Xray client (Kotlin + Jetpack Compose).

## Build on GitHub
1. Create a new GitHub repo and upload everything in this folder (keep `.github/workflows/build.yml`).
2. Open the **Actions** tab, run **Build APK** (or just push).
3. Download the `NovaX-apk` artifact. Use the `arm64-v8a` APK on most phones, or `universal`.
4. To publish a release: `git tag v1.0.0 && git push --tags`.

The workflow downloads `libv2ray.aar` (Xray core) and the Iran geoip/geosite files at build time,
and prints the AAR's public API in the log (step "Download Xray core") for debugging.

## Features
- vless / vmess / trojan / shadowsocks (+ WS, gRPC, HTTPUpgrade, XHTTP, TLS, Reality), full Xray JSON import
- Subscriptions (base64 / plain / JSON), QR scan, clipboard import, `vless://` deep links
- Cloudflare-friendly: TLS fragment, clean-IP override (keeps SNI/Host), SNI override, uTLS fingerprint
  (works with configs from BPB, Nahan, Zeus panels)
- Native Xray TUN inbound, DoH DNS, IPv6 toggle, MTU, Mux
- Routing: bypass LAN, bypass Iran (geoip/geosite), per-app proxy
- Persian + English UI, RTL
