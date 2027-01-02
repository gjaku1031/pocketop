// 커서의 모션 블러. 그리는 법과 까닭은 vm/kwin/README.md.
#include "cursorblur.h"

#include "compositor.h"
#include "core/backendoutput.h"
#include "core/output.h"
#include "core/renderbackend.h"
#include "core/rendertarget.h"
#include "core/renderviewport.h"
#include "cursor.h"
#include "effect/effecthandler.h"
#include "input.h"
#include "input_event.h"
#include "opengl/eglcontext.h"
#include "opengl/glshader.h"
#include "opengl/glshadermanager.h"
#include "opengl/gltexture.h"
#include "opengl/glvertexbuffer.h"
#include "scene/item.h"
#include "scene/itemrenderer.h"
#include "scene/scene.h"
#include "scene/workspacescene.h"
#include "window.h"
#include "workspace.h"

#include <array>

using namespace KWin;

namespace Pocketop
{

/** 셰이더에 넘기는 길의 점. 1000Hz 마우스가 60Hz 화면의 한 장에 보내는 만큼이다. 넘으면 simplify 가 줄인다 */
static constexpr size_t s_points = 17;
/** 커서 바로 뒤에 커서를 옅게 그대로 찍는 수 */
static constexpr size_t s_stamps = 3;
/** 커서 그림의 둘레에 두는 빈 점. 가장자리의 색이 번져 나가지 않는다 */
static constexpr int s_pad = 1;

static const QByteArray s_vertex = R"(
in vec4 position;
out vec2 at;
uniform mat4 matrix;
uniform vec2 origin;
void main()
{
    at = position.xy - origin;
    gl_Position = matrix * vec4(position.xy, 0.0, 1.0);
}
)";

// 화면의 점마다, 커서가 길을 지나는 동안 그 점을 덮은 만큼을 커서의 그림에서 모은다. 길의 마디마다 커서가 이 점을 덮는
// 동안만 골라 여러 번 읽으므로 길이 길어도 그림이 끊겨 보이지 않는다. 커서를 여러 장 겹쳐 그리지 않는 까닭: 옅은 그림을
// 8비트 화면에 겹칠수록 반올림으로 사라진다.
static const QByteArray s_fragment = R"(
// 꼬리 끝과 커서 쪽의 세기. 평균은 1
const float TAIL = 0.2;
const float HEAD = 1.8;
// 번짐의 짙기: 어두운 바탕에 희게 칠할 때와 밝은 바탕에 검게 칠할 때
const float ON_DARK = 1.5;
const float ON_LIGHT = 0.9;
uniform sampler2D cursor;
// 커서의 자리에서 본 그림의 왼쪽 위와 크기
uniform vec4 box;
// xy 는 자리, z 는 길의 처음부터 잰 길이의 몫(0~1)
uniform vec3 path[POINTS];
uniform int points;
uniform float strength;
// 커서를 그대로 찍을 자리와 짙기. 오래된 것부터
uniform vec3 stamps[STAMPS];
uniform int stampCount;
// 커서 아래 바탕을 가로세로 1/8 로 줄인 것과, 화면의 점을 그 자리로 바꾸는 수
uniform sampler2D ground;
uniform vec2 toGround;
in vec2 at;
out vec4 fragColor;
// 그림의 왼쪽 위에서 잰 자리(0~1)의 색. KWin 이 텍스처에 그린 것은 아래가 먼저다
vec4 pick(vec2 spot)
{
    return textureLod(cursor, vec2(spot.x, 1.0 - spot.y), 0.0);
}
void main()
{
    vec4 sum = vec4(0.0);
    for (int i = 1; i < points; ++i) {
        vec2 step = path[i].xy - path[i - 1].xy;
        vec2 from = at - path[i - 1].xy - box.xy;
        vec2 safe = vec2(abs(step.x) < 0.001 ? 0.001 : step.x, abs(step.y) < 0.001 ? 0.001 : step.y);
        vec2 a = (from - box.zw) / safe;
        vec2 b = from / safe;
        vec2 low = min(a, b);
        vec2 high = max(a, b);
        float enter = max(max(low.x, low.y), 0.0);
        float leave = min(min(high.x, high.y), 1.0);
        if (leave <= enter) {
            continue;
        }
        // 커서의 그림을 한 점씩 지나며 읽는다. 더 성기게 읽으면 얇은 테두리가 얼룩진다
        int samples = clamp(int(ceil(max(abs(step.x), abs(step.y)) * (leave - enter))), 1, 96);
        vec4 part = vec4(0.0);
        for (int n = 0; n < samples; ++n) {
            float t = mix(enter, leave, (float(n) + 0.5) / float(samples));
            part += pick((from - step * t) / box.zw) * mix(TAIL, HEAD, mix(path[i - 1].z, path[i].z, t));
        }
        sum += part / float(samples) * (leave - enter) * (path[i].z - path[i - 1].z);
    }
    sum *= strength;
    // 커서의 색이 아니라 모양만 쓰고, 어두운 바탕에서는 희게 밝은 바탕에서는 검게 칠한다. 커서의 색으로 칠하면
    // 검은 몸과 흰 테두리가 섞여 어두운 바탕에서 사라진다
    vec2 here = gl_FragCoord.xy * toGround;
    vec2 next = 8.0 * toGround;
    vec3 under = (textureLod(ground, here, 0.0) * 2.0 + textureLod(ground, here + vec2(next.x, 0.0), 0.0) + textureLod(ground, here - vec2(next.x, 0.0), 0.0)
                  + textureLod(ground, here + vec2(0.0, next.y), 0.0) + textureLod(ground, here - vec2(0.0, next.y), 0.0)).rgb / 6.0;
    float white = 1.0 - smoothstep(0.52, 0.58, dot(under, vec3(0.2126, 0.7152, 0.0722)));
    sum = vec4(vec3(white), 1.0) * sum.a * mix(ON_LIGHT, ON_DARK, white);
    // 길이 제 위로 되돌아오면 1 을 넘는다
    sum /= max(1.0, sum.a);
    // 커서 바로 뒤에는 커서의 모양이 옅게 남는다
    for (int i = 0; i < stampCount; ++i) {
        vec2 spot = (at - stamps[i].xy - box.xy) / box.zw;
        if (all(greaterThanEqual(spot, vec2(0.0))) && all(lessThanEqual(spot, vec2(1.0)))) {
            vec4 one = pick(spot) * stamps[i].z;
            sum = one + sum * (1.0 - one.a);
        }
    }
    fragColor = sum;
}
)";

