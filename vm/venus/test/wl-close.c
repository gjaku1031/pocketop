/* SPDX-License-Identifier: MIT */
/*
 * wl-close <횟수> [n]: Wayland 창에 GL 로 그리고, 마지막 장을 내자마자 창을 없애기를 되풀이한다.
 *
 * Qt 가 창을 닫는 차례다: eglSwapBuffers, eglDestroySurface, wl_surface.destroy. 그 뒤에 드라이버가 그 표면에 말하면 컴포지터가
 * 연결을 끊고 프로그램이 통째로 죽는다. 구멍이 둘 있었다 (docs/UPSTREAM.md U-30, U-31): 미뤄 둔 그림을 뒤늦게 내는 것과, 새 창의
 * 그림을 옛 표면에 내는 것. 뒤의 것은 새 wl_surface 가 옛 것과 같은 주소를 받아야 나므로, 창 둘에 하나는 그 주소가 나올 때까지
 * 표면을 만들어 고른다.
 * n 을 주면 드라이버가 표면을 감쌀 때 n번에 한 번 메모리가 모자란 척한다. 그 창은 그림이 안 나와도 되지만 프로그램은 살아야 한다.
 * 끝난 값: 0 다 닫았다, 2 컴포지터가 끊었다, 1 시험을 못 했다.
 */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <wayland-client.h>
#include <wayland-egl.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>

enum { WIDTH = 600, HEIGHT = 400, FRAMES = 3, TRIES = 64 };

static struct wl_display *display;
static struct wl_compositor *compositor;
static char when[64] = "창을 만들기 전에";
static int fail_every, wraps, failed;

/* libwayland 의 것을 가린다: 라이브러리도 프로그램의 것을 먼저 찾는다 */
void *wl_proxy_create_wrapper(void *proxy)
{
	static void *(*real)(void *);
	Dl_info from;

	if (!real)
		real = (void *(*)(void *))dlsym(RTLD_NEXT, "wl_proxy_create_wrapper");
	if (fail_every && !strcmp(wl_proxy_get_class(proxy), "wl_surface") &&
	    dladdr(__builtin_return_address(0), &from) && strstr(from.dli_fname, "libvulkan_virtio") && ++wraps % fail_every == 0) {
		failed++;
		errno = ENOMEM;
		return NULL;
	}
	return real(proxy);
}

static void global(void *data, struct wl_registry *registry, uint32_t name, const char *interface, uint32_t version)
{
	(void)data;
	(void)version;
	if (!strcmp(interface, wl_compositor_interface.name))
		compositor = wl_registry_bind(registry, name, &wl_compositor_interface, 4);
}

static void global_remove(void *data, struct wl_registry *registry, uint32_t name)
{
	(void)data;
	(void)registry;
	(void)name;
}

/* 컴포지터가 끊었으면 까닭을 적고 끝낸다 */
static void check_cut(void)
{
	const struct wl_interface *interface = NULL;
	uint32_t id = 0;
	const int error = wl_display_get_error(display);

	if (!error)
		return;
	const int code = (int)wl_display_get_protocol_error(display, &interface, &id);

	printf("%s 끊김: %s#%u, 값 %d (%s)\n", when, interface ? interface->name : "?", id, code, strerror(error));
	exit(2);
}

static void need(int ok, const char *what)
{
	if (ok)
		return;
	/* 뒤늦은 그림은 다음 창을 만드는 동안에 끊기도 한다. 그때는 EGL 이 먼저 실패한다 */
	check_cut();
	printf("%s: EGL 0x%x, GL 0x%x\n", what, eglGetError(), glGetError());
	exit(1);
}

static GLuint shader(GLenum type, const char *text)
{
	const GLuint s = glCreateShader(type);
	GLint ok;

	glShaderSource(s, 1, &text, NULL);
	glCompileShader(s);
	glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
	need(ok, "셰이더");
	return s;
}

/* 새 표면. old 를 주면 그 주소의 것을 찾는다. 찾는 동안 만든 나머지는 없앤다 */
static struct wl_surface *new_surface(uintptr_t old)
{
	struct wl_surface *made[TRIES];
	int n = 0;

	made[0] = wl_compositor_create_surface(compositor);
	while (old && (uintptr_t)made[n] != old && n + 1 < TRIES)
		made[++n] = wl_compositor_create_surface(compositor);
	for (int i = 0; i < n; i++)
		wl_surface_destroy(made[i]);
	return made[n];
}

