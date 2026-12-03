# Third-party components

NovaX's own code is MIT-licensed (see `LICENSE`). The Android and Windows packages built by
`.github/workflows/build.yml` also contain the components below. They are downloaded unmodified
from their upstream releases during the build and keep their own licenses. Please check each
upstream repository for the authoritative license text.

| Component | Used for | Upstream | License (as published upstream) |
|---|---|---|---|
| Mihomo (Clash.Meta core) v1.19.34 | Runs Clash/Mihomo YAML profiles that cannot be converted to Xray nodes (Android: executable `libmihomo.so`; Windows: `mihomo.exe`) | https://github.com/MetaCubeX/mihomo (tag `v1.19.34`) | GPL-3.0 |
| sing-box | Runs sing-box JSON profiles (Android: executable `libsingbox.so`; Windows: `sing-box.exe`; newest stable release at build time) | https://github.com/SagerNet/sing-box | GPL-3.0 with additional terms (see upstream) |
| Xray-core | Connection core (Windows: `xray.exe`) | https://github.com/XTLS/Xray-core | MPL-2.0 |
| AndroidLibXrayLite (`libv2ray.aar`) v26.12.2 | Xray core for Android | https://github.com/2dust/AndroidLibXrayLite | see upstream |
| Iran-v2ray-rules (`geoip.dat`, `geosite.dat`) | Routing data, downloaded at build time | https://github.com/Chocolate4U/Iran-v2ray-rules | see upstream |
| snakeyaml | YAML parsing | https://bitbucket.org/snakeyaml/snakeyaml | Apache-2.0 |
| zxing-android-embedded | QR scanning | https://github.com/journeyapps/zxing-android-embedded | Apache-2.0 |
| AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines | App framework | https://developer.android.com / https://kotlinlang.org | Apache-2.0 |

## Mihomo and sing-box (GPL) source

The Mihomo and sing-box binaries are the unmodified official release builds. Their complete corresponding
source code is available from the upstream release tags linked above (the CI log prints the exact
sing-box version used). NovaX runs each of them as a
separate program (a child process) and communicates with it over a local network port.
Licensing questions about combining GPL and non-GPL code are for you to confirm with your own
counsel if you redistribute modified builds.
