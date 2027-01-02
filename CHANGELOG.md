# Changelog

<!--
What changed in each version, for the people who use Tunely. The release takes its text from here.
Each change adds its lines under "## Next". To release, rename "## Next" to the version, like "## 0.41.0".
Without a section for its version, a release stops before it builds anything.
-->

## Next

### New
- **Bridge: go online through a phone somewhere else**, on every system. Two devices meet at an SSH server that both can reach, and one goes online through the other, by its own internet or by a VPN that you choose. Nothing is installed on the server: any Linux server that you can sign in to with SSH will do.
  - You make it once, on your own device: **Proxy**, **Bridge**, **Make a bridge**. Choose the server and the internet of the other phone, and send the other person the link or the QR code.
  - They open it, and have one big button to turn it on or off. There is nothing to enter, and the VPN that they need comes with the link. Their own apps go on as before.
  - The link has keys that can do nothing but this, never your own password for the server. A code locks it, which you tell them another way. **Cut off and make a new link** ends the old one at once.
- **Export and import tunnels and rules on their own**, as a link or a QR code. Choose which ones to send. Tunnels bring the servers and VPNs that they need, and come in turned off. Rules come without any login.

### Fixed
- SSH connections: a program that says it has sent everything still gets the whole answer. Until now the connection closed at once, and what was on its way was lost.

## 0.47.0

### New
- **Iranian apps go direct from the start (Android).** Their group has a rule of its own in the firewall, **Iranian apps → Direct**, without asking and without a "Tick all" button. Change it or delete it like any other rule: it does not come back.
- **Every rule of the firewall can be deleted**, also the one for a group of apps. On Android the bin is at the top of the rule's own page, after a tap on the rule, so that no finger hits it in the list; on a computer it is at the end of the rule's line.
- **Put the rules of the firewall in an order of your own**, on every system. **Change the order** in the list of rules, then drag a rule by the handle at its end: the first rule that is about something decides, and the firewall really works that way. A list of addresses above an app that goes direct takes those addresses from it; an app above a list keeps its own way for them. **Usual order** brings the parts back. Blocked apps, tunnels, and rules for single sites and ports always come first.
- In the usual order, **Services and countries** now stand above **Apps with a way of their own**, as the firewall has always tried them.

### Better
- **Home shows every rule of the firewall**, on every system. Each way in **Where traffic goes** says what leads there: sites, ports, your lists, services and countries, tunnels and private networks, next to the apps.
- **A VPN that is on only for its networks has a way of its own on Home**, with these networks, such as 192.168.1.0/24. It says so when no app uses it.
- **VPN through VPN: the card says how to change the order.** With two or more connections in it, drag them by the handle at the end of their rows: the top one connects first, and each other one goes through the one above it. While the VPN is on, the card says that the new order is not in use until you press **Apply and reconnect**.

### Fixed
- Android: in the list of rules, the number beside the icons of a rule for many apps no longer breaks into lines of its own.
- Computers: when a V2Ray connection is refused, the error always gives the reason, also on a busy computer.

## 0.46.0

### New
- **Connect a VPN only for its networks**, on every system, without making it your main VPN. Only the private networks behind it go through it, and its page shows which ones once it is connected. On Android, open the connection. On a computer, use its **More** menu.
- **The rules of the firewall stand in named parts.** Blocked apps, sites and ports, direct apps, your lists, private networks, apps with a way of their own, and services and countries each have a heading that says what its rules have in common, with their number. A tap on a heading folds its part. Your own lists can be moved up and down: where two of them name the same site, the upper one decides.
- **Give internet to a server**, on every system: programs on your SSH server go online through your device, or through a VPN that you choose. On the **Proxy** page, under **Tunnels**, press **Add** and answer three questions: which server, which port opens on it, and which internet it gets.
  - The internet can be **Direct**, one of your connections, or whatever VPN is on. A connection that you choose need not be your main VPN: it connects by itself, also while the VPN and the firewall are off.
  - The page shows the address to enter on the server, and lets you change where its internet comes from without a new login.
  - If the VPN that you chose is not connected, nothing gets through. It never goes direct instead.
