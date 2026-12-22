// Ubuntu client for the app-private Android USB bridge.
#define COMMAND "shellcase-usb"
#include "bridge.h"

static void usage(FILE *out) {
    fprintf(out, "Usage: shellcase-usb list\n"
                 "       shellcase-usb probe ID\n"
                 "       shellcase-usb exec ID -- PROGRAM [ARG ...]\n"
                 "       shellcase-usb serial ID [--port N] [--baud RATE]\n"
                 "Share a device in Access > USB devices. Probe reads its device descriptor.\n"
                 "Exec passes the open descriptor as SHELLCASE_USB_FD.\n"
                 "Serial streams stdin/stdout at 115200 8N1 on port 0 by default.\n"
                 "After stdin EOF it waits one second for a reply.\n");
    exit(out == stdout ? 0 : 2);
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

    int sock = connect_host("SHELLCASE_USB_SOCKET");
    write_all(sock, request, strlen(request));
    int fd = response(sock);
    if (list || serial) {
        stream(sock, serial ? SERIAL : REPLY);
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
