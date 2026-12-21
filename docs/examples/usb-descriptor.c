// Run with: shellcase-usb exec ID -- ./usb-descriptor
// Build with: cc usb-descriptor.c -o usb-descriptor -lusb-1.0
#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <libusb-1.0/libusb.h>

int main(void) {
    const char *value = getenv("SHELLCASE_USB_FD");
    char *end;
    errno = 0;
    long fd = value ? strtol(value, &end, 10) : -1;
    if (fd < 0 || fd > INT_MAX || errno || end == value || *end) {
        fputs("Use shellcase-usb exec ID -- ./usb-descriptor\n", stderr);
        return 2;
    }

    // Android has already opened the device. Do not enumerate the system USB bus.
    libusb_context *ctx = NULL;
    libusb_device_handle *handle = NULL;
    struct libusb_device_descriptor descriptor;
    int status = libusb_set_option(NULL, LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
    if (!status) status = libusb_init(&ctx);
    if (!status) status = libusb_wrap_sys_device(ctx, fd, &handle);
    if (!status) status = libusb_get_device_descriptor(libusb_get_device(handle), &descriptor);
    if (!status) printf("%04x:%04x\n", descriptor.idVendor, descriptor.idProduct);
    else fprintf(stderr, "libusb: %s\n", libusb_error_name(status));
    if (handle) libusb_close(handle);
    if (ctx) libusb_exit(ctx);
    return status ? 1 : 0;
}