- **Tunnels have rules in the firewall**, like a device: such as YouTube from your server through one VPN, and everything else direct. Add one under Firewall, Rules, with **A tunnel** as the sender. Only a tunnel's own rules count for it.

### Better
- **Adding a tunnel or a port is easier.** It starts with what you want to do: give internet to a server, reach your device from outside, or open something behind a server.

## 0.45.0

### New
- **FortiGate**, on every system: connect to the VPN that you use FortiClient for. Add a connection, choose **FortiGate**, and pick the kind that FortiClient shows.
  - **SSL VPN:** with a username and password, a realm if there is one, and a one-time code or an approval in FortiToken.
  - **IPsec with IKEv2 or IKEv1:** with the pre-shared key, a username and password, and a local ID if there is one.
  - Not supported yet: signing in on a web page (SAML), and certificates of your own.
- **Private addresses have rules in the firewall**, on every system, under Firewall, Rules. Both are on from the start and have a switch:
  - **Local network:** 10.x, 172.16–31.x and 192.168.x go direct, as before. Turn it off to send them the way of everything else, such as through the VPN.
  - **Networks behind your VPNs:** if a VPN's gateway is 192.168.1.1, then 192.168.1.13 opens through that VPN, even if your Wi-Fi has the same addresses. Tunely learns the networks from the VPN when it connects. V2Ray and SSH don't tell theirs: for those, add a list with the range.
- **Android: another VPN for each network.** Choose which connection to use on a Wi-Fi by its name, on any other Wi-Fi and on mobile data, or to have the VPN off there. When the phone changes networks, Tunely switches by itself. It is on the VPN page, under **Switch by network**.
  - It offers to keep what you use on the network that you are on now.
  - What you connect or disconnect by hand stays until the network changes.
  - To know a Wi-Fi by its name, Android asks you to allow the location all the time. "Any Wi-Fi" and mobile data work without that.

### Better
- **IKEv2: servers that ask for a one-time code** can be used. Tunely asks you for it while connecting.

## 0.44.1

### Better
- **Android: text no longer shows through the buttons at the top** when you scroll the Firewall, DNS and Proxy pages.

## 0.44.0

### New
- **All rules of the firewall in one list**, on every system, under Firewall, Rules. Each line says who it is about, where to, and the way out: apps and groups, filters for a site or a port, your own lists, services and countries. The rule that wins is on top. What your rules do stays as it was.
- **A new rule starts with who and where to**, on every system. "Add a rule" asks **From** (everyone or apps, and on Android a group too) and **To** (sites and addresses, or anywhere). For apps, one form has every way out: the VPN, each connection, direct, over one network only, or blocked.
- **Groups of apps.** Put apps in a group once, and each profile chooses where the whole group goes: direct, the VPN, one certain connection, or blocked. An app that you add to the group later goes the same way in every profile. Home still shows each app by its own icon.
  - A choice for a single app wins over its group. If an app is in two groups, the upper one in the list decides, and the app's sheet says so.
  - **Android:** the group **Iranian apps** is there from the start. Tunely finds them, and the ones you install later join by themselves.
- **Two profiles to start with**, on every system, when you make a new one:
  - **In Iran:** Iranian apps and sites go direct, all else through the VPN.
  - **Abroad:** Iranian apps and sites go through a VPN to Iran, all else direct. It only asks which connection leads to Iran.
  - Iranian apps are only found by themselves on Android. On a computer, make a group of them.
