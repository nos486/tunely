# The part of Tunely's VPN that needs an administrator: a tunnel interface, its routes, and the DNS
# server of the Mac. Vpn.kt starts it with macOS's own password question, and talks to it through a
# pipe. It ends with Tunely, however that ends, and then puts everything back.
#
# Anyone could write to the pipe, so it only takes words it knows, IPv4 addresses and the paths or
# names of programs. The program it runs is its own copy, checked first, and the config is made here.
#
# A new tunnel takes over from the one before while that is still there, so nothing goes around both: their
# routes never have the same length, so that macOS keeps both and has one for every address all the time.
#
#   up <number> <names|servers> <routes 1-4> [address that stays outside | app=<1-9999>:<program> | card=<name> | net<0|1>=<address>/<bits>]...
#
# A program with app= comes to the proxy with that number as its login. A path that ends with / is all
# in that folder. Spaces are %20 and percent signs %25.
# With card=, all other programs go straight out over that network card, and only their DNS comes to the proxy.
# net0= and net1= are more routes, for a tunnel of the one turn and of the other.
#   down <number>
#   gates 0 [gate=<port>:<address>/<bits>:<gateway>:<DNS server>[,...]:<card>]...
#   quit
#
# Each gate is a proxy on 127.0.0.1 that leads out over that card by another gateway than the network's own. These are
# all that there should be: the others end. macOS has one table of routes for all programs, but its packet filter can
# send what programs of one group send to another gateway, so each gate is an Xray with a group of its own.
#
# It answers in $dir/status: <number> <up|down|failed> [why]
PATH=/usr/bin:/bin:/usr/sbin:/sbin
umask 022
dir=$1 app=$2 pipe=$3 program=$4 sum=$5 port=$6 dns=$7
shift 7
routes=("$@") # each a list for the config: "1.0.0.0/8","2.0.0.0/7". Four for one tunnel, then the same for the next
none=3 # the place of the one for a tunnel that has nothing to do
ip='[0-9]{1,3}(\.[0-9]{1,3}){3}'
key=State:/Network/Service/app.tunely.vpn

say() { printf '%s\n' "$*" > "$dir/status.new" && mv "$dir/status.new" "$dir/status"; }

# What an earlier run left, if it was killed.
for old in /var/run/tunely.*; do
    [ -d "$old" ] || continue
    kill -0 "${old##*.}" 2>/dev/null && [ "$old" != "$dir" ] && continue
    pkill -f "^$old/(gate[0-9]+/)?xray " 2>/dev/null
    rm -rf "$old"
done
mkdir "$dir" || exit 1
cat "$program" > "$dir/xray"
if [ "$(shasum -a 256 "$dir/xray" | cut -d' ' -f1)" != "$sum" ]; then
    say "0 failed Xray is not the one that came with Tunely"
    exit 1
fi
chmod 755 "$dir/xray"

pid= name= before= turn=1 mode= range= card= nets=("" "") outside=() apps=() router= number=0 wanted= starts=0 since=0

