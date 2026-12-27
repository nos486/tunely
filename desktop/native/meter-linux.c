/*
 * What each program sends and receives through Tunely's tunnel: meter <interface> <seconds>
 *
 * Linux counts the bytes of a TCP socket, but not of a UDP one, and browsers use much of that. So
 * this looks at the headers of the packets on the tunnel, which is where all programs' traffic is,
 * and asks /proc whose port each came from. It has to run as root, and ends with its input.
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <ctype.h>
#include <dirent.h>
#include <errno.h>
#include <linux/if_ether.h>
#include <linux/if_packet.h>
#include <net/if.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#include "meter.h"

#define PORTS 65536
#define FIND_MS 200         /* new ports are looked up together, but before a short connection is over */
#define TRUST_MS 30000      /* a quiet UDP port may belong to another program by now */
#define TRIES 3

/* A local port, of TCP or UDP. */
typedef struct
{
    uint64_t in, out; /* not given to a program yet */
    int64_t seen;
    uint32_t pid; /* 0: not known */
    /* The connection it was last used for, as /proc has it: a program that uses another network card
     * can have the same port there. Of addresses only the last four bytes, which are all of IPv4. */
    uint32_t local, remote;
    uint16_t remote_port;
    uint8_t wanted, tries;
} Port;

static Port ports[2][PORTS];
static int wanted;

