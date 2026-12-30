// zink 의 스레드 문맥이 렌더 패스 정보를 밀려서 주는지 본다 (docs/FINDINGS.md F-191, docs/UPSTREAM.md U-26). 창 없이 돈다.
//
// Mesa 는 GL 명령을 기록하는 쪽과 실행하는 쪽을 스레드로 나누고, 패스마다 "스텐실을 쓰는가" 같은 정보를 순서대로 넘긴다.
// 한 그림에 그리고(1), 그 그림을 복사하고(2), 같은 그림에 이어 그리면(3) 기록 쪽만 한 칸 나아가 그 뒤의 패스들이 앞 패스의 정보를 받는다.
// 그 상태에서 Chrome(Skia)이 작은 도형을 모아 그리는 순서를 밟는다: 스텐실에 모양을 찍고(4) 스텐실이 0 이 아닌 곳을 흰색으로 덮는다(5).
// "스텐실 안 씀" 이라는 앞 패스의 정보를 받으면 스텐실이 붙지 않아 (5) 가 모두 통과하고, 모양 대신 꽉 찬 네모가 남는다.
//
// usage: zink-desync <횟수> <채움>
//   채움: 회차마다 (1) 앞에 그리기를 0~채움-1 번 더 넣는다. 명령 묶음의 경계가 그 순서의 아무 데나 오게 한다 (Mesa 26.2.4 에 남은 구멍은 이때만 보인다)
// 끝 코드: 0 = 모두 맞음, 1 = 하나라도 틀림, 2 = 못 돌림. 짓고 돌리는 것은 zink-desync.sh
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <stdio.h>
#include <stdlib.h>

enum { SCENE = 256, ATLAS = 512 };

static GLint rect_at, color_at;

// NDC 의 직사각형 하나를 회색 c 로
static void rect(float x0, float y0, float x1, float y1, float c) {
  glUniform4f(rect_at, x0, y0, x1, y1);
  glUniform4f(color_at, c, c, c, 1);
  glDrawArrays(GL_TRIANGLES, 0, 6);
}

static int context(void) {
  PFNEGLGETPLATFORMDISPLAYEXTPROC platform_display = (PFNEGLGETPLATFORMDISPLAYEXTPROC)eglGetProcAddress("eglGetPlatformDisplayEXT");
  if (!platform_display) return 0;
  EGLDisplay display = platform_display(EGL_PLATFORM_SURFACELESS_MESA, EGL_DEFAULT_DISPLAY, NULL);
  if (!eglInitialize(display, NULL, NULL) || !eglBindAPI(EGL_OPENGL_ES_API)) return 0;
  const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, 0, EGL_NONE}, es3[] = {EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE};
  EGLConfig config;
  EGLint n = 0;
  if (!eglChooseConfig(display, want, &config, 1, &n) || n < 1) return 0;
  return eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, eglCreateContext(display, config, EGL_NO_CONTEXT, es3));
}

static int program(void) {
  const char *vertex = "#version 300 es\n"
                       "uniform vec4 r;\n"
                       "void main() {\n"
                       "  vec2 p = vec2[6](vec2(0, 0), vec2(1, 0), vec2(0, 1), vec2(1, 0), vec2(0, 1), vec2(1, 1))[gl_VertexID];\n"
                       "  gl_Position = vec4(mix(r.xy, r.zw, p), 0, 1);\n"
                       "}";
  const char *fragment = "#version 300 es\n"
                         "precision mediump float;\n"
                         "uniform vec4 c;\n"
                         "out vec4 o;\n"
                         "void main() { o = c; }";
  GLuint v = glCreateShader(GL_VERTEX_SHADER), f = glCreateShader(GL_FRAGMENT_SHADER), p = glCreateProgram(), array;
  GLint ok = 0;
  glShaderSource(v, 1, &vertex, NULL);
  glCompileShader(v);
  glShaderSource(f, 1, &fragment, NULL);
  glCompileShader(f);
  glAttachShader(p, v);
  glAttachShader(p, f);
  glLinkProgram(p);
  glGetProgramiv(p, GL_LINK_STATUS, &ok);
  glUseProgram(p);
  rect_at = glGetUniformLocation(p, "r");
  color_at = glGetUniformLocation(p, "c");
  glGenVertexArrays(1, &array);
  glBindVertexArray(array);
  return ok;
}

// 색 텍스처 하나가 붙은 그리기 자리. *texture 에 그 텍스처
static GLuint target(GLenum format, int size, GLuint *texture) {
  GLuint fb;
  glGenTextures(1, texture);
  glBindTexture(GL_TEXTURE_2D, *texture);
  glTexStorage2D(GL_TEXTURE_2D, 1, format, size, size);
  glGenFramebuffers(1, &fb);
  glBindFramebuffer(GL_FRAMEBUFFER, fb);
  glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *texture, 0);
  glClear(GL_COLOR_BUFFER_BIT);
  return fb;
}

