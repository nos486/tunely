/*
 * What the two meters have in common: the counts of each process, and how they are told. Every so
 * many seconds a header and then a line for each process, "path.pid,received,sent", all since the
 * start, which is how nettop does it on a Mac (AppMeter.kt). Commas, percent signs and control
 * characters of a path are written as %2C. "?" is for what no process could be found for.
 */
#ifndef TUNELY_METER_H
#define TUNELY_METER_H

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

typedef struct Count
{
    struct Count *next;
    uint32_t pid;
    uint64_t in, out;
    void *handle; /* the system's own mark of the process, if it has one */
    int gone;
    char path[];
} Count;

static Count *counts;

static Count *
count_find (uint32_t pid)
{
    for (Count *c = counts; c; c = c->next)
        if (c->pid == pid && !c->gone)
            return c;
    return NULL;
}

static Count *
count_add (uint32_t pid, const char *path)
{
    Count *c = calloc (1, sizeof (*c) + strlen (path) + 1);

    if (!c)
        exit (1);
    c->pid = pid;
    strcpy (c->path, path);
    c->next = counts;
    counts = c;
    return c;
}

/* Tells all counts, then forgets the processes that have ended. Returns 0 once nobody listens. */
static int
count_tell (void (*forget) (Count *))
{
    printf (",bytes_in,bytes_out\n");
    for (Count **at = &counts; *at;) {
        Count *c = *at;

        for (const char *p = c->path; *p; p++) {
            if (*p == ',' || *p == '%' || (unsigned char)*p < 0x20)
                printf ("%%%02X", (unsigned char)*p);
            else
                putchar (*p);
        }
        printf (".%u,%llu,%llu\n", c->pid, (unsigned long long)c->in, (unsigned long long)c->out);
        if (c->gone) {
            *at = c->next;
            forget (c);
            free (c);
        } else {
            at = &c->next;
        }
    }
    return fflush (stdout) == 0;
}

#endif