- **Home shows who uses the proxy**, on every system. The proxy is a station of its own in the graph, and its line goes on to the connection that it uses. Next to it are the programs on this device, the other devices by what they seem to be, the connections and the speed. It goes away when nothing uses the proxy.
- **Home shows the tunnels that are up**, under the graph, with what they connect and their speed.
- **Mac, Windows and Linux: who sends, left of the graph** in a wide window, while the proxy or a reverse tunnel is in use: the apps of this computer, the devices of the network, the programs on the proxy, and reverse tunnels.
- **Home shows which network direct traffic leaves by.** On a computer, apps that you keep to one network or gateway have a row and a line of their own in **Direct**, with the name of the network and their speed. On the phone, the rows for Wi-Fi only and mobile data only say so in words. A network that is gone turns its row red.

### Better
- **The Proxy page has two tabs**, on every system: Proxy, and Tunnels for reverse tunnels and ports. Hold the Tunnels button on Home, or right-click it on a computer, to get right there.
- **Android: one switch for the hotspot** on the Proxy page, in place of two. It turns on Tunely's hotspot. While the phone's regular hotspot is on, it says whether the devices on that can use the proxy.
- **Iranian sites that go through a connection are looked up at its far end**, also when you use a DNS server of your own. Some of them can only be found from inside Iran.

## 0.43.0

### New
- **Simple and Advanced.** After a new install, Tunely asks how you want to use it, on every system. Change it at any time in Settings, under Mode.
  - **Simple** has one button. Add a VPN and connect: all of the device uses it, Iranian sites go direct (on Android, Iranian apps too), ads are blocked, and names are looked up securely. Proxies, rules, tunnels and the like are out of sight.
  - **Advanced** is Tunely as it was. If you already use Tunely, you stay in it and nothing you set changes.
  - Each mode keeps its own settings, and your connections are in both.
- **Another way for each port of a site**, on every system. For example, SSH to your server through the VPN, and its web pages direct. A filter now takes several ports, such as `80, 443` or `8000-8100`, in a field of their own. It is under Firewall, Rules, Add a rule.
- **A new install blocks ads from the start**, in both modes.
- **Keep an app to one network.** On the Mac, Windows and Linux, choose the Wi-Fi, cable or USB modem that an app goes out by, under Firewall or in the app's sheet. It goes around the VPN over that network only. While the network is unplugged, the app is blocked and never sent another way.
- **Mac, Windows and Linux: send an app out by another gateway**, such as a second router in the same network. Choose the app's network, then enter the address. On Windows, other programs that use the same server at that moment go by it too.
- **Android: Wired only**, next to Wi-Fi only and Mobile data only, for a network cable or a USB modem. The networks have the same names and places on every system.
- **Android: turn on a hotspot from the Proxy page.** One tap, and the page shows its name and password, and the IP address and port of the proxy on it. This is a hotspot of Tunely's own, because Android lets no app turn on the phone's regular one: its devices have internet only through the proxy. Another tap opens the settings of the regular hotspot.