// 4배 다중 표본의 색과 깊이·스텐실이 붙은 그리기 자리 (Skia 의 모음 그림과 같은 꼴)
static GLuint multisampled(void) {
  GLuint fb, buffers[2];
  glGenRenderbuffers(2, buffers);
  glBindRenderbuffer(GL_RENDERBUFFER, buffers[0]);
  glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_R8, ATLAS, ATLAS);
  glBindRenderbuffer(GL_RENDERBUFFER, buffers[1]);
  glRenderbufferStorageMultisample(GL_RENDERBUFFER, 4, GL_DEPTH24_STENCIL8, ATLAS, ATLAS);
  glGenFramebuffers(1, &fb);
  glBindFramebuffer(GL_FRAMEBUFFER, fb);
  glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, buffers[0]);
  glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, buffers[1]);
  glClear(GL_COLOR_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
  return fb;
}

static int red(int x, int y) {
  unsigned char px[4] = {0};
  glReadPixels(x, y, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px);
  return px[0];
}

int main(int argc, char **argv) {
  if (argc != 3) {
    fprintf(stderr, "usage: zink-desync <횟수> <채움>\n");
    return 2;
  }
  int rounds = atoi(argv[1]), fill = atoi(argv[2]), wrong = 0;
  if (rounds < 1 || !context() || !program()) {
    fprintf(stderr, "GL 문맥을 만들지 못함 (EGL %x)\n", eglGetError());
    return 2;
  }
  GLuint scene_texture, copy_texture, atlas_texture;
  GLuint scene = target(GL_RGBA8, SCENE, &scene_texture), atlas = target(GL_R8, ATLAS, &atlas_texture), samples = multisampled();
  target(GL_RGBA8, SCENE, &copy_texture);
  glFinish();

  for (int i = 0; i < rounds; i++) {
    // (1)~(3) 스텐실을 쓰지 않는 그림: 그리기 → 그 그림을 복사 → 이어 그리기
    glBindFramebuffer(GL_FRAMEBUFFER, scene);
    glViewport(0, 0, SCENE, SCENE);
    glFlush();
    for (int k = 0; fill > 0 && k < i % fill; k++) rect(-1, -1, -.9f, -.9f, .1f);
    rect(-1, -1, 1, 1, .2f);
    glBindTexture(GL_TEXTURE_2D, copy_texture);
    glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, SCENE / 2, SCENE / 2);
    rect(-.5f, -.5f, .5f, .5f, .6f);

    // (4) 큰 네모 안에서 작은 네모를 뺀 고리를 스텐실에 찍는다 (두 번 덮인 가운데는 0 으로 돌아온다)
    glBindFramebuffer(GL_FRAMEBUFFER, samples);
    glViewport(0, 0, ATLAS, ATLAS);
    glClear(GL_COLOR_BUFFER_BIT);
    glEnable(GL_STENCIL_TEST);
    glColorMask(0, 0, 0, 0);
    glStencilFunc(GL_ALWAYS, 0, 0xff);
    glStencilOp(GL_KEEP, GL_KEEP, GL_INVERT);
    rect(-.5f, -.5f, .5f, .5f, 1);
    rect(-.25f, -.25f, .25f, .25f, 1);
    // (5) 스텐실이 0 이 아닌 곳만 흰색으로 덮으며 0 으로 되돌린다
    glColorMask(1, 1, 1, 1);
    glStencilFunc(GL_NOTEQUAL, 0, 0xff);
    glStencilOp(GL_KEEP, GL_KEEP, GL_ZERO);
    rect(-1, -1, 1, 1, 1);
    glDisable(GL_STENCIL_TEST);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, atlas);
    glBlitFramebuffer(0, 0, ATLAS, ATLAS, 0, 0, ATLAS, ATLAS, GL_COLOR_BUFFER_BIT, GL_NEAREST);

    // 고리만 희어야 한다: 바깥 구석과 가운데는 검정
    glBindFramebuffer(GL_FRAMEBUFFER, atlas);
    int outside = red(20, 20), ring = red(160, 160), middle = red(ATLAS / 2, ATLAS / 2);
    if (outside > 50 || middle > 50 || ring < 200) wrong++;
  }
  GLenum error = glGetError();
  printf("틀림 %d/%d  (%s, %s)\n", wrong, rounds, glGetString(GL_RENDERER), glGetString(GL_VERSION));
  if (error) {
    fprintf(stderr, "GL 오류 %x\n", error);
    return 2;
  }
  return wrong > 0;
}