int main(int argc, char **argv)
{
	static const struct wl_registry_listener listener = { global, global_remove };
	static const EGLint config_attribs[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
						 EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE };
	static const EGLint context_attribs[] = { EGL_CONTEXT_MAJOR_VERSION, 2, EGL_NONE };
	static const GLfloat corners[] = { -1, -1, 3, -1, -1, 3 };
	const int total = argc > 1 ? atoi(argv[1]) : 200;
	EGLConfig config;
	EGLint count = 0;
	GLint ok, uniform_n = 0;
	uintptr_t last = 0;
	int same = 0;

	fail_every = argc > 2 ? atoi(argv[2]) : 0;
	setvbuf(stdout, NULL, _IOLBF, 0);
	display = wl_display_connect(NULL);
	if (!display) {
		printf("컴포지터에 붙지 못함: %s\n", strerror(errno));
		return 1;
	}
	wl_registry_add_listener(wl_display_get_registry(display), &listener, NULL);
	wl_display_roundtrip(display);
	if (!compositor) {
		printf("wl_compositor 가 없음\n");
		return 1;
	}

	const EGLDisplay egl = eglGetPlatformDisplay(EGL_PLATFORM_WAYLAND_KHR, display, NULL);
	need(eglInitialize(egl, NULL, NULL), "EGL 초기화");
	eglBindAPI(EGL_OPENGL_ES_API);
	need(eglChooseConfig(egl, config_attribs, &config, 1, &count) && count, "EGL 설정");
	const EGLContext context = eglCreateContext(egl, config, EGL_NO_CONTEXT, context_attribs);
	need(context != EGL_NO_CONTEXT, "GL 컨텍스트");

	for (int n = 0; n < total; n++) {
		snprintf(when, sizeof(when), "창 %d개 가운데 %d번째에서", total, n + 1);
		struct wl_surface *surface = new_surface(n % 2 ? last : 0);
		struct wl_egl_window *window = wl_egl_window_create(surface, WIDTH, HEIGHT);
		const EGLSurface target = eglCreatePlatformWindowSurface(egl, config, window, NULL);

		same += (uintptr_t)surface == last;
		last = (uintptr_t)surface;
		need(target != EGL_NO_SURFACE && eglMakeCurrent(egl, target, target, context), "EGL 표면");
		/* Qt 와 같다: 박자는 프로그램이 스스로 맞추고 eglSwapBuffers 는 기다리지 않는다 */
		eglSwapInterval(egl, 0);
		if (n == 0) {
			const GLuint program = glCreateProgram();

			printf("그리는 것: %s\n", (const char *)glGetString(GL_RENDERER));
			glAttachShader(program, shader(GL_VERTEX_SHADER,
				"attribute vec2 at; void main() { gl_Position = vec4(at, 0.0, 1.0); }"));
			/* 한 장이 바로 끝나지 않게 한다: 내는 일이 그리기를 기다리는 동안에 창이 닫혀야 한다 */
			glAttachShader(program, shader(GL_FRAGMENT_SHADER,
				"precision highp float; uniform float n; void main() { vec2 p = gl_FragCoord.xy / 100.0;"
				"for (int i = 0; i < 24; i++) p = abs(fract(p * 1.3 + n) - 0.5) * 2.0;"
				"gl_FragColor = vec4(p, 0.5, 1.0); }"));
			glBindAttribLocation(program, 0, "at");
			glLinkProgram(program);
			glGetProgramiv(program, GL_LINK_STATUS, &ok);
			need(ok, "프로그램");
			glUseProgram(program);
			uniform_n = glGetUniformLocation(program, "n");
			glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, corners);
			glEnableVertexAttribArray(0);
		}
		glViewport(0, 0, WIDTH, HEIGHT);
		for (int i = 0; i < FRAMES; i++) {
			glUniform1f(uniform_n, n * 0.01f + i * 0.1f);
			glDrawArrays(GL_TRIANGLES, 0, 3);
			eglSwapBuffers(egl, target);
		}

		eglMakeCurrent(egl, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
		eglDestroySurface(egl, target);
		wl_egl_window_destroy(window);
		wl_surface_destroy(surface);
		wl_display_roundtrip(display);
		check_cut();
	}
	printf("창 %d개를 닫음, 앞 창과 같은 주소 %d개, 감싸기 실패 %d번\n", total, same, failed);
	return 0;
}
