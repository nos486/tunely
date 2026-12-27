/*
 * What tunely-netstack.c needs of Linux on Windows: epoll from wepoll (wepoll/, unchanged), and the
 * POSIX names of what Winsock calls otherwise. Its functions report errors in WSAGetLastError, so each
 * is wrapped to have them in errno. A SOCKET always fits in an int: Windows gives out small numbers.
 */
#ifndef TUNELY_WINSOCK_H
#define TUNELY_WINSOCK_H

#include <winsock2.h>
#include <ws2tcpip.h>
#include <mstcpip.h>
#include <bcrypt.h>
#include <errno.h>
#include <stdint.h>

#include "wepoll/wepoll.h"

/* Its sockets here never block and there is no SIGPIPE. */
#define MSG_DONTWAIT 0
#define MSG_NOSIGNAL 0
#define EPOLL_CLOEXEC 0
#define SHUT_WR SD_SEND
#ifndef SIO_UDP_CONNRESET /* MinGW lacks it */
#define SIO_UDP_CONNRESET _WSAIOW (IOC_VENDOR, 12)
#endif

static inline int
ws_result (int n)
{
    if (n == SOCKET_ERROR) {
        int e = WSAGetLastError ();

        errno = e == WSAEWOULDBLOCK ? EWOULDBLOCK : e == WSAEINTR ? EINTR : e == WSAEADDRINUSE || e == WSAEACCES ? EADDRINUSE : e == WSAEMFILE ? EMFILE : EIO;
    }
    return n;
}

static inline int
quiet_socket (SOCKET s)
{
    u_long on = 1;
    BOOL off = FALSE;
    DWORD done;

    if (s == INVALID_SOCKET)
        return ws_result (SOCKET_ERROR);
    ioctlsocket (s, FIONBIO, &on);
    SetHandleInformation ((HANDLE)s, HANDLE_FLAG_INHERIT, 0);
    /* Or a datagram that nobody took ends the socket that sent it. Refused for TCP, which is fine. */
    WSAIoctl (s, SIO_UDP_CONNRESET, &off, sizeof (off), NULL, 0, &done, NULL, NULL);
    return (int)s;
}

static inline int
ws_accept (int fd)
{
    return quiet_socket (accept ((SOCKET)fd, NULL, NULL));
}

static inline int
ws_send (int fd, const void *buf, size_t len, int flags)
{
    return ws_result (send ((SOCKET)fd, buf, (int)len, flags));
}

static inline int
ws_recv (int fd, void *buf, size_t len, int flags)
{
    return ws_result (recv ((SOCKET)fd, buf, (int)len, flags));
}

static inline int
ws_sendto (int fd, const void *buf, size_t len, int flags, const struct sockaddr *to, int size)
{
    return ws_result (sendto ((SOCKET)fd, buf, (int)len, flags, to, size));
}

static inline int
ws_recvfrom (int fd, void *buf, size_t len, int flags, struct sockaddr *from, int *size)
{
    return ws_result (recvfrom ((SOCKET)fd, buf, (int)len, flags, from, size));
}

static inline int
ws_setsockopt (int fd, int level, int name, const void *value, int size)
{
    return ws_result (setsockopt ((SOCKET)fd, level, name, value, size));
}

/* Two UDP sockets on 127.0.0.1 that take packets only from each other. Windows has no socketpair. */
static inline int
ws_pair (int fds[2])
{
    SOCKET s[2] = { INVALID_SOCKET, INVALID_SOCKET };
    struct sockaddr_in at[2];
    int ok = 1;

    for (int i = 0; i < 2 && ok; i++) {
        int size = sizeof (at[i]);

        memset (&at[i], 0, sizeof (at[i]));
        at[i].sin_family = AF_INET;
        at[i].sin_addr.s_addr = htonl (INADDR_LOOPBACK);
        s[i] = socket (AF_INET, SOCK_DGRAM, 0);
        ok = s[i] != INVALID_SOCKET && !bind (s[i], (struct sockaddr *)&at[i], sizeof (at[i]))
             && !getsockname (s[i], (struct sockaddr *)&at[i], &size);
    }
    for (int i = 0; i < 2 && ok; i++)
        ok = !connect (s[i], (struct sockaddr *)&at[1 - i], sizeof (at[i]));
    if (!ok) {
        ws_result (SOCKET_ERROR);
        for (int i = 0; i < 2; i++)
            if (s[i] != INVALID_SOCKET)
                closesocket (s[i]);
        return -1;
    }
    for (int i = 0; i < 2; i++) {
        /* A full queue here loses what comes next without a word, and with 64 KB it is full all the time. */
        int size = 4 << 20;

        setsockopt (s[i], SOL_SOCKET, SO_RCVBUF, (const char *)&size, sizeof (size));
        fds[i] = quiet_socket (s[i]);
    }
    return 0;
}

static inline int
ws_epoll_create (int flags)
{
    HANDLE ep = epoll_create1 (flags);

    return ep ? (int)(intptr_t)ep : -1;
}

static inline int
ws_epoll_ctl (int ep, int op, int fd, struct epoll_event *ev)
{
    return epoll_ctl ((HANDLE)(intptr_t)ep, op, (SOCKET)fd, ev);
}

static inline int
ws_epoll_wait (int ep, struct epoll_event *out, int max, int timeout_ms)
{
    return epoll_wait ((HANDLE)(intptr_t)ep, out, max, timeout_ms);
}

static inline int
ws_epoll_close (int ep)
{
    return epoll_close ((HANDLE)(intptr_t)ep);
}

static inline unsigned int
ws_random (void)
{
    unsigned int v = 0;

    BCryptGenRandom (NULL, (PUCHAR)&v, sizeof (v), BCRYPT_USE_SYSTEM_PREFERRED_RNG);
    return v;
}

/* From here on the POSIX names mean these. */
#define close(fd) closesocket ((SOCKET)(fd))
#define read(fd, buf, len) ws_recv (fd, buf, len, 0)
#define write(fd, buf, len) ws_send (fd, buf, len, 0)
#define send ws_send
#define recv ws_recv
#define sendto ws_sendto
#define recvfrom ws_recvfrom
#define setsockopt ws_setsockopt
#define pipe ws_pair
#define epoll_create1 ws_epoll_create
#define epoll_ctl ws_epoll_ctl
#define epoll_wait ws_epoll_wait
#define epoll_close ws_epoll_close

#endif
