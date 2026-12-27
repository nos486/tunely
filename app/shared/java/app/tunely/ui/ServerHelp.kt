package app.tunely.ui

internal const val SERVER_HELP_TEXT = "Remote forwards listen only on the server's localhost unless GatewayPorts allows more. " +
    "ClientAlive settings free the port quickly when this device changes network."

/** What a server of the user's own needs for port forwards. */
internal const val SERVER_HELP = """# /etc/ssh/sshd_config on the server
GatewayPorts clientspecified
AllowTcpForwarding yes
ClientAliveInterval 30
ClientAliveCountMax 3

# then
sudo systemctl restart ssh
sudo ufw allow 8080/tcp   # if the port must be public"""