config() {
    local sniff= more= rules= extra= app n last= table= dns=front rest=front
    for app in ${apps[@]+"${apps[@]}"}; do
        n=${app%%:*}
        # They come in the order of their numbers.
        [ "$n" = "$last" ] || more="$more,{\"tag\":\"app$n\",\"protocol\":\"socks\",\"settings\":{\"servers\":[{\"address\":\"127.0.0.1\",\"port\":$port,\"users\":[{\"user\":\"$n\",\"pass\":\"-\"}]}]}}"
        last=$n
        table="$table  [\"${app#*:}\"] = \"app$n\","$'\n'
    done
    if [ -n "$card" ]; then
        rest=rest
        more="$more,{\"tag\":\"rest\",\"protocol\":\"freedom\",\"settings\":{\"finalRules\":[{\"action\":\"allow\"}]},\"streamSettings\":{\"sockopt\":{\"interface\":\"$card\"}}}"
    fi
    if [ "$mode" = names ]; then
        # Names get a stand-in address here, and the connection gets the name. So they are looked up at the other end.
        sniff=',"sniffing":{"enabled":true,"destOverride":["fakedns"],"metadataOnly":true}'
        more="$more"',{"tag":"dns","protocol":"dns","settings":{"rules":[{"action":"hijack","qType":"1,28"},{"action":"return","rCode":0}]}}'
        extra=',"fakedns":[{"ipPool":"100.64.0.0/10","poolSize":10000}],"dns":{"servers":["fakedns"],"queryStrategy":"UseIPv4"}'
        dns=dns
    fi
    rules="\"rules\":[{\"inboundTag\":[\"tun\"],\"port\":53,\"outboundTag\":\"$dns\"},{\"inboundTag\":[\"tun\"],\"outboundTag\":\"$rest\"}]"
    if [ -n "$table" ]; then
        # A rule for each app would look through all processes each time. This looks once for each connection: for
        # the program's name, its path, and then each folder that it is in, the innermost first.
        cat > "$dir/route$turn.lua" <<END
local xray = require("xray.router")
local apps = {
$table}
function HandleRoute(context, inbound, source, port)
  if port == 53 then return "$dns" end
  local _, name, path = xray.FindProcess(context)
  if not path or path == "" then return "$rest" end
  local to = apps[name] or apps[path]
  while not to and path ~= "" do
    path = string.match(path, "^(.*/)[^/]+/?\$") or ""
    to = apps[path]
  end
  return to or "$rest"
end
END
        rules="\"script\":\"$dir/route$turn.lua\""
    fi
    cat <<END
{"log":{"loglevel":"warning"},
 "inbounds":[{"tag":"tun","protocol":"tun","port":0,"settings":{"name":"$name","mtu":4064,"gateway":["198.18.0.$((5 + turn * 8))/29"],
  "autoSystemRoutingTable":[${routes[$((range + turn * 4))]}${nets[$turn]}]}$sniff}],
 "outbounds":[{"tag":"front","protocol":"socks","settings":{"servers":[{"address":"127.0.0.1","port":$port}]}}$more]$extra,
 "routing":{$rules}}
END
}

flush() {
    dscacheutil -flushcache
    killall -HUP mDNSResponder 2>/dev/null
}