static Region toRegion(const std::vector<Box> &boxes)
{
    Region region;
    for (const Box &box : boxes) {
        region |= RectF(QPointF(box.left, box.top), QPointF(box.right, box.bottom)).roundedOut();
    }
    return region;
}

static Point toPoint(const QPointF &p)
{
    return {p.x(), p.y()};
}

bool CursorBlurEffect::supported()
{
    return effects->isOpenGLCompositing();
}

CursorBlurEffect::CursorBlurEffect()
{
    input()->installInputEventSpy(this);
    // 모양이 바뀌거나, 앱이 그린 커서가 새 장을 냈을 때
    connect(Cursors::self(), &Cursors::currentCursorChanged, this, [this]() {
        for (auto &[on, view] : m_views) {
            view.color.reset();
        }
    });
}

CursorBlurEffect::~CursorBlurEffect()
{
    effects->makeOpenGLContextCurrent();
    for (const auto &[on, view] : m_views) {
        effects->addRepaint(view.shown);
    }
    m_views.clear();
    m_shader.reset();
    m_meter.stop();
}

/** 번짐을 쉴 때. 창을 끌거나 크기를 바꾸는 동안은 KWin 의 그리는 시간을 창에 모두 준다 */
bool CursorBlurEffect::resting() const
{
    const Item *cursor = Compositor::self()->scene()->cursorItem();
    return m_shaderFailed || workspace()->moveResizeWindow() || !cursor || !cursor->isVisible() || Cursors::self()->isCursorHidden()
        // 타블렛 펜의 커서는 마우스의 길을 따라가지 않는다
        || Cursors::self()->currentCursor() != Cursors::self()->mouse();
}

void CursorBlurEffect::pointerMotion(PointerMotionEvent *event)
{
    for (auto &[on, view] : m_views) {
        if (event->warp) {
            view.trail.jump(toPoint(event->position));
        } else {
            view.trail.move(toPoint(event->position), event->timestamp.count());
        }
    }
}

bool CursorBlurEffect::isActive() const
{
    // 처음 한 번은 화면을 알아야 한다. 그 뒤로는 커서가 움직인 장과 번짐을 지우는 장에만 불린다
    return m_views.empty() || std::ranges::any_of(m_views, [](const auto &entry) {
        return entry.second.trail.moved() || !entry.second.shown.isEmpty();
    });
}

