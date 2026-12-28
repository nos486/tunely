# Tunely for Windows and Linux

For 64-bit computers (x64): Windows 10 or newer, and Linux with glibc 2.35 or newer, such as Ubuntu 22.04 or Debian 12.

It is the [Mac app](../mac/README.md) with other parts below its window, so what that page says of connections, rules, reports and the firewall holds here too. Only Keyhan is missing: its library exists for ARM processors only.

| Folder | What it is |
| --- | --- |
| `app/` | What Windows and Linux need instead of macOS's own parts. The window and all else come from `../mac/app/src/main` |
| `native/` | A small program that counts what each app uses |

## Install it

- **Windows**: open `tunely-windows-x64.msi`. It isn't signed, so Windows may warn that it doesn't know the publisher: **More info**, then **Run anyway**.
- **Debian, Ubuntu, Mint**: `sudo apt install ./tunely-linux-x64.deb`
- **Other Linux**: unpack `tunely-linux-x64.tar.gz` and open `tunely/bin/tunely`.

On Linux, the VPN needs `pkexec` (polkit), which desktops have, and `ip`. Without it, Settings has the proxy instead: GNOME's or KDE's settings are changed, and programs that follow them use it.

## How the VPN works

```
programs → tunnel (Xray, as administrator) → DnsFront (rules, DNS) → the connection's proxy → Outside (Xray tied to the network card) → server
```

A tunnel takes an administrator. `Vpn.kt` starts Tunely's own program once more with `--helper`, and Windows (UAC) or Linux (`pkexec`) asks the user, once after each start of Tunely. `Helper.kt` is all that runs there. It connects back over 127.0.0.1, takes a few known words and the paths of apps, writes the config itself and runs only the programs next to it. When the connection ends, however Tunely ends, it puts everything back.

| | Windows | Linux |
| --- | --- | --- |
| Tunnel | Wintun, which comes with Xray | `/dev/net/tun` |
| DNS | The tunnel's own server. Xray keeps DNS to other networks closed meanwhile, with a filter that ends with it | `resolvectl` where systemd-resolved answers, or else a file mounted over `/etc/resolv.conf` |
| Internet speed | The card's counters (`GetIfEntry2`), shown in the tray | `/sys/class/net`, shown in the tray where the desktop has one |
| Which app uses how much | Windows' event tracing (ETW) | The tunnel's packets, and `/proc` |
| Key of the saved connections | Sealed for the user by Windows (DPAPI) | The keyring (`secret-tool`), or a file only the user can read |
| Saved data | `%LOCALAPPDATA%\Tunely` | `~/.local/share/tunely` |

An app that is kept to one network has an Xray of its own, tied to that card (`Exits.kt`). On Linux it can also leave by another gateway than the network's own. For that, `Helper.kt` runs the Xray, marks what it sends, and adds an `ip rule` and a table of routes for the mark, both numbered from 21700. They go when the firewall is turned off.

Windows has no such rules. There, `Hops.kt` makes each connection of such an app itself, after `Helper.kt` has made a route to that one address by the other gateway. The route goes 30 seconds after the last connection to it. Without it, no connection is made.

On Linux, apps from Flatpak and those that run in Python can't be told apart by their program, so rules for them don't work well.

## Build it

Each is built on its own system, with Java 21 and the submodules (`git submodule update --init --recursive`). It needs gcc: on Windows that of MinGW-w64, and Git for its bash.

```
./gradlew --configure-on-demand :desktop:run        # opens it
./gradlew --configure-on-demand :desktop:packages   # into desktop/app/build/dist
```

The **Windows and Linux apps** workflow does this for releases, or for a branch when it is run by hand, and tries the VPN and the installers for real. Its apps are on the run's page, under **Artifacts**.
