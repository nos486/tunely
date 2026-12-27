# Changelog

<!--
What changed in each version, for the people who use Tunely. The release takes its text from here.
Each change adds its lines under "## Next". To release, rename "## Next" to the version, like "## 0.41.0".
Without a section for its version, a release stops before it builds anything.
-->

## Next

### New
- **Tunely for Windows and Linux**, for 64-bit PCs. It has what the Mac app has: every kind of connection but Keyhan, chains, a VPN for the whole PC, the firewall, rules for apps and sites, reports, DNS and the ad blocker. Windows 10 or newer, or Linux such as Ubuntu 22.04 or newer.
- **The VPN and the firewall are two separate switches**, on every system. The VPN opens a proxy on your device, and only apps that you point at it use it. The firewall leads all apps into it, and decides which may use it. If you used the VPN before, the firewall is on after the update, so nothing changes for your apps.
- **One proxy address for every connection**: `127.0.0.1:1080` for SOCKS5 and `127.0.0.1:8080` for HTTP. The ports can be changed in Settings, and a connection can have a port of its own. Apps that the firewall blocks are refused there too.
- **SOCKS5 proxies as connections**, on every system. Add one by address or from a `socks5://` link, and use it for everything, for chosen apps, in rules or as a step in the chain.
- **Mac, Windows and Linux: a DNS page** with the server, the latest requests and the ad blocker, and a way to open sites that a network blocks by name.
- **The internet speed in the menu bar of the Mac, and in the tray of Windows and Linux**, with a VPN or without. It can be turned off in Settings.
- **Android: open a connection from a file**, and duplicate one from its page.
- **Iran and `.ir` are separate rules**, on every system. Iran is now the known Iranian sites and the addresses in Iran, not everything under `.ir`. "Every .ir site" has a switch and a way of its own. If you had Iran's rule on, both are on, so nothing changes until you turn one off.

### Better
- The system's VPN stays up for as long as the firewall is on. Connecting, disconnecting or changing the VPN no longer takes it down for a moment, so nothing gets out beside it.
- Android 11 is the oldest version that Tunely works on now.
- Mac: the graph on Home shows apps that are "VPN only" on a line of their own.
- Mac: Reports lists the names that were blocked most.

## 0.40.0

### New
- **Android: a DNS tab** with the server, the latest requests and the ad blocker in one place.
- **Open sites blocked by name.** Tunely can get past networks that block a site by its name, without a VPN server. It is off by default.
- Names can be blocked or allowed straight from the list of DNS requests.

### Better
- The default DNS server is reached by its address, so a network has no name to block.
- Your own DNS server can also be used without a VPN.

## 0.39.0

### New
- **Android: app rules in the graph on Home.** Apps that are "VPN only", "Wi-Fi only" or "Mobile data only" have a line of their own. Tap its sign to open the list.
- The line is broken while its connection or network is missing, so you see at once why an app has no internet.

## 0.38.0

### New
- **Mac: the firewall has a page of its own.** It works with a VPN or without one: block apps, keep apps to the VPN, decide about newly installed apps, and set rules for sites.
- **Mac: live requests** of all apps, with search, filters and saving to a pcap file.
- **Mac: the ad blocker and your own DNS server** also work without a VPN.
- The Mac app has the same tabs as Android: Home, VPN, Firewall, Reports and Settings.

## 0.37.0

### New
- **Android: live requests of all apps.** See where each app connects, which way it went and whether it was blocked. Search, filter and pause the list.
- **Filters** that block, allow, or send traffic direct, through the VPN or through one connection, by site, address, range or port, for one app or for all.

### Better
- While the firewall is on, connecting, disconnecting and switching no longer let traffic out around the VPN.

## 0.36.0

### New
- **Android: new main tabs**: Home, VPN, Firewall, Reports and Settings.
- **Firewall** has its own switch, with an overview, apps, rules and live requests.
- **Reports** shows the data use of the phone and of each app, what was blocked, and the logs.