bool CursorBlurEffect::blocksDirectScanout() const
{
    return std::ranges::any_of(m_views, [](const auto &entry) {
        return entry.second.strength > 0;
    });
}

void CursorBlurEffect::prePaintScreen(ScreenPrePaintData &data, std::chrono::milliseconds presentTime)
{
    m_current = nullptr;
    // 화면 찍기와 화면 공유는 장(frame) 없이 따로 그린다. 그때 길을 꺼내면 진짜 화면의 번짐이 빠진다
    if (data.frame && data.view) {
        const auto [entry, added] = m_views.try_emplace(data.view);
        View &view = entry->second;
        if (added) {
            view.trail.jump(toPoint(Cursors::self()->mouse()->pos()));
            connect(data.view, &QObject::destroyed, this, [this, on = data.view]() {
                effects->makeOpenGLContextCurrent();
                m_views.erase(on);
            });
        }
        m_current = &view;
        // 입력이 아닌 것이 커서를 옮겼으면 그 사이는 지나간 길이 아니다
        const Point now = toPoint(Cursors::self()->mouse()->pos());
        if (resting() || distance(view.trail.last(), now) > 1) {
            view.trail.jump(now);
        }
        view.path = view.trail.take(std::chrono::duration_cast<std::chrono::microseconds>(data.frame->refreshDuration()).count());
        view.strength = strength(view.path);
        if (view.strength > 0) {
            m_meter.begin(data.screen->backendOutput()->renderLoop(), data.frame->refreshDuration());
            if (m_meter.wantsPlain()) {
                view.strength = 0;
            }
        }
        // 지난 장의 번짐이 있던 자리와 이번에 그릴 자리
        data.paint |= view.shown;
        view.shown = Region();
        if (view.strength > 0 && drawCursor(view, data.view)) {
            simplify(view.path, s_points);
            const Box box{view.box.left / view.scale, view.box.top / view.scale, view.box.right / view.scale, view.box.bottom / view.scale};
            view.shown = toRegion(band(view.path, box, 32)) & data.screen->geometry();
            data.paint |= view.shown;
        }
    }
    effects->prePaintScreen(data, presentTime);
}

/** 커서의 그림을 그 화면의 배율과 색으로 떠 둔다. 그대로면 뜨지 않는다 */
bool CursorBlurEffect::drawCursor(View &view, RenderView *on)
{
    const auto &color = on->backendOutput()->layerBlendingColor();
    if (view.cursor && view.color && view.scale == on->scale() && *view.color == *color) {
        return true;
    }
    WorkspaceScene *scene = Compositor::self()->scene();
    Item *item = scene->cursorItem();
    const RectF bounds = item->mapToScene(item->boundingRect());
    if (bounds.isEmpty()) {
        return false;
    }
    const Rect pixels = bounds.scaled(on->scale()).roundedOut().adjusted(-s_pad, -s_pad, s_pad, s_pad);
    if (!view.cursor || view.cursor->size() != pixels.size()) {
        view.cursor = GLTexture::allocate(GL_RGBA8, pixels.size());
        if (!view.cursor) {
            return false;
        }
        view.cursor->setFilter(GL_LINEAR);
        view.cursor->setWrapMode(GL_CLAMP_TO_EDGE);
    }
    GLFramebuffer buffer(view.cursor.get());
    if (!buffer.valid()) {
        view.cursor.reset();
        return false;
    }
    RenderTarget target(&buffer, color);
    RenderViewport viewport(pixels.scaled(1 / on->scale()), on->scale(), target, QPoint());
    scene->renderer()->beginFrame(target, viewport);
    glClearColor(0, 0, 0, 0);
    glClear(GL_COLOR_BUFFER_BIT);
    scene->renderer()->renderItem(target, viewport, item, 0, Region::infinite(), WindowPaintData{}, {}, {});
    scene->renderer()->endFrame();

    const QPointF hotspot = Cursors::self()->mouse()->pos() * on->scale();
    view.box = {pixels.left() - hotspot.x(), pixels.top() - hotspot.y(), pixels.right() - hotspot.x(), pixels.bottom() - hotspot.y()};
    view.color = color;
    view.scale = on->scale();
    return true;
}

