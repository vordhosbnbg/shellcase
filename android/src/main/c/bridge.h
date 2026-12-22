// Shared by the standalone Ubuntu clients.
#pragma once
#define _GNU_SOURCE
#include <errno.h>
#include <limits.h>
#include <poll.h>
#include <fcntl.h>
#include <stddef.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

static void fail(const char *message) {
    fprintf(stderr, "%s: %s\n", COMMAND, message);
    exit(1);
}

static void die(const char *operation) {
    perror(operation);
    exit(1);
}

static void usage(FILE *out);

static inline int number(const char *text, int min, int max) {
    char *end;
    errno = 0;
    long n = strtol(text, &end, 10);
    if (errno || text == end || *end || n < min || n > max) usage(stderr);
    return (int)n;
}

static int connect_host(const char *variable) {
    const char *name = getenv(variable);
    if (!name || !*name) fail("Bridge unavailable. Run inside Shellcase on a supported phone.");
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    size_t len = strlen(name);
    if (len >= sizeof(address.sun_path)) fail("Invalid bridge socket name.");
    memcpy(address.sun_path + 1, name, len); // Linux abstract namespace
    int sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (sock < 0) die("socket");
    if (connect(sock, (struct sockaddr *)&address, offsetof(struct sockaddr_un, sun_path) + 1 + len))
        die("connect to Shellcase bridge");
    return sock;
}

static void write_all(int fd, const void *data, size_t size) {
    const char *p = data;
    while (size) {
        ssize_t n = write(fd, p, size);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) die("write");
        p += n;
        size -= n;
    }
}

// Read only the status line so the first bytes of a serial reply are never lost.
static int response(int sock) {
    char line[256];
    union { struct cmsghdr align; char buf[CMSG_SPACE(sizeof(int))]; } control;
    struct iovec first = {line, 1};
    struct msghdr msg = {.msg_iov = &first, .msg_iovlen = 1,
                          .msg_control = control.buf, .msg_controllen = sizeof(control.buf)};
    if (recvmsg(sock, &msg, MSG_CMSG_CLOEXEC) != 1 || (msg.msg_flags & MSG_CTRUNC))
        fail("No response from Android. The bridge may be busy.");
    int fd = -1;
    struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg);
    if (cmsg && cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS &&
        cmsg->cmsg_len == CMSG_LEN(sizeof(fd))) memcpy(&fd, CMSG_DATA(cmsg), sizeof(fd));
    size_t i = 1;
    while (line[i-1] != '\n') {
        if (i == sizeof(line) || read(sock, line + i, 1) != 1) fail("Invalid bridge response.");
        i++;
    }
    line[i-1] = 0;
    if (strncmp(line, "ERR ", 4) == 0) fail(line + 4);
    if (strcmp(line, "OK")) fail("Invalid bridge response.");
    return fd;
}

enum stream_mode { REPLY, SERIAL, SUBSCRIBE };

static void stream(int sock, enum stream_mode mode) {
    struct pollfd fds[] = {{sock, POLLIN, 0}, {mode == SERIAL ? STDIN_FILENO : -1, POLLIN, 0}};
    char buf[4096];
    int wait = -1;
    for (;;) {
        int ready = poll(fds, 2, wait);
        if (ready < 0 && errno == EINTR) continue;
        if (ready < 0) die("poll");
        if (!ready) return;
        if (fds[0].revents) {
            ssize_t n = read(sock, buf, sizeof(buf));
            if (n < 0) die("bridge stream");
            if (!n) {
                if (mode == SERIAL) fail("Serial connection ended.");
                if (mode == SUBSCRIBE) fail("Subscription ended.");
                return;
            }
            write_all(STDOUT_FILENO, buf, n);
        }
        if (fds[1].revents) {
            ssize_t n = read(STDIN_FILENO, buf, sizeof(buf));
            if (n < 0) die("stdin");
            if (n) write_all(sock, buf, n);
            else {
                fds[1].fd = -1;
                wait = 1000;
            }
        }
    }
}
