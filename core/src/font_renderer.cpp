#include "dk4/font_renderer.h"
#include <cmath>
#include <cstring>
#include <fstream>

#define STB_TRUETYPE_IMPLEMENTATION
#include "../third_party/stb_truetype.h"

namespace dk4 {

struct FontRenderer::Impl {
    stbtt_fontinfo info{};
};

FontRenderer::FontRenderer() : impl_(new Impl()) {}
FontRenderer::~FontRenderer() { delete impl_; }

bool FontRenderer::loadFromFile(const std::string& path) {
    std::ifstream f(path, std::ios::binary | std::ios::ate);
    if (!f) return false;
    auto sz = static_cast<size_t>(f.tellg());
    if (sz < 64) return false;
    f.seekg(0, std::ios::beg);
    std::vector<uint8_t> buf(sz);
    if (!f.read(reinterpret_cast<char*>(buf.data()), static_cast<std::streamsize>(sz))) return false;
    return loadFromMemory(buf.data(), buf.size());
}

bool FontRenderer::loadFromMemory(const uint8_t* data, size_t size) {
    if (!data || size < 64) return false;
    ttf_buf_.assign(data, data + size);
    int offset = stbtt_GetFontOffsetForIndex(ttf_buf_.data(), 0);
    if (offset < 0) return false;
    if (!stbtt_InitFont(&impl_->info, ttf_buf_.data(), offset)) return false;
    cache_.clear();
    loaded_ = true;
    return true;
}

static float calcFontScale(const stbtt_fontinfo* info, int pixel_height) {
    // Galmuri11 is authored on a 1200 unitsPerEm (100 units = 1px at 12px) pixel grid.
    // Using ScaleForPixelHeight (ascent-descent=1400) shrinks strokes to 0.857px and drops Hangul bars.
    // Snap 11..13px requests to exact 12px so 1:1 pixel glyphs are razor-sharp.
    int em_px = pixel_height;
    if (em_px >= 10 && em_px <= 13) em_px = 12;
    else if (em_px >= 22 && em_px <= 26) em_px = 24;
    return stbtt_ScaleForMappingEmToPixels(info, static_cast<float>(em_px));
}

int FontRenderer::getAscent(int pixel_height) const {
    if (!loaded_) return pixel_height;
    if (pixel_height < 8) pixel_height = 12;
    float scale = calcFontScale(&impl_->info, pixel_height);
    // Galmuri11 Hangul sits within 1000 units above baseline (10px at 12px em) leaving 2px for descenders.
    return static_cast<int>(std::round(1000.0f * scale));
}

const GlyphBitmap* FontRenderer::getGlyph(uint32_t codepoint, int pixel_height) {
    if (!loaded_) return nullptr;
    if (pixel_height < 8) pixel_height = 12;
    if (pixel_height > 64) pixel_height = 64;
    uint64_t key = (static_cast<uint64_t>(pixel_height) << 32) | codepoint;
    auto it = cache_.find(key);
    if (it != cache_.end()) return &it->second;

    float scale = calcFontScale(&impl_->info, pixel_height);
    int glyph_idx = stbtt_FindGlyphIndex(&impl_->info, static_cast<int>(codepoint));
    if (glyph_idx == 0 && codepoint != ' ') {
        glyph_idx = stbtt_FindGlyphIndex(&impl_->info, '?');
    }

    int adv = 0, lsb = 0;
    stbtt_GetGlyphHMetrics(&impl_->info, glyph_idx, &adv, &lsb);

    int x0 = 0, y0 = 0, x1 = 0, y1 = 0;
    stbtt_GetGlyphBitmapBox(&impl_->info, glyph_idx, scale, scale, &x0, &y0, &x1, &y1);

    GlyphBitmap g;
    g.w = x1 - x0;
    g.h = y1 - y0;
    g.xoff = x0;
    g.yoff = y0;
    g.advance = static_cast<int>(std::round(adv * scale));
    if (g.advance <= 0) g.advance = (codepoint < 0x80) ? (pixel_height / 2) : pixel_height;

    if (g.w > 0 && g.h > 0) {
        g.alpha.assign(static_cast<size_t>(g.w * g.h), 0);
        stbtt_MakeGlyphBitmap(&impl_->info, g.alpha.data(), g.w, g.h, g.w, scale, scale, glyph_idx);
    }

    auto res = cache_.emplace(key, std::move(g));
    return &res.first->second;
}

} // namespace dk4