void CursorBlurEffect::paintScreen(const RenderTarget &renderTarget, const RenderViewport &viewport, int mask, const Region &deviceRegion, LogicalOutput *screen)
{
    m_meter.beginPaint();
    effects->paintScreen(renderTarget, viewport, mask, deviceRegion, screen);
    // 화면 전체를 늘리거나 옮기는 효과(확대)가 도는 동안은 커서의 자리가 여기서 아는 것과 다르다
    if (m_current && !m_current->shown.isEmpty() && !(mask & (PAINT_SCREEN_TRANSFORMED | PAINT_SCREEN_WITH_TRANSFORMED_WINDOWS))) {
        drawTrail(*m_current, renderTarget, viewport, deviceRegion);
    }
    m_meter.end();
}

/** 번짐 아래에 깔린 바탕을 1/8 로 줄여 떠 둔다. 셰이더가 그리고 있는 곳을 바로 읽을 수는 없다 */
bool CursorBlurEffect::copyGround(View &view, const RenderTarget &renderTarget, const RenderViewport &viewport)
{
    const QSize size = renderTarget.size() / 8 + QSize(1, 1);
    if (!view.ground || view.ground->size() != size) {
        view.groundBuffer.reset();
        view.ground = GLTexture::allocate(GL_RGBA8, size);
        if (!view.ground) {
            return false;
        }
        view.ground->setFilter(GL_LINEAR);
        view.ground->setWrapMode(GL_CLAMP_TO_EDGE);
        view.groundBuffer = std::make_unique<GLFramebuffer>(view.ground.get());
    }
    if (!view.groundBuffer->valid()) {
        return false;
    }
    // 셰이더의 gl_FragCoord 와 같은 자리여야 해서 같은 투영을 지난다. 화면을 돌리거나 뒤집어 그리는 때가 있다
    const RectF drawn = RectF(view.shown.boundingRect()).scaled(viewport.scale());
    const QMatrix4x4 matrix = viewport.projectionMatrix();
    const QPointF a = matrix.map(drawn.topLeft()), b = matrix.map(drawn.bottomRight());
    const double w = renderTarget.size().width() / 2.0, h = renderTarget.size().height() / 2.0;
    const Rect from = RectF(QPointF((std::min(a.x(), b.x()) + 1) * w, (std::min(a.y(), b.y()) + 1) * h),
                            QPointF((std::max(a.x(), b.x()) + 1) * w, (std::max(a.y(), b.y()) + 1) * h)).roundedOut();
    // 둘레의 바탕까지 조금 더 읽는다
    const int left = std::max(0, from.left() / 8 - 2), top = std::max(0, from.top() / 8 - 2);
    const int right = std::min(size.width() - 1, from.right() / 8 + 3), bottom = std::min(size.height() - 1, from.bottom() / 8 + 3);
    const GLuint target = renderTarget.framebuffer()->handle();
    glBindFramebuffer(GL_READ_FRAMEBUFFER, target);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, view.groundBuffer->handle());
    glBlitFramebuffer(left * 8, top * 8, right * 8, bottom * 8, left, top, right, bottom, GL_COLOR_BUFFER_BIT, GL_LINEAR);
    glBindFramebuffer(GL_FRAMEBUFFER, target);
    return true;
}

