/* SPDX-License-Identifier: MIT */
/*
 * window <가로> <세로>: X11 창 하나에 GL 로 그린다. 게스트의 창은 zink 이 만든 Vulkan 의 스왑체인이다.
 *
 * 장마다 네 귀퉁이의 색을 돌려 그리고, X 서버가 받은 그림을 되읽어 견준다. 드라이버가 X 서버에 그림을 바로 넘기므로 서버가 그 꼴을 못 들이면
 * 검거나 옛 그림이 남는다.
 *
 * 잴 때마다 "HOLD <이름>" 을 찍고 줄 하나를 기다린다: 그동안 밖에서 메모리를 잰다 (test/guest-init.sh 의 stage_x11).
 * 끝난 값: 0 됐다, 2 그림이 틀렸다, 1 시험을 못 했다.
 */
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <xcb/xcb.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>

enum { FRAMES = 60 };

static EGLDisplay egl;
static EGLSurface target;
static GLint uniform_turn, uniform_size;

static xcb_connection_t *x;
static xcb_window_t x_window;

static void need(bool ok, const char *what)
{
	if (ok)
		return;
	printf("%s: EGL 0x%x, GL 0x%x\n", what, eglGetError(), glGetError());
	exit(1);
}

static void hold(const char *name)
{
	char line[16];

	glFinish();
	printf("HOLD %s\n", name);
	fflush(stdout);
	need(fgets(line, sizeof(line), stdin), "기다리기");
}

/* ---- 창 ---- */

static EGLDisplay open_server(void)
{
	int screen = 0;

	x = xcb_connect(NULL, &screen);
	need(!xcb_connection_has_error(x), "X 서버에 잇기");
	return eglGetPlatformDisplay(EGL_PLATFORM_XCB_EXT, x, NULL);
}

static EGLSurface open_window(EGLConfig config, int width, int height)
{
	const xcb_screen_t *screen = xcb_setup_roots_iterator(xcb_get_setup(x)).data;
	const uint32_t no_manager = 1; /* 창 관리자가 크기와 자리를 바꾸지 않게 */

	x_window = xcb_generate_id(x);
	xcb_create_window(x, XCB_COPY_FROM_PARENT, x_window, screen->root, 0, 0, (uint16_t)width, (uint16_t)height, 0,
			  XCB_WINDOW_CLASS_INPUT_OUTPUT, screen->root_visual, XCB_CW_OVERRIDE_REDIRECT, &no_manager);
	xcb_map_window(x, x_window);
	xcb_flush(x);
	return eglCreatePlatformWindowSurface(egl, config, &x_window, NULL);
}

/* 서버의 눈에 맞는 설정을 고른다 */
static EGLConfig choose_config(void)
{
	static const EGLint attribs[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
					  EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE };
	EGLConfig configs[64];
	EGLint count = 0, visual;

	need(eglChooseConfig(egl, attribs, configs, 64, &count) && count, "EGL 설정");
	for (int i = 0; i < count; i++) {
		eglGetConfigAttrib(egl, configs[i], EGL_NATIVE_VISUAL_ID, &visual);
		if ((uint32_t)visual == xcb_setup_roots_iterator(xcb_get_setup(x)).data->root_visual)
			return configs[i];
	}
	need(false, "X 서버의 눈에 맞는 설정");
	return NULL;
}

/* ---- 그리기 ---- */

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

