# Working on Tunely

[Architecture](#architecture) · [Where each part lives in the code](#where-each-part-lives-in-the-code) · [Build it yourself](#build-it-yourself)

## Architecture

<a href="architecture.svg"><img src="architecture.svg" width="100%" alt="Map of Tunely. Apps send traffic into the Android VPN, where a router splits it into four paths: a chain of nested tunnels, a connection of an app's own, the optional Keyhan VPN, or straight out for Iranian sites and the home network. Every protocol ends up as a local SOCKS5 proxy, reconnects by itself, and keeps its secrets encrypted on the phone."></a>

## Where each part lives in the code
`core/` is what every system has in common: the connections, the saved data and what keeps them running. It has no Android in it, so a version for another system can use it as it is. `app/` is the Android app on top of it, and `core/src/main/java/app/tunely/Host.kt` lists what it brings: the VPN, Xray, notifications and safe storage. `mac/` is the [Mac app](../mac/README.md) and `desktop/` the one for [Windows and Linux](../desktop/README.md), which has most of its code from there.

Paths are under `core/src/main/java/app/tunely/` or, marked *app*, under `app/src/main/java/app/tunely/`. Native code is in `app/src/main/`.

| Part | Code | What it does |
| --- | --- | --- |
| VPN engine | *app* `vpn/TunelyVpnService.kt`, `jni/hev-socks5-tunnel` | Opens the Android VPN and turns its packets into SOCKS5 connections |
| Traffic router | `vpn/DnsFront.kt`, *app* `vpn/AppRouter.kt`, `jni/tunely-flows.c` | Finds the app behind each connection and picks its path |
| Requests of apps | `vpn/Requests.kt`, `vpn/Dump.kt`, `data/Filter.kt` | Notes what the apps you check connect to, blocks what you don't want, and writes pcap files |
| DNS | `vpn/DnsResolver.kt` | Plain DNS, DoH and DoT, with a cache |
| Ad blocker | `geo/AdBlock.kt` | The lists of names for ads, and the counts |
| Blocked names | `vpn/SplitHello.kt` | Cuts the first TLS message in two for sites that a network blocks by name |
| Rules | `data/OwnRule.kt`, `geo/OwnRules.kt`, `data/SiteRules.kt`, `geo/GeoRules.kt`, `geo/GeoDat.kt` | Decides where your own lists of sites and IP ranges, and a country's or service's sites go; reads and updates the lists |
| Data usage | `data/Usage.kt`, *app* `vpn/AppMeter.kt`, `vpn/PhoneUsage.kt`, `jni/tunely-meter.c` | What each app uses now and used on each day. The VPN engine counts, and Android's own counts add what goes around the VPN; nothing polls while no screen shows it |
| Use of the proxy | `vpn/ProxyUse.kt`, `ui/ProxyTraffic.kt` in `app/shared` | Who uses the proxy, how much and for what, and what passes through each reverse tunnel and port. Counted where it passes; read each second only while a screen shows it |
| Internet speed | *app* `service/SpeedMeter.kt` | The phone's speed and today's use, from the system's own counts, in the notification. Looks only while the screen is on |
| Another app's VPN | *app* `vpn/OtherVpn.kt`, `ui/OtherVpnUi.kt` | Notices it, narrows down whose it can be, and takes its place. Android tells when a VPN comes or goes, and it only listens while **Home** is on the screen |
| Keeping connections up | `service/TunnelRunner.kt`, *app* `service/TunnelService.kt` | Runs the chain, watches each connection and reconnects it |
| Ports and sharing | `service/PortTunnels.kt`, `vpn/SharedProxy.kt` | Keeps reverse tunnels and ports up beside the VPN, and opens its proxy to the local network |
| Protocols | `service/Link.kt`, `ssh/`, `xray/`, *app* `keyhan/` | One `Link` for each kind of connection |
| VPN protocols | `openvpn/`, `wireguard/`, `anyconnect/`, `fortinet/`, `ikev2/`, `l2tp/`, `sstp/`, with `ipsec/` and `ppp/` | Written in Kotlin. Each one is a `PacketClient` that signs in and carries IP packets |
| Packets to SOCKS5 | `tunnel/PacketLink.kt`, `tunnel/Transport.kt`, `jni/netstack` | Gives those protocols a local proxy, and takes them to their server directly or through the connection below |
| Storage | `data/Store.kt`, *app* `data/SecretBox.kt` | Saves settings and connections, encrypted |
| Screens | *app* `ui/` | Jetpack Compose, Material 3 |

## Build it yourself

This builds the Android app. For the others, see [the Mac app](../mac/README.md) and [Windows and Linux](../desktop/README.md). You need JDK 17, the Android SDK and the NDK.

```
git clone --recursive https://github.com/nos486/tunely.git
cd tunely
./gradlew assembleDebug
```

The first build downloads Xray-core for Android into `app/libs/` and checks its SHA-256. The version is pinned in `app/build.gradle.kts`.

### Release a version

Merging into `main` builds nothing. A release is made by hand, when enough has changed, and has the apps for Android, Windows, macOS and Linux under one number.

1. In [`CHANGELOG.md`](../CHANGELOG.md), rename `## Next` to the version, like `## 0.41.0`, and get that into `main`. This is the text of the release, and without it nothing is built.
2. Open **Actions → Android CI → Run workflow**, type the version and run it. The tag is created for you. To push a tag does the same: `git tag v0.41.0 && git push origin v0.41.0`.

- Each system is built and tested, with the VPN tried for real on Windows, Linux and the Mac, and published as soon as it is good. Android comes first and makes the release; the others add their files to it. Until then, the release says which are still to come.
- To release for Android only, choose **android** under the version. The others stay on their last version. To add them later, run the same version again with **all**.
- A system that fails or still waits keeps its last version behind the fixed links, so the README and the updates in the app never lead to a file that isn't there. To run the version again adds only what is missing.
- If GitHub has no Mac free, that part is queued again by itself for about two hours, and the others don't wait for it. After that, open the run and choose **Re-run failed jobs**.
- The same files go to the **debug** release, whose links never change, each system on its own. The README links there, and the apps look there for updates, so it must stay.
- Only the last 5 versions stay on the releases page. Each release deletes the older ones, with `.github/scripts/clean-releases.sh`. Their tags stay.
- Tags must look like `vMAJOR.MINOR.PATCH`; the apps treat a higher number as newer.

To try a branch without releasing it, run the same workflow on it with the version left empty. The APK is on the run's page for 7 days, under **Artifacts**, and installs over the latest version. The workflows **Mac app** and **Windows and Linux apps** can be run on a branch too, with all of their tests.

Pull requests only get quick checks, of the parts that they touch: the apps are compiled and their tests run on Linux. What needs a real system, like the VPN, is tested when a release is built.

### Signing
Builds are signed with the fixed debug key in `app/debug.keystore`, so a newer build installs over an older one and keeps your servers. To use your own key, put it base64-encoded in the `DEBUG_KEYSTORE_BASE64` repository secret.

### Keyhan's libraries

Keyhan's libraries belong to Payam Pardaz. They are in `app/keyhan/`, for use in Tunely only, with the reader for its licence files. Without that folder everything else builds as usual and the Keyhan section is hidden:

```
app/keyhan/jniLibs/arm64-v8a/      libcore-api.so, libsaba.so
app/keyhan/jniLibs/armeabi-v7a/    libcore-api.so, libsaba.so
app/keyhan/java/                   app/tunely/keyhan/UsfReader.kt
```

Keyhan's library makes the connection and expects to own the phone's VPN interface, which Tunely already uses. It gets a socket instead, and `jni/netstack` turns the IP packets on the other end into a SOCKS5 proxy like those of the other connections.

> [!WARNING]
> Never add a licence file (`.usf`) to this repository.