void CursorBlurEffect::drawTrail(View &view, const RenderTarget &renderTarget, const RenderViewport &viewport, const Region &deviceRegion)
{
    if (!m_shader) {
        const QByteArray head = EglContext::currentContext()->isOpenGLES() ? "#version 300 es\nprecision highp float;\n" : "#version 140\n";
        m_shader = ShaderManager::instance()->generateCustomShader(ShaderTrait::MapTexture, head + s_vertex,
                                                                   head + "#define POINTS " + QByteArray::number(int(s_points)) + "\n#define STAMPS " + QByteArray::number(int(s_stamps)) + "\n" + s_fragment);
        if (!m_shader || !m_shader->isValid()) {
            m_shader.reset();
            m_shaderFailed = true;
            return;
        }
    }
    // 커서가 있는 곳을 원점으로 둔다: 큰 화면에서도 셰이더의 소수가 정확하다
    const Point end = view.path.back();
    const QPointF origin = QPointF(end.x, end.y) * view.scale;
    double length = 0;
    for (size_t i = 1; i < view.path.size(); ++i) {
        length += distance(view.path[i - 1], view.path[i]);
    }
    std::array<float, s_points * 3> path{};
    double gone = 0;
    for (size_t i = 0; i < view.path.size(); ++i) {
        gone += i ? distance(view.path[i - 1], view.path[i]) : 0;
        path[i * 3] = float((view.path[i].x - end.x) * view.scale);
        path[i * 3 + 1] = float((view.path[i].y - end.y) * view.scale);
        path[i * 3 + 2] = float(gone / length);
    }

    // 상자끼리 겹치지 않는 Region 이라 한 점을 두 번 그리지 않는다
    const QPointF shift = QPointF(viewport.scaledRenderRect().topLeft() - viewport.renderOffset());
    QList<QVector2D> corners;
    for (const Rect &r : (viewport.mapToDeviceCoordinatesAligned(view.shown) & deviceRegion).rects()) {
        const float left = r.left() + shift.x(), top = r.top() + shift.y(), right = r.right() + shift.x(), bottom = r.bottom() + shift.y();
        corners << QVector2D(left, top) << QVector2D(right, top) << QVector2D(left, bottom)
                << QVector2D(left, bottom) << QVector2D(right, top) << QVector2D(right, bottom);
    }
    if (corners.isEmpty()) {
        return;
    }

    if (!copyGround(view, renderTarget, viewport)) {
        return;
    }
    ShaderManager::instance()->pushShader(m_shader.get());
    m_shader->setUniform("matrix", viewport.projectionMatrix());
    m_shader->setUniform("origin", QVector2D(origin));
    m_shader->setUniform("box", QVector4D(view.box.left, view.box.top, view.box.right - view.box.left, view.box.bottom - view.box.top));
    m_shader->setUniform("points", int(view.path.size()));
    // 길이 길수록 한 자리를 덮는 때가 짧아 옅어진다. 카메라라면 끝없이 옅어지지만, 앞에 또렷한 커서가 있어서 그러면 번짐이
    // 보이지 않고 띄엄띄엄한 것도 그대로다. 그래서 커서의 한 배 반보다 긴 길은 더 옅어지지 않게 한다
    const double reach = 1.5 * (view.box.bottom - view.box.top) / view.scale;
    m_shader->setUniform("strength", float(view.strength * std::max(1.0, length / reach)));
    m_shader->setUniform("ground", 1);
    m_shader->setUniform("toGround", QVector2D(1.0f / (8 * view.ground->width()), 1.0f / (8 * view.ground->height())));
    glActiveTexture(GL_TEXTURE1);
    view.ground->bind();
    std::array<float, s_stamps * 3> stamps{};
    int count = 0;
    const double gap = Cursors::self()->mouse()->themeSize() / 2.0;
    for (int i = s_stamps; i > 0; --i) {
        if (i * gap < length) {
            const Point p = along(view.path, i * gap);
            stamps[count * 3] = float((p.x - end.x) * view.scale);
            stamps[count * 3 + 1] = float((p.y - end.y) * view.scale);
            stamps[count * 3 + 2] = float((0.55 - 0.13 * i) * view.strength);
            ++count;
        }
    }
    m_shader->setUniform("stampCount", count);
    glUniform3fv(m_shader->uniformLocation("stamps"), GLsizei(s_stamps), stamps.data());
    m_shader->setUniform("cursor", 0);
    glUniform3fv(m_shader->uniformLocation("path"), GLsizei(view.path.size()), path.data());
    glActiveTexture(GL_TEXTURE0);
    view.cursor->bind();
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    GLVertexBuffer *vbo = GLVertexBuffer::streamingBuffer();
    vbo->reset();
    vbo->setVertices(corners);
    vbo->render(GL_TRIANGLES);
    glDisable(GL_BLEND);
    view.cursor->unbind();
    ShaderManager::instance()->popShader();
    ++m_drawn;
}

void CursorBlurEffect::postPaintScreen()
{
    if (m_current && !m_current->shown.isEmpty()) {
        // 여기서 멈추더라도 다음 장이 나와 번짐을 지우게
        effects->addRepaint(m_current->shown);
    }
    m_current = nullptr;
    effects->postPaintScreen();
}

QString CursorBlurEffect::debug(const QString &parameter) const
{
    if (parameter == QLatin1String("measure")) {
        m_meter.start();
        return QStringLiteral("measuring");
    }
    if (parameter == QLatin1String("result")) {
        return m_meter.stop();
    }
    return QStringLiteral("drawn=%1 failed=%2").arg(m_drawn).arg(m_shaderFailed ? 1 : 0);
}

KWIN_EFFECT_FACTORY_SUPPORTED(CursorBlurEffect, "metadata.json", return CursorBlurEffect::supported();)

}

#include "cursorblur.moc"
#include "moc_cursorblur.cpp"