static void prepare(void)
{
	static const GLfloat corners[] = { -1, -1, 3, -1, -1, 3 };
	const GLuint program = glCreateProgram();
	GLint ok;

	glAttachShader(program, shader(GL_VERTEX_SHADER, "attribute vec2 at; void main() { gl_Position = vec4(at, 0.0, 1.0); }"));
	/* 네 귀퉁이가 빨강, 초록, 파랑, 하양이고 turn 만큼 돌린다 */
	glAttachShader(program, shader(GL_FRAGMENT_SHADER,
		"precision highp float; uniform float turn; uniform vec2 size; void main() {"
		"vec2 half_ = step(size * 0.5, gl_FragCoord.xy); float at = mod(half_.x + half_.y * 2.0 + turn, 4.0);"
		"vec3 c = at < 0.5 ? vec3(1, 0, 0) : at < 1.5 ? vec3(0, 1, 0) : at < 2.5 ? vec3(0, 0, 1) : vec3(1);"
		"gl_FragColor = vec4(c, 1.0); }"));
	glBindAttribLocation(program, 0, "at");
	glLinkProgram(program);
	glGetProgramiv(program, GL_LINK_STATUS, &ok);
	need(ok, "프로그램");
	glUseProgram(program);
	uniform_turn = glGetUniformLocation(program, "turn");
	uniform_size = glGetUniformLocation(program, "size");
	glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, corners);
	glEnableVertexAttribArray(0);
}

static void frame(int width, int height, int turn)
{
	glViewport(0, 0, width, height);
	glUniform1f(uniform_turn, (float)(turn % 4));
	glUniform2f(uniform_size, (float)width, (float)height);
	glDrawArrays(GL_TRIANGLES, 0, 3);
	need(eglSwapBuffers(egl, target), "그림 내기");
}

static uint32_t server_pixel(int at_x, int at_y)
{
	xcb_get_image_reply_t *got = xcb_get_image_reply(x, xcb_get_image(x, XCB_IMAGE_FORMAT_Z_PIXMAP, x_window, (int16_t)at_x,
									   (int16_t)at_y, 1, 1, ~0u), NULL);
	uint32_t pixel = ~0u;

	if (got && xcb_get_image_data_length(got) >= 4)
		memcpy(&pixel, xcb_get_image_data(got), 4);
	free(got);
	return pixel & 0xffffff;
}

/* 낸 그림이 서버의 창에 그대로 보일 때까지. GL 은 아래에서, X 는 위에서 센다 */
static bool shown(int width, int height, int turn)
{
	static const uint32_t colors[] = { 0xff0000, 0x00ff00, 0x0000ff, 0xffffff };
	uint32_t got[4] = { 0 };

	for (int tries = 0; tries < 2000; tries++, usleep(5000)) {
		int right = 0;

		for (int i = 0; i < 4; i++) {
			got[i] = server_pixel(width * (i & 1 ? 3 : 1) / 4, height * (i & 2 ? 1 : 3) / 4);
			right += got[i] == colors[(i + turn) % 4];
		}
		if (right == 4)
			return true;
	}
	printf("장 %d 이 X 서버에 없다: %06x %06x %06x %06x\n", turn, got[0], got[1], got[2], got[3]);
	return false;
}

int main(int argc, char **argv)
{
	static const EGLint context_attribs[] = { EGL_CONTEXT_MAJOR_VERSION, 2, EGL_NONE };

	if (argc != 3)
		return 1;
	const int width = atoi(argv[1]), height = atoi(argv[2]);

	setvbuf(stdout, NULL, _IOLBF, 0);
	egl = open_server();
	need(eglInitialize(egl, NULL, NULL), "EGL 초기화");
	eglBindAPI(EGL_OPENGL_ES_API);

	const EGLConfig config = choose_config();
	const EGLContext context = eglCreateContext(egl, config, EGL_NO_CONTEXT, context_attribs);

	need(context != EGL_NO_CONTEXT && eglMakeCurrent(egl, EGL_NO_SURFACE, EGL_NO_SURFACE, context), "GL 컨텍스트");
	printf("그리는 것: %s\n", (const char *)glGetString(GL_RENDERER));
	prepare();
	hold("empty");

	target = open_window(config, width, height);
	need(target != EGL_NO_SURFACE && eglMakeCurrent(egl, target, target, context), "EGL 표면");
	eglSwapInterval(egl, 0);
	for (int i = 0; i < FRAMES; i++) {
		frame(width, height, i);
		if (!shown(width, height, i))
			return 2;
	}
	hold("shown");
	return 0;
}
