# Using Tunely

Everything Tunely does, in detail. For what it is and how to install it, see the [README](../README.md).

[The firewall and the VPN](#the-firewall-and-the-vpn) · [Differences between systems](#differences-between-systems) · [Connections](#connections) · [The chain](#the-chain) · [Routing](#routing) · [Everyday tools](#everyday-tools) · [Always on](#always-on) · [Security](#security) · [Keyhan Enterprise VPN](#keyhan-enterprise-vpn) · [Server setup](#server-setup) · [Keep it alive on your phone](#keep-it-alive-on-your-phone)

## Simple or Advanced
A new install asks which one you want. **Settings → Mode** changes it at any time. Each mode keeps its own settings, your connections are in both, and one that is connected stays so when you switch.

- **Simple** has one button, which turns on the VPN for the whole device and all it needs. Under it are three switches, all on from the start: **Block ads and trackers**, **Iran goes direct** and **Secure DNS**. Iranian sites don't use the VPN then, and on Android neither do the Iranian apps on the phone, including those installed later. There is one connection at a time, and no proxies, rules or tunnels.
- **Advanced** is all of Tunely, and what the rest of this guide is about. Whoever used Tunely before there were modes is in Advanced.

## The firewall and the VPN

The same on every system:

- **The VPN alone is a proxy.** While it is connected, other apps can use it at `127.0.0.1:1080` or `127.0.0.1:8080`, each for SOCKS5 and HTTP. Both ports can be changed on the **Proxy** page. A connection with a port of its own (**Advanced settings**) is reached there instead. Home says **Proxy only** then, and has a button that turns the firewall on.
- **The firewall leads everybody into it.** While it is on, the system's own VPN is up and takes the traffic of all apps, and you choose who goes through the VPN, who goes direct and who is blocked. To connect, disconnect or switch happens inside it: the system's VPN doesn't end, and nothing goes around it while a connection is starting.
- Apps that the firewall blocks are refused at the proxy ports as well. Each connection also has a port for Tunely itself, a random one that changes with each start.

## Differences between systems

Pages, names and settings are the same on Android, the Mac, Windows and Linux as far as each system allows. These are the differences that change what happens. The app also says them next to the option, on the system they are about.

| | Android | Mac | Windows | Linux |
| --- | --- | --- | --- | --- |
| **[Keep an app to one network](#one-network-for-an-app-on-a-computer)** | Wi-Fi, mobile data or wired, with the VPN or without it | Any of its networks. The app goes around the VPN, with IPv4 only | As on the Mac | As on the Mac |
| **Another gateway for an app** | No. Android always uses the network's own | Yes, for that app only | Yes. While the app is connected to a server, other apps that use the same server go by that gateway too | Yes, for that app only |
| **[Share the VPN's proxy](#share-the-vpn-with-devices-nearby)**, which has no password | On from the start, for the phone's own hotspot only | Off until you turn it on, then open to the whole local network | As on the Mac | As on the Mac |
| **Iran goes direct, in [Simple](#simple-or-advanced)** | Iranian sites and Iranian apps | Iranian sites only. Iranian programs use the VPN, except to reach those sites | As on the Mac | As on the Mac |
| **[The firewall](#the-firewall) works** | In the background, also with Tunely's window closed | While Tunely is open, also in the menu bar only | While Tunely is open, also in the tray only | While Tunely is open, also in the tray only |
| **It asks for** | Android's permission for a VPN, once | An administrator's password, once after each start of Tunely | Your permission, once after each start | An administrator's password, once after each start |
| **Telling apps apart** | All apps | All apps | All apps | Not those from Flatpak or in Python: limits for one may not hold, or hold for others too |
| **A connection on one network only** | Wi-Fi, mobile data or wired, in its settings | No | No | No |
| **[Keyhan](#keyhan-enterprise-vpn)** | Yes | Yes | No, its library is for ARM processors only | No, as on Windows |

What to do about them:

- **Another gateway on Android:** if that gateway has a proxy, SSH or a VPN server, add it as a connection and choose it for the app.
- **Iranian programs on a computer that have to go direct:** use **Advanced**, and set the program to **Direct** under **Apps**. For several, make [a group](#groups-of-apps) of them. Tunely finds Iranian apps by itself on Android only.
- **Sharing on a computer:** turn it on only in a network whose people you trust, such as the one at home.

## Connections

| | Add it with | Runs over | Carries UDP |
| --- | --- | --- | --- |
| **V2Ray** | A `vless://`, `vmess://`, `trojan://` or `ss://` link, or a subscription | TCP, WebSocket, gRPC, HTTPUpgrade, XHTTP, mKCP; TLS and REALITY | Yes |
| **SOCKS5 proxy** | An address and a port, with a username and password if it has them, or a `socks5://` link | TCP, not encrypted by itself | If the proxy does |
| **SSH** | A password or a key (OpenSSH, PEM, PKCS#8; RSA, ECDSA, Ed25519), with a passphrase if it has one | SSH, through jump hosts if you like (`ssh -J a,b`) | No, SSH has no UDP |
| **OpenVPN** | An `.ovpn` file, chosen or pasted, with a username and password if it needs them | UDP or TCP | Yes |
| **WireGuard, AmneziaWG** | A `.conf` file, chosen or pasted, or a `wireguard://` link | UDP | Yes |
| **Cisco AnyConnect, ocserv** | An address, a username and a password | TLS | Yes |
| **FortiGate, SSL VPN** | An address, a username and a password, as in FortiClient | TLS | Yes |
| **FortiGate, IPsec** | An address, the pre-shared key, a username and a password, as in FortiClient | UDP | Yes |
| **IKEv2** | An address, with a username and password or a pre-shared key | UDP | Yes |
| **L2TP, L2TP/IPsec** | An address, a username and a password, and the pre-shared key if there is one | UDP | Yes |
| **SSTP** | An address, a username and a password | TLS | Yes |

Each one can go through any other, with one limit: SSH has no UDP, so a protocol that runs over UDP can't go through it. V2Ray links and SOCKS5 proxies are run by [Xray-core](https://github.com/XTLS/Xray-core) and SSH by [JSch](https://github.com/mwiede/jsch). The rest are Tunely's own code and need no other app.

A SOCKS5 proxy can also be one that another app opens on the phone itself (`127.0.0.1`). Set that app to **Direct**, or its own traffic comes back to Tunely.

PPTP isn't possible: it needs GRE packets, which Android lets no app send. A server that offers PPTP usually offers L2TP or SSTP too.

### What each VPN protocol supports
- **OpenVPN.** Certificates inside the file or chosen with it, PKCS#12 and encrypted keys; tls-auth, tls-crypt and tls-crypt-v2; AES-GCM, ChaCha20-Poly1305, AES-CBC and Blowfish; several servers tried in turn. Not supported: `tap`, static keys, `fragment` and one-time codes.
- **WireGuard.** One server per file, IPv4 inside the tunnel, and `reserved` as Cloudflare WARP uses it. AmneziaWG's first version (`Jc`, `Jmin`, `Jmax`, `S1`, `S2`, `H1` to `H4`).
- **AnyConnect and ocserv.** Groups, one-time codes in a dialog, and ocserv's camouflage secret in the address (`https://host/?secret`). A reconnect doesn't ask again while the session lasts. Not supported: DTLS, client certificates, single sign-on in a browser and Cisco's Host Scan.
- **FortiGate.** The server that FortiClient connects to. FortiClient shows the kind in the settings of the connection: **SSL-VPN**, or **IPsec VPN** with its IKE version.
  - **SSL VPN:** realms, in the address (`https://host:10443/realm`), and one-time codes from FortiToken, SMS or email in a dialog. Type `push` there to approve the sign-in in the FortiToken app. A reconnect doesn't ask again if the server allows that. FortiOS 7.6.3 and newer no longer have this kind; use IPsec with them.
  - **IPsec, IKEv2:** a pre-shared key for the server and EAP-MSCHAPv2 for you. **IKEv1:** aggressive or main mode with a pre-shared key, XAuth and mode config, with or without PFS.
  - With a code from FortiToken over IPsec, some servers want it right after the password. Leave the password empty in Tunely, and type both together when it asks.
  - If the server only carries some networks, the log of the connection lists them. Send only those through it with [rules](#routing), and the rest another way.
  - Not supported: single sign-on in a browser (SAML), client certificates, EAP-TTLS, network IDs, IPsec over TCP, DTLS, and servers that insist on FortiClient's own checks of the device.
- **IKEv2.** EAP-MSCHAPv2, one-time codes in a dialog, or a pre-shared key for both sides. AES-GCM, AES-CBC and 3DES. Not supported: client certificates and EAP-TLS.
- **L2TP.** PAP, CHAP and MS-CHAPv2. IPsec with IKEv1, AES or 3DES.
- **IPsec, for FortiGate, IKEv2 and L2TP.** An app can't send plain ESP, so the server must allow NAT traversal (UDP port 4500), as nearly all do.
- **SSTP.** Microsoft's VPN over HTTPS, with crypto binding.

A server whose certificate isn't signed by a known authority works once you accept that certificate. If it changes later, the connection stops.

Tunely can also make an Ed25519 key on the phone, with the public key ready to copy into `authorized_keys`.

### Ports and reverse tunnels
They are under **Tunnels** on the **Proxy** page, each with a switch of its own, and go through one of your SSH servers.

| Under **Add** | Like | What it does |
| --- | --- | --- |
| **Give internet to a server** | `ssh -R 1080` | Programs on the server go out through your device, or through a VPN on it |
| **Reach this phone from outside** | `ssh -R` | A port on the server, such as 8080, leads to your device or to something near it |
| **Open something behind a server**, a port | `ssh -L` | A port on your device reaches something that the server can reach, such as a web panel |
| **Open something behind a server**, a proxy | `ssh -D` | Programs on your device go out through the server |

To give a server internet, choose the server, the port that opens on it, and where its internet comes from:
- **Direct** is your device's own internet, without a VPN.
- **One of your connections** connects by itself for this, also while the VPN is off or another one is on.
- **Whatever VPN is on** follows the switch on Home.

If the chosen VPN is not connected, nothing gets through; it never goes direct instead. On the server, enter the address that the page shows, such as `socks5h://127.0.0.1:1080`. For example: `curl -x socks5h://127.0.0.1:1080 https://example.com`.

To send some sites another way, add a rule under **Firewall**, **Rules**, with **A tunnel** as the sender. Rules for everyone don't count for tunnels, only their own do. They hold with the firewall on or off.

- They have a connection of their own to the server, so they run without the VPN, and stay up while you connect, switch or stop it. **Through the VPN** makes one wait for the VPN instead.
- **Always on** starts it again by itself: after the phone restarts, and on a computer once Tunely opens. A lost connection is made again within seconds of the network being back.
- A port that everyone can reach on the server needs a small change there: see [Server setup](#server-setup).

### Bridge: go online through a phone somewhere else
Your phone can't reach a server or a VPN, and a phone far away can. With a bridge, yours goes online through that one. Both only need to reach an SSH server in the middle, any Linux server that you can sign in to. Nothing is installed on it, and nobody has to change its settings.

1. On your own device, open **Proxy**, **Bridge**, and press **Make a bridge**. Choose the SSH server, and what the other phone goes out by: its own internet, or one of your VPNs, which then goes into the link.
2. Send the other person the link or the QR code. Tell them the code that unlocks it another way, such as on the phone.
3. They open the link in Tunely and press **Add and turn on**. That is all on their side: one big button, and a switch that keeps it to Wi-Fi.
4. Turn on **Use this bridge**. It is also in your list of VPNs, and works like any other, with the firewall, rules and apps.

- A new install on the other phone can start with the link: **Somebody sent me a Tunely link** is on the first page. On a computer, copy the link and press **I got a link**.
- The other phone's own apps don't change. The bridge uses about twice the data that you use, because all of it comes in and goes out again there.
- While the other phone is off or has no internet, the page says so. Your apps wait then, and nothing goes out another way.
- The link's keys open no shell on the server and only this one port. Your own password or key is never in it. It does have the whole login of the VPN that you chose, so keep the code on. **Cut off and make a new link** ends the old links and the connections made with them.
- On the server there are two lines in `~/.ssh/authorized_keys` and a small script in `~/.ssh`, all with `tunely-` in their names. **Delete this bridge** takes them off again.
- The other phone never lets you reach the devices on its own network, only the internet.
- Only TCP goes through, which is nearly all sites and apps. Calls and some games may not work.
- The server has to allow port forwarding for that user, as OpenSSH does from the start.

### Send tunnels or rules to another device
Tunnels and rules each have an export of their own: **Export tunnels** on the **Tunnels** page, and **Export these rules** on the page of a [profile](#profiles), or **Export** in the menu of the profiles on a computer. Choose which tunnels, and send the link or show the QR code. On the other device, open the link, scan the code, or copy it and choose **Import** in the same place.

- Tunnels bring the SSH servers and VPNs that they need, with their logins, so the link is locked with a code. They come in turned off.
- Rules bring no logins. A rule that needs a VPN which the other device doesn't have is named before you add them.

### Share the VPN with devices nearby
Phones, TVs and consoles near you can use the VPN through your device's proxy. A phone shares it with its hotspot from the start: to stop that, turn off **Hotspot** on the **Proxy** page while the phone's regular hotspot is on. A computer shares nothing until you turn on **Devices on the local network** there. The page shows the address to enter in the other device's Wi-Fi settings, and how many devices use it now. It has no password, so everyone on that network can use it. On a phone it is open to the hotspot only, not to the Wi-Fi that the phone is on.

On Android, the same switch turns a hotspot on while there is none, and shows its name and password. Android lets no app turn on the phone's regular hotspot, so this is one of Tunely's own:
- Its devices have internet only through the proxy. Apps that ignore the proxy have none.
- Android makes up a new name and password each time.
- It goes off when Tunely is closed. While the VPN is connected, Tunely keeps running in the background.
- The first time, Android asks for the permission for nearby devices. On Android 11 and 12 that is the one for the location, and Location has to be on.

For a hotspot with a name of your choice, use the phone's regular one. The line under the switch opens its settings, and the proxy's address appears on the page when it is on.

While something uses the proxy, the graph on **Home** has a station for it, with the devices, the connections and the speed. While the VPN is connected, the **Proxy** page shows more of its traffic: a graph of the last minute, and what this device and each other device use now and used today. Open one to see its last 7 days and the sites it connects to. A device goes by its address, with what it seems to be, such as iPhone or TV, if it says so. Sites are kept until Tunely closes and are never saved. UDP from apps on this device isn't counted.

## The chain

A connection can go through others. For example: SSH, then V2Ray A through the SSH server, then V2Ray B through V2Ray A. The last one is where the traffic comes out.

### How the chain behaves
- **VPN → VPN through VPN** shows the chain. Drag its connections into another order by the handle at the end of their rows, and add or take one out. The top one connects first, and each other one goes through the one above it. While the VPN is on, press **Apply and reconnect** to use the new order.
- Stopping a connection stops the ones on top of it.
- After a reboot the chain comes back up to the first connection without "Start on boot".
- The start/stop button on the home screen stops everything, or starts the last session again exactly as it was: same connections in the same order.
- A connection that runs over UDP (WireGuard, IKEv2, L2TP, FortiGate's IPsec, OpenVPN with `proto udp`, V2Ray with mKCP) can't go through SSH. Put V2Ray or another VPN below it instead.

## Another VPN for each network

On Android. On the **VPN** page, open **Switch by network** and add the networks you use: one Wi-Fi by its name, any Wi-Fi, mobile data, or a wired network. For each, choose a connection, or **No VPN**. When the phone changes networks, Tunely connects the one for the new network, in the place of the last connection of [the chain](#the-chain).

- A Wi-Fi with a name comes before **Any Wi-Fi**. On a network that isn't in the list, everything stays as it is.
- What you connect or disconnect by hand stays until the network changes.
- Android guards the name of a Wi-Fi like your location. For a rule with a name, allow the precise location **all the time** and keep the phone's location on. Tunely reads only the name, and it stays on the phone.
- Tunely stays in the background for this, with its notification, also while no VPN is connected.
- If another VPN app is on, Tunely leaves it alone and doesn't switch.

## Routing

| | Default | What it does |
| --- | --- | --- |
| **Profiles** | One | Named sets of the choices below for apps, sites and addresses, with a switch at the top of the app |
| **Connection per app** | Off until you choose an app | Chosen apps use a connection of their own, go direct, or have no internet. |
| **Wi-Fi or mobile data only** | Off | An app or a connection uses only that network, and nothing without it. For apps, while the firewall is on |
| **Rules** | Iran goes direct | IP ranges and sites that you list, sites of a country, or a service such as Google or Instagram, go direct, through a connection of their own, or nowhere |
| **Data usage** | On | Which apps use the internet now, and what each used today and in the last 7 or 30 days. In the **Reports** tab. With Usage access, direct apps count too, also without a connection. |
| **Internet speed** | On | The phone's speed in the status bar, and what it sent and received today over mobile data and Wi-Fi, in the notification. On the Mac, Windows and Linux, the speed in the menu bar or the tray. Also without a connection |
| **Another VPN** | On | Says on **Home** when another app's VPN has the traffic, with a button that turns it off and connects Tunely. Android doesn't tell whose VPN it is, so the name is a guess and is shown as one. If the other one is set to always-on, that has to be changed in Android's settings first |
| **Everything without a rule** | Uses the VPN | Or goes direct, so that only what you list uses the VPN |
| **Local network direct** | On | Devices at home are reached directly, never through the chain |
| **Networks behind your VPNs** | On | Private addresses that belong to a connected VPN go through it |
| **DNS server** | Far end of the chain | Or your own servers, over plain DNS, DoH or DoT. All of it is on the **DNS** page |
| **Ad blocker** | Off | Blocks ads and trackers in all apps, with a VPN and without one, and counts them. |
| **IPv6** | Off | Servers are reached over IPv4, and apps are told at once to use IPv4 |

### Profiles
A profile holds the way of each app, what all other apps do, and the rules for sites and addresses. For example, one for work and one where only a single app has internet. The switch is at the top of **Home**, **Apps** and **Firewall** on Android, and at the top of the sidebar on a computer.

- What you change is saved in the profile in use. A running VPN follows a switch by itself.
- **In Iran** and **Abroad** are ready to use when you make a new one:
  - **In Iran** sends Iranian apps and sites direct, and all else through the VPN.
  - **Abroad** sends Iranian apps and sites through a connection to Iran, which it asks for, and all else direct.
- A new one can also start empty, as a copy of the one in use, or with only the apps you choose: either only they have internet, or only they use the VPN.
- The page of a profile shows where it sends each group of apps, the Iranian sites, and everything else. Open it with **Edit** next to the profile's name.
- **All other apps** can use the VPN, go direct or be blocked. While they are blocked, Android's own parts still have internet, because they look up names for every app. Google Play services doesn't, so choose it as well if notifications stay away.
- Connections, the chain, DNS and the other settings are the same in all profiles.

### Groups of apps
A group is a set of apps that you treat alike, such as Work or Games. It is the same in all profiles, and each profile chooses where it goes: direct, the VPN, one certain connection, or blocked. Groups are under **Apps** and on the page of each profile, in **Advanced**.

- Add an app to a group, and it goes the group's way in every profile that chose one.
- **Iranian apps** is ready on Android. Tunely finds them on the phone, and those you install later join by themselves. Tick one that it missed, or untick one: it stays out. The group goes **Direct** from the start, by a rule of its own that you can change or delete. While it has a way, the ones that join are not blocked as new apps. On a computer, make a group of your own for them.
- A choice for a single app wins over its group. **Follow the group**, in the group's sheet, gives that choice up.
- If an app is in two groups, the upper one in the list decides. **Put first**, on the page of a group, moves it up. A new group starts at the top.
- An app that is **VPN only** doesn't follow a group that goes direct or is blocked.
- A group that goes through one certain connection needs only that one. If another connection is the VPN on **Home**, both run.

### The buttons on Home
Under the firewall and the VPN on **Home** are small buttons. A tap turns one on or off. Hold it, or right-click it on a computer, to open its settings. **Settings → Buttons on Home** chooses which ones there are, up to six:

- **Ad block** is the ad blocker.
- **Share**, on a computer, lets devices on the local network use the VPN. On a phone, the hotspot belongs to the proxy, in the **Proxy** row below.
- **Tunnels** turns off all reverse tunnels, and turns those back on that were on before.
- **Iran direct**, **.ir sites**, and any other rule for a service or a country that you added, and your own lists. A rule that comes back sends its sites where it did before.

A filled button works now. One with only an edge is on, but waits for what it says: the firewall, the VPN or a network. While you look, **Ad block** lights up in red each time something is blocked, **Share** and **Tunnels** light up while something is sent through them, and a rule does each time it decides about a site.

### The firewall
The **Firewall** button at the top of **Home**, and the switch in the **Firewall** tab, turn it on or off. It works with the VPN and without one. To connect or disconnect leaves it as it is, and to turn it off leaves the VPN connected, as a proxy.

The **Firewall** tab has three parts: **Overview** with what it does in numbers and the limits for apps, **Rules** with every rule in one list, and **Live** with the requests as they happen. In **Rules**, each line says who it is about, where to, and the way out, and the rule that wins is on top: blocked apps, then filters, then direct apps, then your own lists, then private networks, then services, `.ir` sites and countries, then apps on a connection of their own. **Change the order** lets you drag them into another one: see [Rules](#rules). These hold with the VPN and without it. Each opens a list to tick apps in, and a tap on an app under **Apps** has them too:

- **Blocked** apps have no internet. With **All other apps** on **Blocked** it is the other way around: only the apps you choose have internet.
- **Wi-Fi only** apps never use mobile data. Right after the phone changes from Wi-Fi to mobile data, it takes the firewall a moment to follow.
- **Mobile data only** apps go over mobile data even while the phone is on Wi-Fi.
- **Wired only** apps use a network cable, or a USB modem or adapter that Android shows as Ethernet. Without one, they wait.
- **On a computer**, an app can be kept to one of its networks: see [below](#one-network-for-an-app-on-a-computer).
- **VPN only** apps go through a VPN connection or nowhere, also while you have the VPN off for all others. An app uses its own connection if you gave it one, and otherwise the one that **Connect** would start. That connection then stays on for them, which takes some battery. No rule sends such an app direct, and only the local network is reached without the VPN. While there is one, no app may go around the VPN on its own.
- The firewall uses Android's VPN for this, so Android asks for that permission and shows the VPN key while the firewall is on. Another VPN app that you start takes over from it.
- It only takes in the apps it has to stop at that moment, and nothing runs for them, so it costs practically no battery. With nothing to stop, the only app in it is one that has no internet permission anyway. Tunely only carries traffic for **VPN only** apps, and for **Mobile data only** apps on Wi-Fi, with mobile data switched on while they use the internet. **Wired only** apps are carried too while the phone uses another network.
- **Newly installed apps** can be blocked at once, or a notification asks what to do with each. It has the buttons to allow or block the app.
- **Live** shows where apps connect to, and filters it: see below.
- Rules for sites, and connections for single apps, need the VPN.

While the firewall is on, Android's VPN stays up. To connect, disconnect or switch to another connection doesn't end it, and nothing goes out while a connection is starting: apps that use the VPN have no internet until it is there, or until you turn the VPN off.

#### One network for an app, on a computer
A computer can be on several networks at once: Wi-Fi, a cable, a USB modem or a phone. **Firewall → Overview** lists them under **Apps on one network only**. Pick the apps for each there, or open an app and choose its network.

- The app goes around the VPN, over that network only. While it is unplugged or off, the app has no internet. It is never sent another way, and works again when the network is back.
- **Another gateway** in the same network, such as a second router, can be entered in the app's sheet, under its network. If that gateway can't be used, the app is blocked.
  - On the Mac and Linux, only that app goes by it.
  - Windows has one route to each server for all programs. So while the app is connected to a server, other programs that use the same one go by that gateway too, and the names of sites are looked up by the usual one.
  - Android always sends what apps send to the network's own gateway, also when it comes from Tunely. Only a rooted phone can change that. If the other gateway has a proxy, SSH or a VPN server, add it as a connection and choose that for the app: then it goes out by it.
- Such apps use IPv4 only. Addresses in the local network are not the firewall's business, so they are reached as always. Without a VPN, the names of sites are still looked up over the main network.

### Requests of an app
Under **Firewall → Live**, or with a tap on an app, you see what apps do on the internet while they do it:

- **Show all requests live** lists every request of every app, with the VPN and without it. Or check only one app, which takes less battery.
- **Requests** has them one by one: the time, the port, the way it went (direct, the VPN or another connection) and whether it was blocked. Search them by app, site, address or port, show only the blocked, open or failed ones, or those that went one way, and pause the list to read it. **Places** lists every site and address with its number of requests and the data. How many there were, and how many were blocked, is counted for each day.
- Tap one to make a **filter**, for this app or for all: about the site, its whole domain, one address or a port. It can **block** it, **allow** it as an exception, or send it **direct**, through the **VPN**, or through **one connection**. A filter can also be typed in: a site, an address, a range such as `1.2.3.0/24`, or `*` for everywhere, then the ports, such as `22`, `80, 443` or `8000-8100`, and only for TCP or UDP. Without ports, it is about all of them. To let an app go to a few places only, block `*` and allow these.
- Blocking holds with the VPN and without it, at once, also for connections that are open. Where a filter sends traffic holds while the VPN is on. All filters are in one list, under **Filters** and on the **Rules** page. A filter wins over the other rules, an app's own over those for all apps, and then the narrower one.
- **One site, another way for each port.** Say that SSH to `example.com` is to use the VPN and its web pages are not: on the **Rules** page, choose **Add a rule**, then **One site, by port or by app**. Make one filter for port `22` with **VPN**, and one for `80, 443` with **Direct**. All its other ports go by your other rules.
- SSH never says which site it wants, only the address. Tunely knows the site from the DNS lookup before it, and if it saw none, it looks up the sites in your filters itself. It can't tell two sites at the same address apart, and may miss one behind a name with many addresses. A filter for the server's IP address always works.
- **Save traffic to a file** writes a pcap file that Wireshark opens. Tunely carries streams rather than packets, so the packets in it are made again from what was sent: contents, order and times are real, packet sizes and the app's own address are not. It stops at 200 MB.
- Most apps encrypt what they send. Tunely doesn't break that, so you see where it goes, when and how much, but not what it says. Only plain HTTP can be read. Some sites are known only by address, and the address of a site that the VPN server looks up isn't known.
- Nothing is recorded until you ask for it. The list holds the last 3,000 requests, in memory only.
- An app that is checked passes through Tunely, which takes some battery. A direct app still uses your own internet meanwhile, but may notice a VPN. **Show all requests live** leaves the direct ones out unless you ask for them too. With **Local network direct**, devices at home aren't shown while a VPN is connected.

### Connection per app
Tap an app under **Apps**, in **Reports** or on **Home**, or choose apps in a connection's settings under **Apps**. The graph on **Home** shows which way each app goes, the one used last first. Apps that are **VPN only**, **Wi-Fi only** or **Mobile data only** have a line of their own there, through a sign that opens their list, and the line is broken while they have no connection. For direct apps, whose traffic Tunely doesn't see, that needs **Usage access**.

- These connections run next to the chain, each connecting directly, and start and stop with the VPN.
- Under **Firewall**, an app can be kept to **Wi-Fi only** or **Mobile data only**, whichever way it goes. A connection has the same choice in its settings. If the two disagree, the app has no internet, and its sheet says why.
- While you are on the other network, V2Ray and SSH connections run a second time for such an app. Other kinds allow one sign-in at a time, so there the app waits until the phone is on its network. Mobile data stays on next to Wi-Fi only while something needs it.
- Every other app uses the connection started as VPN or, if you choose so, stays out of it.
- Blocking an app, and keeping it to one network, also hold without a VPN: see **Firewall**.
- Tunely recognizes the Iranian apps on the phone and sends them direct from the start, also those that you install later: see [Groups of apps](#groups-of-apps). Browsers, and other apps for Telegram, are left out.
- A page that an app shows inside itself goes the app's way. One that it opens in the browser is the browser's traffic and goes the browser's way.
- If an app's connection is down, its traffic is refused rather than sent another way.
- DNS, the rules and "Local network direct" apply to all apps in the VPN alike, except those using Keyhan.

### Rules
Under **Firewall → Rules**, add a list of your own, with IP addresses, ranges such as `10.20.0.0/16` and sites such as `company.com`, or pick a country or a service. Then choose where it goes while the VPN is on: **direct**, the **VPN connection**, **a connection of its own**, or nowhere (**blocked**). The one rule there from the start sends Iran direct: the known Iranian sites, under `.ir` and outside it, and the addresses in Iran. Other `.ir` sites, which may be hosted abroad, are not part of it. A second switch, **Every .ir site**, is for all of `.ir`: turn it on to send that direct too, or anywhere else.

- A rule's connection starts and stops with the VPN and runs next to the chain, connecting directly. If it is down, its sites are refused rather than sent another way.
- If two rules match, your own lists win over the others, and in them the narrowest range or longest name. A service wins over `.ir` sites, those win over a country, and the narrower service wins (YouTube over Google).
- **Change the order** turns the rules into one list that you drag by the handles: the first rule that is about something decides, also between two lists of your own. Blocked apps, tunnels, and rules for single sites and ports always come first. **Usual order** brings the parts back.
- Every rule can be deleted. On Android, tap it first; on a computer, use the bin at the end of its line.
- A list with IP ranges also holds for sites whose address is in them. A range of a local network, such as `192.168.5.0/24`, can go through a VPN too: that is how to reach a company's network.
- Iran, China and Russia have lists of their sites. Other countries are known by their domain ending, such as `.tr`, and by address. Addresses are only known when the DNS server is one of your own, so with DNS at the far end, their sites under names like `.com` are missed.
- A site asked for by its address, by a browser with a DNS server of its own for example, is known by the name in its first TLS message.
- With a DNS server of your own, names of sites that go direct are looked up on the phone's network, because some Iranian sites can only be found inside Iran. For the same reason, names of Iranian sites that a rule sends through a connection are looked up at its far end.
- Iran's list ships with the app. The others are downloaded when you add the rule. All update weekly by themselves, through the running chain if there is one.

Iranian apps are known by their package name: it starts with `ir.`, is an Iranian domain backwards, or is in [arman-org/android-direct-apps](https://github.com/arman-org/android-direct-apps), a list that is downloaded weekly.

Iran's domains come from [bootmortis/iran-hosted-domains](https://github.com/bootmortis/iran-hosted-domains), other domains from [v2fly/domain-list-community](https://github.com/v2fly/domain-list-community), and addresses from [Loyalsoldier/geoip](https://github.com/Loyalsoldier/geoip).

### Private addresses
Two rules under **Firewall → Rules** are about 10.x, 172.16–31.x and 192.168.x. Each has a switch, and your own lists win over both.

- **Networks behind your VPNs** sends the private network of a connected VPN through that VPN. If its gateway is 192.168.1.1, then 192.168.1.13 opens through it, even if your Wi-Fi uses the same addresses. To reach your own router or printer on such a Wi-Fi, turn it off, or add a list with that one address that goes direct.
- The networks are those that the server tells of, its DNS servers, and the 256 addresses around your address in the VPN and around its gateway. V2Ray, SSH and Keyhan don't tell theirs. For V2Ray and SSH, add a list with the range and choose the connection.
- **Local network** sends all other private addresses direct. Turned off, they go the way of everything else. A computer still reaches the network that it is on directly.

### Connect a VPN only for its networks
A VPN can be on without being your main VPN. Only the private networks behind it go through it, and everything else stays as it is, with or without another VPN.

- **Android:** open the connection and press **Connect only for its networks**. **Computers:** choose the same in the connection's **More** menu. It turns the firewall on, which brings the traffic to Tunely.
- Once it is connected, its page shows the networks that go through it, such as 192.168.1.0/24. So does the rule **Networks behind your VPNs**.
- **Home** shows it as a way of its own, with these networks. If no app uses it, it says so. A tap opens its page.
- If a range is missing, or the server tells of none, as with V2Ray and SSH, add a list with the range under **Firewall → Rules** and choose this connection.
- Without a main VPN, only addresses work this way. Names that only the company's own DNS server knows don't open, and site names in your lists wait for a main VPN.
- **Stop**, on its page, ends it. Disconnecting the main VPN leaves it on. After a restart of the phone it comes back if it has **Start on boot**.
- Apps that you send direct stay outside, so they don't reach these networks.
- Keyhan can't run this way.

### Local network direct, casting and Android Auto
- 10.x, 172.16–31.x, 192.168.x, link-local and multicast addresses are left out of the VPN's routes, except the networks behind a VPN. The switch in **Settings** is the same as that of the **Local network** rule.
- Wireless display, casting and file sharing over Wi-Fi (Samsung, Xiaomi, Oppo, Vivo, Huawei and others) stay outside the VPN too, unless you choose another way for one of them. Tapping such an app says so.
- Google Cast and Quick Share run inside Google Play services, which stays in the VPN but may use the Wi-Fi network when it asks for it. Android allows that for all apps or none, so while this is on, any app that asks for a specific network can go around the VPN. Turn it off to forbid that.
- **Android Auto works with the VPN on.** Android Auto itself always stays out of the VPN, because it can't reach the car from inside one. Maps, music and other apps on the car's screen still use the VPN. If Android's own "Block connections without VPN" is on for Tunely, turn it off: it cuts off every app outside the VPN.

### DNS
The **DNS** page has the server, the latest requests and the ad blocker, on all systems.

By default the far end of the chain resolves names while a VPN is connected. You can use your own servers instead, asked **through the VPN**, **through the first connection only**, or **directly** from the network beside it.

| Kind | Example |
| --- | --- |
| Plain DNS | `1.1.1.1`, `tcp://1.1.1.1` |
| DNS over HTTPS | `https://1.1.1.1/dns-query` |
| DNS over TLS | `tls://8.8.8.8` |

- Servers are tried in order, and answers are cached for their TTL.
- A test on the same screen looks a name up with the settings you entered.
- **My DNS server without a VPN** asks them, directly, also while Tunely is on without a VPN connection, as the [Intra](https://github.com/Jigsaw-Code/Intra) app does. Only names go through Tunely then, so it costs little battery. Otherwise the network's own DNS server is used. It is not used while some apps may only use the VPN, so that their names never go around it.
- **Open sites blocked by name** is Intra's other trick, for networks that read the site's name in the first TLS message. A site that doesn't answer is opened once more, with that message in two TLS records, cut inside the name. All traffic has to pass through Tunely for it, which takes more battery. It doesn't help against filters that put the records together, or that block addresses.
- **Requests** lists the last 500 names that were looked up, with the server, the time it took and the blocked ones. A name can be blocked or allowed there. The list is only kept in memory. While the far end of the chain resolves names, few of them are seen.
- Quad9 takes DoH only over HTTP/2, which Tunely doesn't speak, so use its DoT.
- A connection can have DNS settings of its own, which apply while it holds the VPN.

### Ad blocker
**DNS → Ad blocker** blocks the names that ads and trackers come from, for all apps.

- Without a VPN connection, only the names that apps look up go through Tunely, so it costs little battery. If the firewall has apps to stop at the same time, all traffic has to go through Tunely, which costs more.
- It counts the requests and the blocked ones, and shows which names were blocked most. Names can be allowed there, and others blocked by hand.
- The lists are [HaGeZi's](https://github.com/hagezi/dns-blocklists) (GPL-3.0) and [PersianBlocker](https://github.com/MasterKia/PersianBlocker) (AGPL-3.0). They are downloaded when it is turned on, and every week.
- Ads that come from the same address as the rest of an app, as in YouTube, stay. So do ads in apps that go direct.
- With a host name set under Android's **Private DNS**, names don't come to Tunely. The page says so.

## Everyday tools

- **Test all** checks every connection directly from the phone and shows its delay or error. For V2Ray that is a real request through the server; for the others, signing in and closing.
- **Check IP** finds the address each connection comes out of and shows it with the country's flag. It asks Cloudflare (`1.1.1.1/cdn-cgi/trace`), then `api.country.is`, then `ipwho.is`.
- **Export and import** turns any connection into one `tunely://` link, or all of them into a file. Import also takes V2Ray and `wireguard://` links, base64 subscription lists, and the text of an `.ovpn` or WireGuard file. On Android, **Scan a QR code** under Add reads the same links with the camera, and subscriptions too. Exports include passwords and keys, so keep them private.
- **Quick Settings tile**, a logs screen, and light and dark themes.
- **New versions.** Tunely looks for one twice a day and tells you with a notification, on every system. On Android its **Download** button gets the APK, and Android then asks whether to install it.

## Always on

A foreground service holds the connections. They reconnect at once when the network changes, and otherwise retry after 2 seconds, then at longer gaps up to 60. A watchdog looks every 15 minutes in case Android killed the service, and connections with "Start on boot" return after a restart.

## Security

- Passwords and keys are encrypted with AES-256-GCM. The key is held in Android Keystore, and the data is left out of backups.
- An SSH server's host key is trusted on first use, and the connection is blocked if it changes. The same goes for a VPN server whose certificate you accepted.

## Keyhan Enterprise VPN

For people with a licence from their company. It is **off by default**: until you turn it on in **Settings → Keyhan VPN** it is hidden and nothing of it runs.

### Using Keyhan
Choose the `.usf` licence file, type its password, and connect. Codes the server asks for while signing in come up as a dialog.

- It runs for the whole phone, or next to V2Ray: connect V2Ray and turn the firewall on, then choose which apps use Keyhan.
- Those apps get Keyhan's own DNS and reach the company's private addresses. The rules for sites and the local network shortcut don't apply to them.
- Turning it off disconnects it and gives its apps back to the VPN. The licence stays saved.
- The licence and password are encrypted on the phone and never exported.
- If Keyhan's library doesn't run on a phone, only Keyhan is affected. If it crashes the app, Tunely starts again without it once, so V2Ray and SSH come back.
- It is only in builds that include Keyhan's libraries: see [Keyhan's libraries](development.md#keyhans-libraries).

## Server setup

You only need this for reverse tunnels that others can reach on the server. By default `sshd` opens them on the server's localhost only. In `/etc/ssh/sshd_config`:

```
GatewayPorts clientspecified
AllowTcpForwarding yes
ClientAliveInterval 30
ClientAliveCountMax 3
```

Restart it, and open the port in the firewall if it must be public:

```
sudo systemctl restart ssh
sudo ufw allow 8080/tcp
```

> [!NOTE]
> The `ClientAlive` lines matter. After the phone switches networks, the old session can hold port 8080 until the server drops it. Tunely retries until the port is free.

## Keep it alive on your phone

In Tunely's **Settings**:

1. Allow notifications.
2. Turn battery optimization off.
3. Allow autostart, on phones that have that setting (Xiaomi, Huawei, Oppo, Vivo, Samsung).

[dontkillmyapp.com](https://dontkillmyapp.com) has the steps for your phone.
