#include <OpenGL/gl3.h>
#include <dlfcn.h>
#include <stdio.h>

#define LOAD(type, name) __typeof__(type) name = (__typeof__(type)) dlsym(library, #name); \
    if (name == NULL) { fprintf(stderr, "missing %s\n", #name); return 1; }

typedef void (*ErrorCallback)(int, const char *);

static void report(int code, const char *text) {
    fprintf(stderr, "GLFW error %#x: %s\n", code, text);
}

int main(int argc, char **argv) {
    void *library = argc == 2 ? dlopen(argv[1], RTLD_NOW) : NULL;
    if (library == NULL) {
        fprintf(stderr, "cannot load GLFW: %s\n", dlerror());
        return 1;
    }
    LOAD(ErrorCallback (*)(ErrorCallback), glfwSetErrorCallback)
    LOAD(const char *(*)(void), glfwGetVersionString)
    LOAD(int (*)(void), glfwInit)
    LOAD(void (*)(void), glfwTerminate)
    LOAD(void (*)(int, int), glfwWindowHint)
    LOAD(void *(*)(int, int, const char *, void *, void *), glfwCreateWindow)
    LOAD(void (*)(void *), glfwMakeContextCurrent)
    LOAD(void (*)(void *, int *, int *), glfwGetFramebufferSize)

    printf("glfw: %s\n", glfwGetVersionString());
    glfwSetErrorCallback(report);
    if (!glfwInit()) {
        return 1;
    }
    const int contextMajor = 0x00022002;
    const int contextMinor = 0x00022003;
    const int forwardCompatible = 0x00022006;
    const int profile = 0x00022008;
    const int coreProfile = 0x00032001;
    glfwWindowHint(contextMajor, 3);
    glfwWindowHint(contextMinor, 3);
    glfwWindowHint(forwardCompatible, 1);
    glfwWindowHint(profile, coreProfile);
    void *window = glfwCreateWindow(1280, 720, "probe", NULL, NULL);
    if (window == NULL) {
        glfwTerminate();
        return 1;
    }
    glfwMakeContextCurrent(window);
    int width;
    int height;
    glfwGetFramebufferSize(window, &width, &height);
    printf("renderer: %s\nversion: %s\nframebuffer: %dx%d\n",
            glGetString(GL_RENDERER), glGetString(GL_VERSION), width, height);
    glfwTerminate();
    return width == 1280 && height == 720 ? 0 : 1;
}
