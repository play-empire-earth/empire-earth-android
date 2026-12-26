/* libgpu-probe.so: does the GPU driver really draw? Runs in the rootfs with the same environment as the game, before it.
 * Opens an X window through EGL as Wine does, draws a textured, blended, depth-tested scene with desktop OpenGL, and
 * compares the pixels both in the back buffer and on the X screen after the swap. Prints one line; exits 0 only when
 * a hardware renderer drew every sample correctly.
 * Built by build.sh. PROBE_ANY=1 also accepts a software renderer, to check the probe itself. */
#include <EGL/egl.h>
#include <EGL/eglext.h>
#define GL_GLEXT_PROTOTYPES
#include <GL/gl.h>
#include <GL/glext.h>
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#define SIZE 256
#define FRAMES 8

static int fail(const char *what, unsigned a, unsigned b) { printf("gpu-probe: FAIL %s %x %x\n", what, a, b); return 1; }
static int near(unsigned got, unsigned want) {
    for (int i = 0; i < 24; i += 8) if (abs((int)(got >> i & 255) - (int)(want >> i & 255)) > 9) return 0;
    return 1;
}
static void quad(float x0, float y0, float x1, float y1, float z) {
    glBegin(GL_TRIANGLE_STRIP);
    glTexCoord2f(0, 0); glVertex3f(x0, y0, z); glTexCoord2f(1, 0); glVertex3f(x1, y0, z);
    glTexCoord2f(0, 1); glVertex3f(x0, y1, z); glTexCoord2f(1, 1); glVertex3f(x1, y1, z);
    glEnd();
}

int main(void) {
    alarm(15);                                      /* a hung driver ends this process, whoever started it */
    Display *x = XOpenDisplay(NULL);
    if (!x) return fail("no X display", 0, 0);
    Window w = XCreateSimpleWindow(x, DefaultRootWindow(x), 0, 0, SIZE, SIZE, 0, 0, 0);
    XMapWindow(x, w); XSync(x, False);
    EGLDisplay d = eglGetPlatformDisplay(EGL_PLATFORM_X11_KHR, x, NULL);
    if (!eglInitialize(d, NULL, NULL) || !eglBindAPI(EGL_OPENGL_API)) return fail("EGL", eglGetError(), 0);
    const EGLint want[] = {EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_BIT, EGL_RED_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_NONE};
    EGLConfig config; EGLint n = 0;
    if (!eglChooseConfig(d, want, &config, 1, &n) || n < 1) return fail("config", eglGetError(), n);
    EGLSurface s = eglCreateWindowSurface(d, config, w, NULL);
    EGLContext c = eglCreateContext(d, config, EGL_NO_CONTEXT, NULL);
    if (!eglMakeCurrent(d, s, s, c)) return fail("context", eglGetError(), 0);
    const char *renderer = (const char *)glGetString(GL_RENDERER);
    if (!getenv("PROBE_ANY") && (!renderer || strstr(renderer, "llvmpipe") || strstr(renderer, "softpipe") || strstr(renderer, "lavapipe"))) {
        printf("gpu-probe: FAIL software renderer: %s\n", renderer ? renderer : "none"); return 1;
    }

    /* 16-bit texels like the game's: left half red, right half green. */
    unsigned short texels[16 * 16];
    for (int i = 0; i < 256; i++) texels[i] = i % 16 < 8 ? 0xf800 : 0x07e0;
    GLuint t; glGenTextures(1, &t); glBindTexture(GL_TEXTURE_2D, t);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST); glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGB, 16, 16, 0, GL_RGB, GL_UNSIGNED_SHORT_5_6_5, texels);
    glViewport(0, 0, SIZE, SIZE); glEnable(GL_DEPTH_TEST);
    for (int f = 0; f < FRAMES; f++) {
        const unsigned blue = f * 255 / (FRAMES - 1);
        glClearColor(0, 0, blue / 255.f, 1); glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_TEXTURE_2D); glColor4f(1, 1, 1, 1); quad(-.5f, -.5f, .5f, .5f, 0);
        glDisable(GL_TEXTURE_2D); glColor4f(1, 1, 1, 1); quad(-.5f, -.5f, .5f, .5f, .5f);           /* hidden by depth */
        glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glColor4f(1, 1, 1, .5f); quad(-.5f, 0, .5f, .5f, -.5f); glDisable(GL_BLEND);                /* upper half lightened */
        const struct { int x, y; unsigned rgb; } at[] = {
            {16, 16, blue}, {240, 240, blue}, {96, 96, 0xff0000}, {160, 96, 0x00ff00}, {96, 160, 0xff8080}, {160, 160, 0x80ff80}};
        for (int i = 0; i < 6; i++) {
            unsigned char p[4] = {0}; glReadPixels(at[i].x, at[i].y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, p);
            unsigned got = p[0] << 16 | p[1] << 8 | p[2];
            if (glGetError() || !near(got, at[i].rgb)) return fail("drawing", got, at[i].rgb);
        }
        if (!eglSwapBuffers(d, s)) return fail("swap", eglGetError(), 0);
        glFinish(); eglWaitGL(); XSync(x, False);
        /* The swap may reach the screen a little later. */
        for (int tries = 0, ok = 0; !ok; tries++) {
            XImage *im = XGetImage(x, w, 0, 0, SIZE, SIZE, AllPlanes, ZPixmap); unsigned got = 0; int i;
            for (i = 0; i < 6; i++) { got = XGetPixel(im, at[i].x, SIZE - 1 - at[i].y) & 0xffffff; if (!near(got, at[i].rgb)) break; }
            XDestroyImage(im); ok = i == 6;
            if (!ok && tries == 100) return fail("screen", got, at[i].rgb);
            if (!ok) { struct timespec z = {0, 5000000}; nanosleep(&z, NULL); }
        }
    }
    printf("gpu-probe: OK %s | %s\n", renderer, glGetString(GL_VERSION));
    return 0;
}