### Better
- **What differs between systems is said next to the option**, only on the system it is about: for example, that an app kept to one network goes around the VPN on a computer, or that sharing the proxy there opens it to the whole local network. The guide has [all of it in one table](https://github.com/nos486/tunely/blob/main/docs/guide.md#differences-between-systems).
- **Android: the proxy and the hotspot are one thing now.** Home has one row for both, and says how they are doing. On the Proxy page, the switch and the address for the hotspot are right under the main proxy.
- **Android: devices on your hotspot can use the VPN's proxy from the start.** It is open to the phone's own hotspot only, never to the Wi-Fi that the phone is on. If you had turned this off in an older version, turn it off once more, on the Proxy page. After that it stays off.
- **More room for the small buttons on Home**: up to six, and `.ir` sites is a new one. Edit no longer takes a place among them. Choose them in Settings, under Buttons on Home.

## 0.42.0

### New
- **See who uses the proxy, and how much.** While the VPN is connected, the Proxy page draws a graph of the last minute for the proxy alone. Under it are this device and every device that shares the proxy, each with its speed and what it used today. Tap one for its last 7 days and the sites it connects to. Those sites are never saved.
- Reverse tunnels and ports show the traffic that passes through them.
- **Small buttons on Home**, on every system, under the firewall and the VPN: the ad blocker, sharing with the hotspot or the local network, all reverse tunnels, and Iran direct. A tap turns one on or off. Hold it, or right-click it on a computer, to open its settings. With **Edit** you choose up to four, also for `.ir`, your other rules and your own lists. A button that is on but does nothing yet says why, such as "Firewall off".
- **The buttons light up when they work**: the ad blocker in red each time it blocks something, the others when something passes through them.
- **Apps has a place of its own**: in the bar at the bottom on Android, and in the sidebar on the Mac, Windows and Linux. It opens the list of apps at once. Tap one to block it, or to choose its way.
- **Android: scan a QR code** to add a connection or a subscription. It is under Add on the VPN page, and next to the link of a V2Ray connection or a subscription.
- **Android: a notification when a new version is out.** Tunely looks twice a day, also while it is closed, and the notification has a button to download it. Home shows it too, until you update.

### Better
- Mac, Windows and Linux: a tunnel that hangs soon after the firewall is turned on is made again too. Until now, Tunely only saw it when the tunnel had worked for a while.
- Android: the Proxy page opens from Home, where a row says how it is doing. Apps took its place in the bar at the bottom.
- Android: Home no longer has a row for the firewall's rules, which are in the Firewall tab.
- The limits for apps, such as Blocked and VPN only, are on the first page of the firewall, next to what new apps may do.

## 0.41.0

### New
- **Tunely for Windows and Linux**, for 64-bit PCs. It has what the Mac app has: every kind of connection but Keyhan, chains, a VPN for the whole PC, the firewall, rules for apps and sites, reports, DNS and the ad blocker. Windows 10 or newer, or Linux such as Ubuntu 22.04 or newer.
- **The VPN and the firewall are two separate switches**, on every system. The VPN opens a proxy on your device, and only apps that you point at it use it. The firewall leads all apps into it, and decides which may use it. If you used the VPN before, the firewall is on after the update, so nothing changes for your apps.
- **One proxy address for every connection**: `127.0.0.1:1080` for SOCKS5 and `127.0.0.1:8080` for HTTP. The ports can be changed on the Proxy page, and a connection can have a port of its own. Apps that the firewall blocks are refused there too.
- **A Proxy page**, on every system, for the proxy of the VPN, the ports that lead through an SSH server, and reverse tunnels.
- **Reverse tunnels that stay up.** Open a port or a whole proxy on your SSH server that leads back to your device. It runs without the VPN, reconnects by itself, and is back after the phone restarts, or once Tunely opens on a computer. Ports that you had in an SSH connection's settings have moved to the Proxy page.
- **Share the VPN with devices nearby.** Phones, TVs and consoles on your phone's hotspot, or on the same network as your computer, can use it through a proxy. The Proxy page shows the address to enter and how many devices use it.
- **SOCKS5 proxies as connections**, on every system. Add one by address or from a `socks5://` link, and use it for everything, for chosen apps, in rules or as a step in the chain.
- **Mac, Windows and Linux: a DNS page** with the server, the latest requests and the ad blocker, and a way to open sites that a network blocks by name.
- **The internet speed in the menu bar of the Mac, and in the tray of Windows and Linux**, with a VPN or without. It can be turned off in Settings.
- **Android: open a connection from a file**, and duplicate one from its page.
- **Iran and `.ir` are separate rules**, on every system. Iran is now the known Iranian sites and the addresses in Iran, not everything under `.ir`. "Every .ir site" has a switch and a way of its own. If you had Iran's rule on, both are on, so nothing changes until you turn one off.

### Better
- The system's VPN stays up for as long as the firewall is on. Connecting, disconnecting or changing the VPN no longer takes it down for a moment, so nothing gets out beside it.
- Which VPN goes through which is now set under **VPN through VPN**, with a button that puts another one in between.
- A proxy that Tunely opens on an SSH server no longer loses short replies.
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
