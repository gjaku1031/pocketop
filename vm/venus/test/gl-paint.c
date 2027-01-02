/* SPDX-License-Identifier: MIT */
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <gbm.h>
#include <drm_fourcc.h>
#define EGL_EGLEXT_PROTOTYPES
#define GL_GLEXT_PROTOTYPES
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>

#include "gl-paint.h"

static struct gbm_device *gbm;
static EGLDisplay display;
static GLint uniform_n;
static PFNEGLCREATEIMAGEKHRPROC create_image;
static PFNEGLDESTROYIMAGEKHRPROC destroy_image;
static PFNEGLCREATESYNCKHRPROC create_sync;
static PFNEGLDESTROYSYNCKHRPROC destroy_sync;
static PFNEGLDUPNATIVEFENCEFDANDROIDPROC dup_fence;
static PFNGLEGLIMAGETARGETTEXTURE2DOESPROC image_target;

static void need(int ok, const char *what)
{
	if (ok)
		return;
	printf("PT|%s|FAIL|%s: EGL 0x%x, GL 0x%x\n", getenv("PT_STEP") ? getenv("PT_STEP") : "gl", what, eglGetError(),
	       glGetError());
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

void gl_open(int fd)
{
	static const EGLint attribs[] = { EGL_CONTEXT_MAJOR_VERSION, 2, EGL_NONE };
	static const GLfloat corners[] = { -1, -1, 3, -1, -1, 3 };
	EGLContext context;
	GLint ok;

	gbm = gbm_create_device(fd);
	need(gbm != NULL, "GBM 장치");
	display = eglGetPlatformDisplay(EGL_PLATFORM_GBM_KHR, gbm, NULL);
	need(eglInitialize(display, NULL, NULL), "EGL 초기화");
	eglBindAPI(EGL_OPENGL_ES_API);
	context = eglCreateContext(display, EGL_NO_CONFIG_KHR, EGL_NO_CONTEXT, attribs);
	need(eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, context), "GL 컨텍스트");
	create_image = (PFNEGLCREATEIMAGEKHRPROC)eglGetProcAddress("eglCreateImageKHR");
	destroy_image = (PFNEGLDESTROYIMAGEKHRPROC)eglGetProcAddress("eglDestroyImageKHR");
	create_sync = (PFNEGLCREATESYNCKHRPROC)eglGetProcAddress("eglCreateSyncKHR");
	destroy_sync = (PFNEGLDESTROYSYNCKHRPROC)eglGetProcAddress("eglDestroySyncKHR");
	dup_fence = (PFNEGLDUPNATIVEFENCEFDANDROIDPROC)eglGetProcAddress("eglDupNativeFenceFDANDROID");
	image_target = (PFNGLEGLIMAGETARGETTEXTURE2DOESPROC)eglGetProcAddress("glEGLImageTargetTexture2DOES");
	need(create_image && destroy_image && create_sync && destroy_sync && dup_fence && image_target, "EGL 확장");

	const GLuint program = glCreateProgram();
	glAttachShader(program, shader(GL_VERTEX_SHADER, "attribute vec2 at; void main() { gl_Position = vec4(at, 0.0, 1.0); }"));
	/* kmstest.c 의 무늬. gl_FragCoord 는 픽셀의 가운데라 0.5 를 뺀 정수다 */
	glAttachShader(program, shader(GL_FRAGMENT_SHADER,
		"precision highp float; uniform float n;"
		"void main() { vec2 p = floor(gl_FragCoord.xy);"
		"gl_FragColor = vec4(mod(p.x + n, 256.0), mod(p.y + 3.0 * n, 256.0), n, 255.0) / 255.0; }"));
	glBindAttribLocation(program, 0, "at");
	glLinkProgram(program);
	glGetProgramiv(program, GL_LINK_STATUS, &ok);
	need(ok, "프로그램");
	glUseProgram(program);
	uniform_n = glGetUniformLocation(program, "n");
	glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, corners);
	glEnableVertexAttribArray(0);
	printf("PT|%s|INFO|%s\n", getenv("PT_STEP") ? getenv("PT_STEP") : "gl", (const char *)glGetString(GL_RENDERER));
}

struct gl_buffer gl_buffer_create(uint32_t width, uint32_t height, uint32_t format)
{
	static const uint64_t modifiers[] = { DRM_FORMAT_MOD_LINEAR };
	struct gbm_bo *bo = gbm_bo_create_with_modifiers2(gbm, width, height, format, modifiers, 1,
							  GBM_BO_USE_RENDERING | GBM_BO_USE_SCANOUT);
	struct gl_buffer b;

	need(bo != NULL, "GBM 버퍼");
	b = (struct gl_buffer){
		.handle = gbm_bo_get_handle(bo).u32, .stride = gbm_bo_get_stride(bo), .offset = gbm_bo_get_offset(bo, 0),
		.modifier = gbm_bo_get_modifier(bo), .bo = bo,
	};
	const int fd = gbm_bo_get_fd(bo);
	const EGLint attribs[] = {
		EGL_WIDTH, (EGLint)width, EGL_HEIGHT, (EGLint)height, EGL_LINUX_DRM_FOURCC_EXT, (EGLint)format,
		EGL_DMA_BUF_PLANE0_FD_EXT, fd, EGL_DMA_BUF_PLANE0_OFFSET_EXT, (EGLint)b.offset,
		EGL_DMA_BUF_PLANE0_PITCH_EXT, (EGLint)b.stride,
		EGL_DMA_BUF_PLANE0_MODIFIER_LO_EXT, (EGLint)(b.modifier & 0xffffffff),
		EGL_DMA_BUF_PLANE0_MODIFIER_HI_EXT, (EGLint)(b.modifier >> 32), EGL_NONE,
	};
	const EGLImageKHR image = create_image(display, EGL_NO_CONTEXT, EGL_LINUX_DMA_BUF_EXT, NULL, attribs);

	need(image != EGL_NO_IMAGE_KHR, "dmabuf 들이기");
	b.image = image;
	close(fd);
	glGenTextures(1, &b.texture);
	glBindTexture(GL_TEXTURE_2D, b.texture);
	image_target(GL_TEXTURE_2D, image);
	glGenFramebuffers(1, &b.framebuffer);
	glBindFramebuffer(GL_FRAMEBUFFER, b.framebuffer);
	glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, b.texture, 0);
	need(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, "그릴 자리");
	return b;
}

void gl_buffer_destroy(const struct gl_buffer *b)
{
	glDeleteFramebuffers(1, &b->framebuffer);
	glDeleteTextures(1, &b->texture);
	destroy_image(display, b->image);
	gbm_bo_destroy(b->bo);
}

int gl_paint(const struct gl_buffer *b, uint32_t width, uint32_t height, uint8_t n)
{
	static const EGLint none[] = { EGL_SYNC_NATIVE_FENCE_FD_ANDROID, EGL_NO_NATIVE_FENCE_FD_ANDROID, EGL_NONE };
	EGLSyncKHR sync;
	int fd;

	glBindFramebuffer(GL_FRAMEBUFFER, b->framebuffer);
	glViewport(0, 0, (GLsizei)width, (GLsizei)height);
	glUniform1f(uniform_n, n);
	glDrawArrays(GL_TRIANGLES, 0, 3);
	sync = create_sync(display, EGL_SYNC_NATIVE_FENCE_ANDROID, none);
	need(sync != EGL_NO_SYNC_KHR, "울타리");
	glFlush();
	fd = dup_fence(display, sync);
	destroy_sync(display, sync);
	need(fd >= 0, "울타리의 fd");
	return fd;
}
