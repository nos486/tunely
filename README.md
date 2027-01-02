<div align="center">

<img src="docs/logo.svg" width="96" alt="">

# Tunely

**A firewall for Android, Windows, macOS and Linux, with VPN, DNS and an ad blocker built in.**<br>
Decide which apps go online, which way they go, and see every request they make.

[![Latest release](https://img.shields.io/github/v/release/nos486/tunely?label=release&color=0E7490)](https://github.com/nos486/tunely/releases/latest)
![Android, Windows, macOS and Linux](https://img.shields.io/badge/for-Android%20%7C%20Windows%20%7C%20macOS%20%7C%20Linux-0E7490)

[Download](#download) · [Screenshots](#screenshots) · [Features](#features) · [Get started](#get-started) · [Guide](docs/guide.md) · [Changelog](CHANGELOG.md)

<a href="docs/video/tunely-intro.mp4"><img src="docs/video/tunely-intro.webp" width="260" alt="Moments from the video: the firewall and the VPN turn on, the graph of the ways that traffic takes, a speed test, the ad blocker, and the proxy."></a>

[Watch the one-minute video](docs/video/tunely-intro.mp4), with sound

</div>

## Download

| System | File | Needs |
| --- | --- | --- |
| **Android** | [tunely-debug.apk](https://github.com/nos486/tunely/releases/download/debug/tunely-debug.apk) | Android 11 or newer |
| **Windows** | [tunely-windows-x64.msi](https://github.com/nos486/tunely/releases/download/debug/tunely-windows-x64.msi) | Windows 10 or newer, 64-bit |
| **macOS** | [tunely-mac.dmg](https://github.com/nos486/tunely/releases/download/debug/tunely-mac.dmg) | macOS 13 or newer, Apple silicon |
| **Linux** | [.deb](https://github.com/nos486/tunely/releases/download/debug/tunely-linux-x64.deb) or [.tar.gz](https://github.com/nos486/tunely/releases/download/debug/tunely-linux-x64.tar.gz) | 64-bit, such as Ubuntu 22.04 or Debian 12, or newer |

These links always have the newest version that is ready for each system, and Tunely tells you when a newer one is out and updates itself. Older ones are on the [releases page](https://github.com/nos486/tunely/releases).

<details>
<summary><b>How to install it</b></summary>
<br>

- **Android:** open the APK on the phone, and allow installing from unknown sources when it asks.
- **Windows:** open the installer. It isn't signed, so Windows may warn that it doesn't know the publisher: choose **More info**, then **Run anyway**.
- **macOS:** drag Tunely to Applications, then run this once in Terminal: `xattr -cr /Applications/Tunely.app`
- **Debian, Ubuntu and Mint:** `sudo apt install ./tunely-linux-x64.deb`
- **Other Linux:** unpack the `.tar.gz` and open `tunely/bin/tunely`.

</details>

## Screenshots

<div align="center">

**Simple: one button**

<img src="docs/screens/android-simple.png" width="24%" alt="Simple on Android: one button to connect, the VPN in use, and switches for the ad blocker, Iran direct and secure DNS."> <img src="docs/screens/mac-simple.png" width="70%" alt="Simple on the Mac: the same button and switches.">

**Advanced on Android**

<img src="docs/screens/android-home.png" width="24%" alt="Home on Android: the switches of the firewall and the VPN, small buttons for the ad blocker, tunnels and rules, and a graph of the ways that traffic takes, with who uses the proxy."> <img src="docs/screens/android-apps.png" width="24%" alt="The Apps page: where all other apps go, a group with the Iranian apps, and the way of each app."> <img src="docs/screens/android-rules.png" width="24%" alt="All rules of the firewall in one list, in named parts: who, where to, and the way out."> <img src="docs/screens/android-rule-new.png" width="24%" alt="Add a rule: from which apps, to where, and the way out.">

<img src="docs/screens/android-live.png" width="24%" alt="Live requests: each with its app, port, way and whether it was blocked."> <img src="docs/screens/android-proxy.png" width="24%" alt="The Proxy page: a graph of its traffic, the devices that use it, and the hotspot."> <img src="docs/screens/android-dns.png" width="24%" alt="The ad blocker on the DNS page, with how many requests it blocked."> <img src="docs/screens/android-reports.png" width="24%" alt="Reports: what the phone and each app used in the last 7 days.">

**Advanced on Mac, Windows and Linux**

<img src="docs/screens/mac-home.png" width="98%" alt="Home on the Mac: the switches of the firewall and the VPN, and a graph of who sends, on the left, and the way that each one takes, on the right.">

<img src="docs/screens/mac-rules.png" width="49%" alt="The rules on the Mac, in named parts, with From, To and Goes out by."> <img src="docs/screens/mac-live.png" width="49%" alt="Live requests on the Mac: each with its app, way and size.">

<img src="docs/screens/mac-apps.png" width="49%" alt="The Apps page on the Mac, with groups of apps and where each one goes."> <img src="docs/screens/mac-proxy.png" width="49%" alt="The Proxy page on the Mac: a graph of the proxy's traffic, the devices that use it, and its address.">

</div>

## Features

- **Simple or Advanced.** Simple is one button: add a VPN and connect, with ads blocked, secure DNS and Iranian sites direct. Advanced has everything below. Switch at any time in Settings.
- **Firewall.** Block an app, keep it to the VPN, or to one network: Wi-Fi, mobile data, a cable or a USB modem. It works with a VPN or without one, and can stop newly installed apps until you decide.
- **One list of rules.** Each line says who, where to, and the way out: an app, a group, a site, a port, a service or a country. The rule that wins is on top. Drag the rules into an order of your own, or keep the usual one, in named parts that fold.
- **Live requests.** See where every app connects, as it happens. Turn any request into a filter that blocks it, allows it or sends it another way.
- **VPN.** V2Ray, WireGuard, OpenVPN, SSH, SOCKS5, FortiGate (FortiClient), AnyConnect, IKEv2, L2TP and SSTP in one app. Stack them, so that one tunnel runs inside another. On Android, each Wi-Fi and mobile data can have a VPN of its own.
- **Proxy.** Share the VPN with devices on your hotspot or local network, or give internet to a server over SSH. Reverse tunnels stay up without the VPN and after the phone restarts.
- **Bridge.** Go online through a phone somewhere else, over any SSH server that both can reach. Nothing is installed on the server, and the other person only opens your link. [How it works](docs/guide.md#bridge-go-online-through-a-phone-somewhere-else).
- **Profiles and groups of apps.** Send a whole group one way, and switch it all with one tap. **In Iran** and **Abroad** are ready to use.
- **A way for each app and site.** One app through one server, another through a second, a banking app straight out. Iranian sites skip the VPN from the start, and other countries and services can too. The network behind a VPN opens through that VPN, which can also be connected for that network alone.
- **All of it on Home.** A graph shows which way each app goes, the rules that lead there, who uses the proxy, and how fast. Small buttons turn the ad blocker, sharing, tunnels and your rules on or off, and light up while they work.
- **DNS.** Your own servers over DoH, DoT or plain DNS, a list of the names that were looked up, and a way to open sites that a network blocks by name.
- **Ad blocker.** Stops ads and trackers in all apps, with a VPN or without one.
- **Reports.** What each app uses now, today and over the last 30 days, and the internet speed at a glance.
- **It stays up.** Tunely reconnects as soon as the network changes. While the firewall is on, nothing slips past the VPN as it reconnects.
- **Private.** Passwords and keys are encrypted on your device.

The [guide](docs/guide.md) explains each of them in detail.

## Get started

In **Simple**, add your VPN and press the button. In **Advanced**:

1. **Turn the firewall on.** From then on, you choose what each app may do.
2. **Add a connection** if you want a VPN: paste a V2Ray link or scan its QR code on Android, open an OpenVPN or WireGuard file, or type in a server.
3. **Connect.** The firewall leads your apps into the VPN. Without the firewall, the VPN is only a proxy, for the apps that you point at it.
4. **On Android, let it run in the background.** See [Keep it alive on your phone](docs/guide.md#keep-it-alive-on-your-phone).

## For developers

Tunely is written in Kotlin with Compose, and all systems share one core. [Working on Tunely](docs/development.md) has the architecture, how to build it and how to release it. The desktop apps have pages of their own: [Mac](mac/README.md), and [Windows and Linux](desktop/README.md).

<details>
<summary><b>Built with</b></summary>
<br>

| Project | Used for | Licence |
| --- | --- | --- |
| [Xray-core](https://github.com/XTLS/Xray-core), through [AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite) | V2Ray connections | MPL-2.0, LGPL-3.0 |
| [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) | The VPN engine | MIT |
| [JSch (mwiede fork)](https://github.com/mwiede/jsch), with BouncyCastle | SSH, and the ciphers of the VPN protocols | BSD, MIT |
| [lwIP](https://savannah.nongnu.org/projects/lwip/) | Turning the packets of Keyhan and the VPN protocols into a proxy | BSD |
| [iran-hosted-domains](https://github.com/bootmortis/iran-hosted-domains) | Iranian domains | MIT |
| [android-direct-apps](https://github.com/arman-org/android-direct-apps) | Iranian apps; downloaded, not part of the app | GPL-3.0 |
| [domain-list-community](https://github.com/v2fly/domain-list-community) | Domains of services, China and Russia | MIT |
| [Loyalsoldier/geoip](https://github.com/Loyalsoldier/geoip) | Addresses of countries and services | CC BY-SA 4.0 |
| [ZXing](https://github.com/zxing/zxing), with CameraX | Scanning QR codes on Android | Apache-2.0 |

The app itself is Kotlin with Jetpack Compose (Material 3), kotlinx.serialization and WorkManager.

</details>