static int64_t
now_ms (void)
{
    struct timespec ts;

    clock_gettime (CLOCK_MONOTONIC, &ts);
    return (int64_t)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static void
give (Port *p, uint32_t pid)
{
    Count *c = count_find (pid);

    if (!c && pid == 0)
        c = count_add (0, "?");
    if (!c)
        return;
    c->in += p->in;
    c->out += p->out;
    p->in = p->out = 0;
}

static void
want (Port *p)
{
    p->pid = 0;
    p->tries = 0;
    if (!p->wanted)
        wanted++;
    p->wanted = 1;
}

static void
packet (const uint8_t *b, size_t have, uint64_t length, int out, int64_t now)
{
    size_t head;
    int protocol, port, first;
    uint32_t from, to;
    Port *p;

    if (have >= 20 && b[0] >> 4 == 4) {
        head = (b[0] & 15) * 4u;
        protocol = b[9];
        memcpy (&from, b + 12, 4);
        memcpy (&to, b + 16, 4);
        if ((b[6] & 0x1f) || b[7]) /* a later part of a packet has no ports */
            return;
    } else if (have >= 40 && b[0] >> 4 == 6) {
        head = 40;
        protocol = b[6];
        memcpy (&from, b + 20, 4);
        memcpy (&to, b + 36, 4);
    } else {
        return;
    }
    if ((protocol != IPPROTO_TCP && protocol != IPPROTO_UDP) || have < head + 14)
        return;
    b += head;
    port = out ? b[0] << 8 | b[1] : b[2] << 8 | b[3];
    p = &ports[protocol == IPPROTO_UDP][port];
    /* A new connection from the same port, or a port that was quiet for long. */
    first = protocol == IPPROTO_TCP ? out && (b[13] & 0x12) == 0x02 : now - p->seen > TRUST_MS;
    if (first || !p->seen) {
        p->local = out ? from : to;
        p->remote = out ? to : from;
        p->remote_port = (uint16_t)(out ? b[2] << 8 | b[3] : b[0] << 8 | b[1]);
    }
    if (first) {
        if (p->in + p->out)
            give (p, p->pid);
        want (p);
    }
    p->seen = now;
    if (out)
        p->out += length;
    else
        p->in += length;
    if (p->pid && count_find (p->pid))
        give (p, p->pid);
    else if (!p->pid && p->tries >= TRIES)
        give (p, 0);
    else if (!p->wanted)
        want (p);
}

typedef struct
{
    unsigned long inode;
    Port *port;
} Inode;

static int
by_inode (const void *a, const void *b)
{
    unsigned long x = ((const Inode *)a)->inode, y = ((const Inode *)b)->inode;

    return x < y ? -1 : x > y;
}

static size_t
read_sockets (const char *file, int udp, Inode *list, size_t count, size_t max)
{
    FILE *f = fopen (file, "r");
    char line[512];

    if (!f)
        return count;
    while (count < max && fgets (line, sizeof (line), f)) {
        char local[33], remote[33];
        unsigned int port, remote_port;
        unsigned long inode;
        uint32_t here, there;
        Port *p;

        if (sscanf (line, " %*d: %32[0-9A-F]:%x %32[0-9A-F]:%x %*x %*x:%*x %*x:%*x %*x %*u %*d %lu", local, &port, remote, &remote_port, &inode) != 5 ||
            port >= PORTS || !inode || !ports[udp][port].wanted || strlen (local) < 8 || strlen (remote) < 8)
            continue;
        p = &ports[udp][port];
        here = (uint32_t)strtoul (local + strlen (local) - 8, NULL, 16);
        there = (uint32_t)strtoul (remote + strlen (remote) - 8, NULL, 16);
        /* One of UDP often has no address, and sends to many. */
        if (udp ? here == p->local || !here : here == p->local && there == p->remote && remote_port == p->remote_port)
            list[count++] = (Inode){ inode, p };
    }
    fclose (f);
    return count;
}

/* Looks whose the wanted ports are. */
static void
find_programs (void)
{
    static Inode list[8192];
    size_t count = 0;
    DIR *all;
    struct dirent *e;

    count = read_sockets ("/proc/net/tcp", 0, list, count, 8192);
    count = read_sockets ("/proc/net/tcp6", 0, list, count, 8192);
    count = read_sockets ("/proc/net/udp", 1, list, count, 8192);
    count = read_sockets ("/proc/net/udp6", 1, list, count, 8192);
    qsort (list, count, sizeof (list[0]), by_inode);

    all = count ? opendir ("/proc") : NULL;
    while (all && (e = readdir (all))) {
        char path[300], to[4096];
        DIR *files;
        struct dirent *f;

        if (!isdigit ((unsigned char)e->d_name[0]))
            continue;
        snprintf (path, sizeof (path), "/proc/%s/fd", e->d_name);
        files = opendir (path);
        while (files && (f = readdir (files))) {
            ssize_t n = readlinkat (dirfd (files), f->d_name, to, sizeof (to) - 1);
            Inode key, *hit;

            if (n <= 0)
                continue;
            to[n] = 0;
            if (sscanf (to, "socket:[%lu]", &key.inode) != 1)
                continue;
            hit = bsearch (&key, list, count, sizeof (list[0]), by_inode);
            if (!hit || !hit->port->wanted)
                continue;
            uint32_t pid = (uint32_t)atoi (e->d_name);
            if (!count_find (pid)) {
                snprintf (path, sizeof (path), "/proc/%s/exe", e->d_name);
                n = readlink (path, to, sizeof (to) - 1);
                if (n <= 0)
                    continue;
                to[n] = 0;
                /* It was updated while it runs. */
                if (n > 10 && !strcmp (to + n - 10, " (deleted)"))
                    to[n - 10] = 0;
                count_add (pid, to);
            }
            hit->port->pid = pid;
            hit->port->wanted = 0;
            wanted--;
            give (hit->port, pid);
        }
        if (files)
            closedir (files);
    }
    if (all)
        closedir (all);

    for (int u = 0; u < 2 && wanted; u++)
        for (int i = 0; i < PORTS; i++) {
            Port *p = &ports[u][i];

            if (p->wanted && ++p->tries >= TRIES) {
                /* Nobody's: the packets of a container, or of a program that has ended. */
                give (p, 0);
                p->wanted = 0;
                wanted--;
            }
        }
}

static void
forget (Count *c)
{
    for (int u = 0; u < 2; u++)
        for (int i = 0; i < PORTS; i++)
            if (ports[u][i].pid == c->pid)
                ports[u][i].pid = 0;
}

/* A socket that sees the packets of interface name, or -1. */
static int
open_socket (const char *name, unsigned int *index)
{
    struct sockaddr_ll at = { .sll_family = AF_PACKET, .sll_protocol = htons (ETH_P_ALL) };
    int size = 4 << 20, fd;

    *index = if_nametoindex (name);
    if (!*index)
        return -1;
    fd = socket (AF_PACKET, SOCK_DGRAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (fd < 0)
        return -1;
    at.sll_ifindex = (int)*index;
    setsockopt (fd, SOL_SOCKET, SO_RCVBUFFORCE, &size, sizeof (size));
    if (bind (fd, (struct sockaddr *)&at, sizeof (at))) {
        close (fd);
        return -1;
    }
    return fd;
}

int
main (int argc, char **argv)
{
    int64_t every = argc == 3 ? atoi (argv[2]) * 1000LL : 0, next_tell, next_find = 0;
    unsigned int index = 0;
    int fd;

    if (every <= 0) {
        fprintf (stderr, "meter <interface> <seconds>\n");
        return 2;
    }
    fd = open_socket (argv[1], &index);
    if (fd < 0 && index) {
        perror ("meter");
        return 1;
    }
    next_tell = now_ms ();
    for (;;) {
        int64_t now = now_ms (), until = next_tell;
        struct pollfd wait[2] = { { .fd = 0, .events = POLLIN }, { .fd = fd, .events = POLLIN } };

        if (now >= next_tell) {
            for (Count *c = counts; c; c = c->next)
                c->gone = c->pid && kill ((pid_t)c->pid, 0) && errno == ESRCH;
            if (!count_tell (forget))
                return 0;
            next_tell = now + every;
            /* The tunnel was made again. */
            if (if_nametoindex (argv[1]) != index || fd < 0) {
                if (fd >= 0)
                    close (fd);
                fd = open_socket (argv[1], &index);
            }
            continue;
        }
        if (wanted && !next_find)
            next_find = now + FIND_MS;
        if (next_find && now >= next_find) {
            find_programs ();
            next_find = 0;
            continue;
        }
        if (next_find && next_find < until)
            until = next_find;
        if (poll (wait, 2, (int)(until - now)) < 0 && errno != EINTR)
            return 1;
        if (wait[0].revents) {
            char ignored[64];

            if (read (0, ignored, sizeof (ignored)) <= 0)
                return 0;
        }
        for (int i = 0; fd >= 0 && wait[1].revents && i < 4096; i++) {
            uint8_t head[128];
            struct sockaddr_ll from;
            socklen_t size = sizeof (from);
            ssize_t n = recvfrom (fd, head, sizeof (head), MSG_TRUNC, (struct sockaddr *)&from, &size);

            if (n < 0) {
                if (errno != EAGAIN && errno != EINTR) {
                    /* The tunnel is gone. The next look finds a new one. */
                    close (fd);
                    fd = -1;
                }
                break;
            }
            packet (head, (size_t)n < sizeof (head) ? (size_t)n : sizeof (head), (uint64_t)n, from.sll_pkttype == PACKET_OUTGOING, now);
        }
    }
}
