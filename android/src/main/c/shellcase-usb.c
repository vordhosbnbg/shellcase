// Ubuntu client for the app-private Android USB bridge.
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
    fprintf(stderr, "shellcase-usb: %s\n", message);
    exit(1);
}

static void die(const char *operation) {
    perror(operation);
    exit(1);
}

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-usb list\n"
                 "       shellcase-usb probe ID\n"
                 "       shellcase-usb exec ID -- PROGRAM [ARG ...]\n"
                 "       shellcase-usb serial ID [--port N] [--baud RATE]\n"
                 "Share a device in Tools > USB devices. Probe reads its device descriptor.\n"
                 "Exec passes the open descriptor as SHELLCASE_USB_FD.\n"
                 "Serial streams stdin/stdout at 115200 8N1 on port 0 by default.\n"
                 "After stdin EOF it waits one second for a reply.\n");
    exit(out == stdout ? 0 : 2);
}

static int number(const char *text, int min, int max) {
    char *end;
    errno = 0;
    long n = strtol(text, &end, 10);
    if (errno || text == end || *end || n < min || n > max) usage(stderr);
    return (int)n;
}

static int connect_host(void) {
    const char *name = getenv("SHELLCASE_USB_SOCKET");
    if (!name || !*name) fail("USB bridge unavailable. Run inside Shellcase with USB host support.");
    struct sockaddr_un address = {.sun_family = AF_UNIX};
    size_t len = strlen(name);
    if (len >= sizeof(address.sun_path)) fail("Invalid USB socket name.");
    memcpy(address.sun_path + 1, name, len); // Linux abstract namespace
    int sock = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (sock < 0) die("socket");
    if (connect(sock, (struct sockaddr *)&address, offsetof(struct sockaddr_un, sun_path) + 1 + len))
        die("connect to Shellcase USB bridge");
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
        if (i == sizeof(line) || read(sock, line + i, 1) != 1) fail("Invalid USB response.");
        i++;
    }
    line[i-1] = 0;
    if (strncmp(line, "ERR ", 4) == 0) fail(line + 4);
    if (strcmp(line, "OK")) fail("Invalid USB response.");
    return fd;
}

static void stream(int sock, int serial) {
    struct pollfd fds[] = {{sock, POLLIN, 0}, {serial ? STDIN_FILENO : -1, POLLIN, 0}};
    char buf[4096];
    int wait = -1;
    for (;;) {
        int ready = poll(fds, 2, wait);
        if (ready < 0 && errno == EINTR) continue;
        if (ready < 0) die("poll");
        if (!ready) return;
        if (fds[0].revents) {
            ssize_t n = read(sock, buf, sizeof(buf));
            if (n < 0) die("USB stream");
            if (!n) {
                if (serial) fail("Serial connection ended.");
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

int main(int argc, char **argv) {
    if (argc == 2 && (!strcmp(argv[1], "--help") || !strcmp(argv[1], "-h"))) usage(stdout);
    if (argc < 2) usage(stderr);
    int list = !strcmp(argv[1], "list"), serial = !strcmp(argv[1], "serial");
    int probe = !strcmp(argv[1], "probe"), execute = !strcmp(argv[1], "exec");
    char request[80];
    if (list && argc == 2) {
        strcpy(request, "LIST\n");
    } else if (serial && argc >= 3 && argc % 2 == 1) {
        int port = 0, baud = 115200;
        for (int i = 3; i < argc; i += 2) {
            if (!strcmp(argv[i], "--baud")) baud = number(argv[i+1], 1, 4000000);
            else if (!strcmp(argv[i], "--port")) port = number(argv[i+1], 0, INT_MAX);
            else usage(stderr);
        }
        snprintf(request, sizeof(request), "SERIAL %d %d %d\n", number(argv[2], 1, INT_MAX), port, baud);
    } else if ((probe && argc == 3) || (execute && argc >= 5 && !strcmp(argv[3], "--"))) {
        snprintf(request, sizeof(request), "OPEN %d\n", number(argv[2], 1, INT_MAX));
    } else usage(stderr);

    int sock = connect_host();
    write_all(sock, request, strlen(request));
    int fd = response(sock);
    if (list || serial) {
        stream(sock, serial);
    } else {
        close(sock);
        if (fd < 0) fail("Android did not send a USB descriptor.");
        if (probe) {
            // usbfs exposes cached descriptors. No interface claim, reset or control transfer.
            uint8_t d[18];
            ssize_t n = pread(fd, d, sizeof(d), 0);
            if (n < 0) die("read USB descriptor");
            if (n != sizeof(d) || d[0] != sizeof(d) || d[1] != 1) fail("Invalid USB device descriptor.");
            printf("USB %04x:%04x  class %02x  configurations %u\n",
                   d[8] | d[9] << 8, d[10] | d[11] << 8, d[4], d[17]);
        } else {
            char value[24];
            snprintf(value, sizeof(value), "%d", fd);
            if (setenv("SHELLCASE_USB_FD", value, 1)) die("setenv");
            if (fcntl(fd, F_SETFD, 0)) die("fcntl");
            execvp(argv[4], &argv[4]);
            die(argv[4]);
        }
    }
    return 0;
}
