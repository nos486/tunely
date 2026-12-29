package app.tunely.ui

import androidx.compose.runtime.Composable
import app.tunely.data.Kind
import app.tunely.data.Profile

/** "V2Ray", "SOCKS5", "SSH", "Keyhan", "OpenVPN", "AnyConnect", "L2TP", "SSTP", "WireGuard", "IKEv2" or "FortiGate". */
fun Profile.kindLabel(): String = when (kind) {
    Kind.SSH -> "SSH"
    Kind.XRAY -> if (isSocks) "SOCKS5" else "V2Ray"
    Kind.KEYHAN -> "Keyhan"
    Kind.OPENVPN -> "OpenVPN"
    Kind.ANYCONNECT -> "AnyConnect"
    Kind.L2TP -> "L2TP"
    Kind.SSTP -> "SSTP"
    Kind.WIREGUARD -> "WireGuard"
    Kind.IKEV2 -> "IKEv2"
    Kind.FORTINET -> "FortiGate"
}

/** What a connection in the chain is for. */
@Composable
fun ModeChip(vpn: Boolean) = Tag(if (vpn) "VPN" else "On the way", tone = if (vpn) Tone.Solid else Tone.Accent)
