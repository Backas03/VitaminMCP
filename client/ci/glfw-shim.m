#import <Cocoa/Cocoa.h>
#import <objc/runtime.h>

typedef id (*InitFormat)(id, SEL, const NSOpenGLPixelFormatAttribute *);

static InitFormat initFormat;

static id initWithoutAcceleration(id self, SEL name, const NSOpenGLPixelFormatAttribute *wanted) {
    return initFormat(self, name, wanted[0] == NSOpenGLPFAAccelerated ? wanted + 1 : wanted);
}

static NSRect keepFrame(id self, SEL name, NSRect frame, NSScreen *screen) {
    return frame;
}

__attribute__((constructor)) static void install(void) {
    Method format = class_getInstanceMethod([NSOpenGLPixelFormat class], @selector(initWithAttributes:));
    initFormat = (InitFormat) method_setImplementation(format, (IMP) initWithoutAcceleration);
    Method constrain = class_getInstanceMethod([NSWindow class], @selector(constrainFrameRect:toScreen:));
    method_setImplementation(constrain, (IMP) keepFrame);
}
