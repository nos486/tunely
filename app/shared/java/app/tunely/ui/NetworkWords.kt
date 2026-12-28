package app.tunely.ui

/*
 * Apps that are kept to one network of the device, as all systems word them. The networks come in this order: Wi-Fi,
 * mobile data, then what is plugged in.
 */

const val NETWORKS_TITLE = "Apps on one network only"
const val ANY_NETWORK = "Any network"
const val ONE_NETWORK_TITLE = "Over one network only"
const val GATEWAY_TITLE = "Gateway"

/** What a computer does with such an app, and Android doesn't. */
const val AROUND_NOTE = "around the VPN and with IPv4 only"

/** Under the networks. [around]: such apps don't use the VPN, as on a computer. */
fun networksNote(around: Boolean): String = (if (around) "They go $AROUND_NOTE, over" else "With the VPN or without it, they use") +
    " that network or none at all: while it is gone, they are blocked."

/** Android has no such setting for an app, whatever Tunely does with its traffic. */
const val NO_GATEWAY = "The network's own. Android sends all that apps send there, and only a rooted phone can change that. " +
    "If your other gateway has a proxy, SSH or a VPN server, add it as a connection and choose it below: this app then goes out by it."
