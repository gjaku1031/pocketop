#pragma once

#include "meter.h"
#include "trail.h"

#include "core/colorspace.h"
#include "core/region.h"
#include "effect/effect.h"
#include "input_event_spy.h"
#include "opengl/glframebuffer.h"

#include <memory>
#include <unordered_map>

namespace KWin
{
class GLShader;
class GLTexture;
}

namespace Pocketop
{

/** 커서가 지난 장에서 이번 장까지 지나간 길을 따라 커서의 그림을 번지게 그린다. 진짜 커서는 KWin 이 그 위에 그린다 */
class CursorBlurEffect : public KWin::Effect, public KWin::InputEventSpy
{
    Q_OBJECT

public:
    CursorBlurEffect();
    ~CursorBlurEffect() override;

    static bool supported();

    void pointerMotion(KWin::PointerMotionEvent *event) override;

    void prePaintScreen(KWin::ScreenPrePaintData &data, std::chrono::milliseconds presentTime) override;
    void paintScreen(const KWin::RenderTarget &renderTarget, const KWin::RenderViewport &viewport, int mask, const KWin::Region &deviceRegion, KWin::LogicalOutput *screen) override;
    void postPaintScreen() override;
    bool isActive() const override;
    bool blocksDirectScanout() const override;

    /**
     * org.kde.kwin.Effects.debug 로 닿는다. 재기를 켜고 끄는 길이 이것뿐이다 (pocketop-cursor-blur 가 부른다).
     * measure: 재기 시작, result: 그치고 잰 값, 그 밖: 지금까지 그린 장의 수
     */
    QString debug(const QString &parameter) const override;

private:
    /** 화면 하나의 것 */
    struct View
    {
        Trail trail;
        /** 이번 장에 그리는 길. 커서의 가장 새 자리가 끝이다 */
        Path path;
        double strength = 0;
        /** 지금 화면에 번짐이 남아 있는 자리. 다음 장에서 지운다 */
        KWin::Region shown;
        /** 커서의 그림. 화면마다 배율과 색이 달라 하나씩 둔다 */
        std::unique_ptr<KWin::GLTexture> cursor;
        std::shared_ptr<KWin::ColorDescription> color;
        double scale = 0;
        /** 번짐 아래의 바탕을 1/8 로 줄인 것 */
        std::unique_ptr<KWin::GLTexture> ground;
        std::unique_ptr<KWin::GLFramebuffer> groundBuffer;
        /** 커서의 자리에서 본 그림의 상자. 화면의 점 */
        Box box;
    };

    bool resting() const;
    bool drawCursor(View &view, KWin::RenderView *on);
    bool copyGround(View &view, const KWin::RenderTarget &renderTarget, const KWin::RenderViewport &viewport);
    void drawTrail(View &view, const KWin::RenderTarget &renderTarget, const KWin::RenderViewport &viewport, const KWin::Region &deviceRegion);

    std::unordered_map<KWin::RenderView *, View> m_views;
    /** 지금 그리고 있는 화면. 화면 찍기처럼 따로 그리는 때에는 없다 */
    View *m_current = nullptr;
    std::unique_ptr<KWin::GLShader> m_shader;
    bool m_shaderFailed = false;
    /** debug() 가 const 라서 */
    mutable Meter m_meter;
    int64_t m_drawn = 0;
};

}
