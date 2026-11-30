# NovaX

Android v2ray/Xray client (Kotlin + Jetpack Compose).

## Build on GitHub
1. Create a new GitHub repo and upload everything in this folder (keep `.github/workflows/build.yml`).
2. Open the **Actions** tab, run **Build APK** (or just push).
3. Download the `NovaX-apk` artifact. Use the `arm64-v8a` APK on most phones, or `universal`.
4. To publish a release: `git tag v1.0.0 && git push --tags`.

The workflow downloads `libv2ray.aar` (Xray core) and the Iran geoip/geosite files at build time,
and prints the AAR's public API in the log (step "Download Xray core") for debugging.

## Cloudflare Worker TCP proxy (experimental)

The `worker/index.js` file implements an authenticated VLESS-over-WebSocket TCP proxy.
It can provide a personal TCP proxy on a Cloudflare Workers account; it is **not a full VPN**:
UDP/QUIC forwarding is not implemented, so apps that require UDP may not work. Cloudflare plan
limits, acceptable-use terms, and regional availability apply. The Worker is not deployed
automatically by this repository, and this repository has no access to your Cloudflare account.

### Deploy your own Worker

1. Create a Cloudflare Worker and deploy `worker/index.js`, or deploy with Wrangler using
   `wrangler.toml`.
2. In Worker **Settings → Variables and Secrets**, add these as secrets:
   - `VLESS_UUID`: a newly generated UUID v4.
   - `CONFIG_KEY`: a separate long random secret.
3. Deploy the Worker and keep both secrets private.
4. Request `https://YOUR-WORKER-DOMAIN/config` with the HTTP header
   `Authorization: Bearer YOUR_CONFIG_KEY`. The response is a VLESS link; import it into NovaX.
5. Do not share the VLESS link or either secret. Rotate them if the link is exposed.

The protected config endpoint does not reveal the client credential to unauthenticated visitors.

### Important limitations

- Workers use outbound TCP sockets behind the WebSocket endpoint; this is not a general inbound TCP
  listener or a Cloudflare-hosted VPN server.
- Only TCP is implemented. UDP/QUIC and full-device VPN parity are not provided by this Worker.
- Free usage is subject to Cloudflare's current quotas and policies. Unlimited bandwidth, uptime,
  or access is not promised.

## Features
- vless / vmess / trojan / shadowsocks (+ WS, gRPC, HTTPUpgrade, XHTTP, TLS, Reality), full Xray JSON import
- Subscriptions (base64 / plain / JSON), QR scan, clipboard import, `vless://` deep links
- Cloudflare-friendly: TLS fragment, clean-IP override (keeps SNI/Host), SNI override, uTLS fingerprint
  (works with configs from BPB, Nahan, Zeus panels)
- Native Xray TUN inbound, DoH DNS, IPv6 toggle, MTU, Mux
- Routing: bypass LAN, bypass Iran (geoip/geosite), per-app proxy
- Persian + English UI, RTL
