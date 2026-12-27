/*
 * What each program sends and receives: meter <seconds>
 *
 * Windows tells of every piece of data on a socket, with its size and its process, to those who ask
 * its event tracing. This is where the Resource Monitor has it from too. It takes an administrator,
 * and ends with its input, so that the tracing never goes on without it.
 */
#include <winsock2.h>
#include <windows.h>
#include <evntcons.h>
#include <evntrace.h>
#include <fcntl.h>
#include <io.h>

#include "meter.h"

static const GUID kernel_network = { 0x7dd42a49, 0x5329, 0x4832, { 0x8d, 0xfd, 0x43, 0xd9, 0x79, 0x15, 0x3a, 0x88 } };
static const wchar_t session_name[] = L"Tunely traffic";
static CRITICAL_SECTION lock;

typedef struct
{
    EVENT_TRACE_PROPERTIES p;
    wchar_t name[64];
} Session;

/* Those of processes are all divisible by four, and AppMeter.kt reads none that is larger. */
#define NOBODY 0x7fffffffu

static Count *
process_of (uint32_t pid)
{
    Count *c = count_find (pid);
    wchar_t wide[4096];
    char path[8192] = "?";
    DWORD size = 4096;
    HANDLE h;

    if (c)
        return c;
    /* While this has a handle, Windows doesn't give the number to another process. */
    h = pid > 4 && pid != NOBODY ? OpenProcess (PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, FALSE, pid) : NULL;
    if (h && QueryFullProcessImageNameW (h, 0, wide, &size))
        WideCharToMultiByte (CP_UTF8, 0, wide, -1, path, sizeof (path), NULL, NULL);
    else if (pid <= 4)
        strcpy (path, "System");
    else if (pid != NOBODY) {
        /* It has ended already, or is kept secret. */
        if (h)
            CloseHandle (h);
        return process_of (NOBODY);
    }
    for (char *p = path; *p; p++)
        if (*p == '\\')
            *p = '/';
    c = count_add (pid, path);
    c->handle = h;
    return c;
}

static int
is_loopback (const uint8_t *a, int v6)
{
    static const uint8_t one[16] = { [15] = 1 };

    return v6 ? !memcmp (a, one, 16) : a[0] == 127;
}

static void WINAPI
on_event (PEVENT_RECORD e)
{
    const uint8_t *data = e->UserData;
    USHORT id = e->EventHeader.EventDescriptor.Id;
    /* Data of TCP: 10 sent, 11 received, and 26 and 27 over IPv6. Of UDP: 42, 43, 58 and 59. */
    int v6 = id == 26 || id == 27 || id == 58 || id == 59, sent = id == 10 || id == 26 || id == 42 || id == 58;
    uint32_t pid, size;
    Count *c;

    if (!IsEqualGUID (&e->EventHeader.ProviderId, &kernel_network))
        return;
    if (!(v6 || sent || id == 11 || id == 43) || e->UserDataLength < (v6 ? 40 : 16))
        return;
    memcpy (&pid, data, 4);
    memcpy (&size, data + 4, 4);
    if (is_loopback (data + 8, v6) || is_loopback (data + (v6 ? 24 : 12), v6))
        return;
    EnterCriticalSection (&lock);
    c = process_of (pid);
    if (c) {
        if (sent)
            c->out += size;
        else
            c->in += size;
    }
    LeaveCriticalSection (&lock);
}

static void
session_properties (Session *s)
{
    memset (s, 0, sizeof (*s));
    s->p.Wnode.BufferSize = sizeof (*s);
    s->p.Wnode.Flags = WNODE_FLAG_TRACED_GUID;
    s->p.Wnode.ClientContext = 1;
    s->p.LogFileMode = EVENT_TRACE_REAL_TIME_MODE;
    s->p.BufferSize = 64;
    s->p.FlushTimer = 1;
    s->p.LoggerNameOffset = offsetof (Session, name);
}

static void
session_stop (void)
{
    Session s;

    session_properties (&s);
    ControlTraceW (0, session_name, &s.p, EVENT_TRACE_CONTROL_STOP);
}

static DWORD WINAPI
listen_to_events (LPVOID handle)
{
    ProcessTrace ((TRACEHANDLE *)handle, 1, NULL, NULL);
    return 0;
}

static DWORD WINAPI
wait_for_end (LPVOID event)
{
    char ignored[64];
    DWORD n;

    while (ReadFile (GetStdHandle (STD_INPUT_HANDLE), ignored, sizeof (ignored), &n, NULL) && n)
        ;
    SetEvent (event);
    return 0;
}

static void
forget (Count *c)
{
    if (c->handle)
        CloseHandle (c->handle);
}

int
main (int argc, char **argv)
{
    int seconds = argc == 2 ? atoi (argv[1]) : 0;
    HANDLE end = CreateEventW (NULL, TRUE, FALSE, NULL);
    EVENT_TRACE_LOGFILEW log = { 0 };
    TRACEHANDLE session = 0, trace;
    Session s;
    ULONG error;

    if (seconds <= 0) {
        fprintf (stderr, "meter <seconds>\n");
        return 2;
    }
    _setmode (_fileno (stdout), _O_BINARY);
    InitializeCriticalSection (&lock);
    /* One that was killed leaves its session behind. */
    session_stop ();
    session_properties (&s);
    error = StartTraceW (&session, session_name, &s.p);
    if (!error)
        /* The keywords are those of IPv4 and IPv6. */
        error = EnableTraceEx2 (session, &kernel_network, EVENT_CONTROL_CODE_ENABLE_PROVIDER, TRACE_LEVEL_INFORMATION, 0x30, 0, 0, NULL);
    if (error) {
        fprintf (stderr, "meter: Windows' event tracing said %lu\n", error);
        session_stop ();
        return 1;
    }
    log.LoggerName = (wchar_t *)session_name;
    log.ProcessTraceMode = PROCESS_TRACE_MODE_REAL_TIME | PROCESS_TRACE_MODE_EVENT_RECORD;
    log.EventRecordCallback = on_event;
    trace = OpenTraceW (&log);
    if (trace == INVALID_PROCESSTRACE_HANDLE) {
        fprintf (stderr, "meter: the events can't be read: %lu\n", GetLastError ());
        session_stop ();
        return 1;
    }
    CloseHandle (CreateThread (NULL, 0, listen_to_events, &trace, 0, NULL));
    CloseHandle (CreateThread (NULL, 0, wait_for_end, end, 0, NULL));
    do {
        int heard;

        EnterCriticalSection (&lock);
        for (Count *c = counts; c; c = c->next)
            c->gone = c->handle && WaitForSingleObject (c->handle, 0) == WAIT_OBJECT_0;
        heard = count_tell (forget);
        LeaveCriticalSection (&lock);
        if (!heard)
            break;
    } while (WaitForSingleObject (end, (DWORD)seconds * 1000) == WAIT_TIMEOUT);
    session_stop ();
    return 0;
}
