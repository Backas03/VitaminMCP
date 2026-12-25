#include <ApplicationServices/ApplicationServices.h>
#include <stdio.h>
#include <stdlib.h>

int main(int argc, char **argv) {
    size_t width = argc > 2 ? strtoul(argv[1], NULL, 10) : 1920;
    size_t height = argc > 2 ? strtoul(argv[2], NULL, 10) : 1080;
    CGDirectDisplayID display = CGMainDisplayID();
    printf("display before: %zux%zu\n", CGDisplayPixelsWide(display), CGDisplayPixelsHigh(display));

    CFArrayRef modes = CGDisplayCopyAllDisplayModes(display, NULL);
    CGDisplayModeRef chosen = NULL;
    printf("display offers:");
    for (CFIndex i = 0; modes != NULL && i < CFArrayGetCount(modes); i++) {
        CGDisplayModeRef mode = (CGDisplayModeRef) CFArrayGetValueAtIndex(modes, i);
        printf(" %zux%zu", CGDisplayModeGetWidth(mode), CGDisplayModeGetHeight(mode));
        if (CGDisplayModeGetWidth(mode) == width && CGDisplayModeGetHeight(mode) == height) {
            chosen = mode;
        }
    }
    printf("\n");
    if (chosen == NULL) {
        printf("display stays: %zux%zu is not offered\n", width, height);
        return 0;
    }

    CGDisplayConfigRef change;
    CGError result = CGBeginDisplayConfiguration(&change);
    if (result == kCGErrorSuccess) {
        CGConfigureDisplayWithDisplayMode(change, display, chosen, NULL);
        result = CGCompleteDisplayConfiguration(change, kCGConfigureForSession);
    }
    printf("display after: %zux%zu, result %d\n",
            CGDisplayPixelsWide(display), CGDisplayPixelsHigh(display), result);
    return 0;
}