# Keyhan's own small Linux can't be told to leave beside the tunnel, so its servers get a route.
keep_outside() {
    [ ${#outside[@]} -gt 0 ] || return
    local now
    now=$(printf 'show State:/Network/Global/IPv4\n' | scutil | awk '$1 == "Router" {print $3}')
    [ "$now" = "$router" ] && return
    let_in
    router=$now
    [ -n "$router" ] || return
    for ip in "${outside[@]}"; do route -n add -host "$ip" "$router" > /dev/null 2>&1; done
}

let_in() {
    [ -n "$router" ] && for ip in "${outside[@]}"; do route -n delete -host "$ip" "$router" > /dev/null 2>&1; done
    router=
}

# The routes that lead into the new interface.
led() { netstat -rn 2>/dev/null | awk -v n="$name" '$4 == n' | wc -l | tr -d ' '; }

# Next to the tunnel that is there, if one is, which ends once the new one has its routes.
start() {
    local n=60 i now last=-1 same=0 all
    before=$pid turn=$((1 - turn))
    while ifconfig "utun$n" > /dev/null 2>&1; do n=$((n + 1)); done
    name=utun$n
    config > "$dir/config$turn.json"
    all=$(tr ',' '\n' <<< "${routes[$((range + turn * 4))]}${nets[$turn]}" | grep -vc :)
    keep_outside
    rm -f "$dir/log"
    "$dir/xray" run -c "$dir/config$turn.json" > "$dir/log" 2>&1 < /dev/null 3>&- &
    pid=$!
    for ((i = 0; i < 100; i++)); do
        kill -0 "$pid" 2>/dev/null || break
        now=$(led)
        if [ "$now" = "$last" ]; then same=$((same + 1)); else same=0; fi
        last=$now
        # One may be missing because another VPN has the same.
        if [ "$same" -ge 1 ] && [ "$now" -ge "$all" ] || [ "$same" -ge 10 ] && [ "$now" -gt 0 ]; then
            if [ "$range" = $none ]; then
                printf 'remove %s/DNS\n' "$key" | scutil > /dev/null
            else
                printf 'd.init\nd.add ServerAddresses * %s\nd.add SupplementalMatchDomains * ""\nset %s/DNS\n' "$dns" "$key" | scutil > /dev/null
            fi
            finish "$before"
            before=
            flush
            return 0
        fi
        sleep 0.1
    done
    stop
    return 1
}

finish() {
    [ -n "$1" ] || return
    kill "$1" 2>/dev/null
    local i
    for ((i = 0; i < 20; i++)); do
        kill -0 "$1" 2>/dev/null || break
        sleep 0.1
    done
    # One that hangs does not listen.
    [ "$i" -lt 20 ] || kill -KILL "$1" 2>/dev/null
    wait "$1" 2>/dev/null
}

stop() {
    [ -n "$pid$before" ] || return
    printf 'remove %s/DNS\n' "$key" | scutil > /dev/null
    finish "$before"
    finish "$pid"
    before= pid=
    let_in
    flush
}

anchor=com.apple/tunely # /etc/pf.conf asks all that are under com.apple
first=21700 # the number of the first group. The gates have the ones after it
gates=() gate_pids=() pf=

gate_config() {
    local servers=\"${4//,/\",\"}\"
    cat <<END
{"log":{"loglevel":"warning"},"dns":{"servers":[$servers],"queryStrategy":"UseIPv4"},
 "inbounds":[{"listen":"127.0.0.1","port":$1,"protocol":"socks","settings":{"udp":true}}],
 "outbounds":[{"tag":"outside","protocol":"freedom","sendThrough":"$2","settings":{"finalRules":[{"action":"allow"}]},
  "streamSettings":{"sockopt":{"domainStrategy":"UseIPv4","interface":"$5"}}}]}
END
}

gate_rules() {
    local i port address bits gateway servers card
    for i in ${gates[@]+"${!gates[@]}"}; do
        IFS=:/ read -r port address bits gateway servers card <<< "${gates[$i]}"
        echo "pass out quick on $card route-to ($card $gateway) inet proto { tcp udp } from any to ! $address/$bits group $((first + i)) keep state"
    done
}

# The packet filter does what the gates need: it is on, asks our rules, and has one for TCP and one for UDP of each.
gates_hold() {
    pfctl -s info 2>/dev/null | grep -q 'Status: Enabled' && pfctl -sr 2>/dev/null | grep -q 'anchor "com.apple/\*"' &&
        [ "$(pfctl -a $anchor -sr 2>/dev/null | grep -c route-to)" = $((2 * ${#gates[@]})) ]
}

end_gates() {
    local i
    for i in ${gate_pids[@]+"${gate_pids[@]}"}; do finish "$i"; done
    gate_pids=()
}

begin_gates() {
    local i port address bits gateway servers card
    gate_rules | pfctl -a $anchor -f - 2>/dev/null
    [ -n "$pf" ] || pf=$(pfctl -E 2>&1 | awk '/^Token/ {print $3}')
    # Without its rule, an app would go by the usual gateway. So it doesn't go at all.
    gates_hold || return
    for i in "${!gates[@]}"; do
        IFS=:/ read -r port address bits gateway servers card <<< "${gates[$i]}"
        # A program that is marked so has that group, whoever starts it.
        if [ ! -e "$dir/gate$i/xray" ]; then
            mkdir -p "$dir/gate$i" && cp "$dir/xray" "$dir/gate$i/xray" && chgrp $((first + i)) "$dir/gate$i/xray" && chmod 2755 "$dir/gate$i/xray" || continue
        fi
        gate_config "$port" "$address" "$bits" "$servers" "$card" > "$dir/gate$i/config.json"
        "$dir/gate$i/xray" run -c "$dir/gate$i/config.json" > "$dir/gate$i/log" 2>&1 < /dev/null 3>&- &
        gate_pids[$i]=$!
    done
}

# Now and then: someone else may have changed the packet filter, or one has ended by itself.
look_at_gates() {
    [ ${#gates[@]} -gt 0 ] || return
    local i all=yes
    for i in "${!gates[@]}"; do
        [ -n "${gate_pids[$i]}" ] && kill -0 "${gate_pids[$i]}" 2>/dev/null || all=
    done
    [ -n "$all" ] && gates_hold && return
    end_gates
    begin_gates
}

drop_gates() {
    end_gates
    gates=()
    [ -n "$pf" ] || return
    pfctl -a $anchor -F rules > /dev/null 2>&1
    pfctl -X "$pf" > /dev/null 2>&1
    pf=
}

try() {
    starts=$((starts + 1)) since=$SECONDS
    if start; then say "$number up $name"; else say "$number failed $(tail -1 "$dir/log" | cut -c1-300)"; fi
}

trap 'drop_gates; stop; rm -rf "$dir"' EXIT
trap 'exit 0' TERM INT HUP
exec 3<> "$pipe" || exit 1
say "0 down"

while kill -0 "$app" 2>/dev/null; do
    if ! IFS= read -r -t 2 -u 3 line; then
        look_at_gates
        [ -n "$wanted" ] || continue
        if ! kill -0 "$pid" 2>/dev/null; then
            # It ended by itself: again, but not forever if it never stays.
            finish "$pid"
            pid=
            [ $((SECONDS - since)) -ge 60 ] && starts=0
            if [ $starts -lt 20 ]; then
                try
            else
                wanted=
                say "$number failed The VPN's interface keeps ending: $(tail -1 "$dir/log" | cut -c1-300)"
            fi
        else
            keep_outside
        fi
        continue
    fi
    read -r -a words <<< "$line"
    case "${words[1]}" in ''|*[!0-9]*) [ "${words[0]}" = quit ] && break; continue ;; esac
    case "${words[0]}" in
        up)
            case "${words[2]}" in names|servers) ;; *) continue ;; esac
            case "${words[3]}" in [1-4]) ;; *) continue ;; esac
            let_in
            number=${words[1]} mode=${words[2]} range=$((words[3] - 1)) card= nets=("" "") outside=() apps=() starts=0 wanted=yes
            for word in "${words[@]:4}"; do
                if [[ $word =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]]; then
                    outside+=("$word")
                elif [[ $word =~ ^card=[a-z]+[0-9]+$ ]]; then
                    card=${word#card=}
                elif [[ $word =~ ^net([01])=([0-9]{1,3}(\.[0-9]{1,3}){3}/[0-9]{1,2})$ ]]; then
                    nets[${BASH_REMATCH[1]}]+=",\"${BASH_REMATCH[2]}\""
                elif [[ $word =~ ^app=[1-9][0-9]{0,3}:([A-Za-z0-9._-]+|/.*)$ ]]; then
                    word=${word#app=} word=${word//\%20/ } word=${word//\%25/%}
                    # Nothing that could end a string in the config.
                    case "$word" in *[\"\\]* | *[[:cntrl:]]*) ;; *) apps+=("$word") ;; esac
                fi
            done
            try
            ;;
        gates)
            drop_gates
            for word in "${words[@]:2}"; do
                [[ $word =~ ^gate=[0-9]{4,5}:$ip/[0-9]{1,2}:$ip:$ip(,$ip)*:[a-z]+[0-9]+$ ]] && [ ${#gates[@]} -lt 50 ] && gates+=("${word#gate=}")
            done
            [ ${#gates[@]} -eq 0 ] || begin_gates
            ;;
        down)
            number=${words[1]} wanted=
            stop
            say "$number down"
            ;;
    esac
done
