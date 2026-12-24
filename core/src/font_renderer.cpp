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

FontRenderer::FontRenderer() : impl_(new Impl()), bold_impl_(new Impl()) {
    rebuildLuts();
}
FontRenderer::~FontRenderer() {
    delete impl_;
    delete bold_impl_;
}

void FontRenderer::rebuildLuts() {
    float g_small = tuning_.gamma_small > 0.1f ? tuning_.gamma_small : 0.52f;
    float g_large = tuning_.gamma_large > 0.1f ? tuning_.gamma_large : 0.72f;
    int cut = tuning_.solid_cut_small;
    for (int i = 0; i < 256; ++i) {
        double n = static_cast<double>(i) / 255.0;
        int vs = (i >= cut) ? 255 : static_cast<int>(std::lround(std::pow(n, g_small) * 255.0));
        int vl = static_cast<int>(std::lround(std::pow(n, g_large) * 255.0));
        small_lut_[i] = static_cast<uint8_t>(vs < 0 ? 0 : (vs > 255 ? 255 : vs));
        large_lut_[i] = static_cast<uint8_t>(vl < 0 ? 0 : (vl > 255 ? 255 : vl));
    }
}

void FontRenderer::setTuning(const FontTuning& t) {
    tuning_ = t;
    cache_.clear();
    rebuildLuts();
}

static bool readFileBytes(const std::string& path, std::vector<uint8_t>& out) {
    std::ifstream f(path, std::ios::binary | std::ios::ate);
    if (!f) return false;
    auto sz = static_cast<size_t>(f.tellg());
    if (sz < 64) return false;
    f.seekg(0, std::ios::beg);
    out.resize(sz);
    return static_cast<bool>(f.read(reinterpret_cast<char*>(out.data()), static_cast<std::streamsize>(sz)));
}

bool FontRenderer::loadFromFile(const std::string& path) {
    std::vector<uint8_t> buf;
    if (!readFileBytes(path, buf)) return false;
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

bool FontRenderer::loadBoldFromFile(const std::string& path) {
    std::vector<uint8_t> buf;
    if (!readFileBytes(path, buf)) return false;
    return loadBoldFromMemory(buf.data(), buf.size());
}

bool FontRenderer::loadBoldFromMemory(const uint8_t* data, size_t size) {
    if (!data || size < 64) return false;
    bold_ttf_buf_.assign(data, data + size);
    int offset = stbtt_GetFontOffsetForIndex(bold_ttf_buf_.data(), 0);
    if (offset < 0) return false;
    if (!stbtt_InitFont(&bold_impl_->info, bold_ttf_buf_.data(), offset)) return false;
    cache_.clear();
    bold_loaded_ = true;
    return true;
}

static float calcFontScale(const stbtt_fontinfo* info, int pixel_height, const FontTuning& tuning) {
    float target = static_cast<float>(pixel_height);
    if (pixel_height <= 14) target *= tuning.small_scale;
    else target *= tuning.large_scale;
    return stbtt_ScaleForPixelHeight(info, target);
}

int FontRenderer::getAscent(int pixel_height) const {
    if (!loaded_) return pixel_height;
    if (pixel_height < 8) pixel_height = 12;
    const bool use_bold = bold_loaded_ && pixel_height <= tuning_.bold_max_px;
    const stbtt_fontinfo* info = use_bold ? &bold_impl_->info : &impl_->info;
    float scale = calcFontScale(info, pixel_height, tuning_);
    int asc = 0, desc = 0, line_gap = 0;
    stbtt_GetFontVMetrics(info, &asc, &desc, &line_gap);
    return static_cast<int>(std::round(static_cast<float>(asc) * scale));
}

const GlyphBitmap* FontRenderer::getGlyph(uint32_t codepoint, int pixel_height) {
    if (!loaded_) return nullptr;
    if (pixel_height < 8) pixel_height = 12;
    if (pixel_height > 64) pixel_height = 64;
    const bool use_bold = bold_loaded_ && pixel_height <= tuning_.bold_max_px;
    uint64_t key = (static_cast<uint64_t>(pixel_height) << 32) | (use_bold ? (1ull << 63) : 0ull) | codepoint;
    auto it = cache_.find(key);
    if (it != cache_.end()) return &it->second;

    const stbtt_fontinfo* info = use_bold ? &bold_impl_->info : &impl_->info;
    float scale = calcFontScale(info, pixel_height, tuning_);
    int glyph_idx = stbtt_FindGlyphIndex(info, static_cast<int>(codepoint));
    if (glyph_idx == 0 && codepoint != ' ') {
        glyph_idx = stbtt_FindGlyphIndex(info, '?');
    }

    int adv = 0, lsb = 0;
    stbtt_GetGlyphHMetrics(info, glyph_idx, &adv, &lsb);

    int x0 = 0, y0 = 0, x1 = 0, y1 = 0;
    stbtt_GetGlyphBitmapBox(info, glyph_idx, scale, scale, &x0, &y0, &x1, &y1);

    GlyphBitmap g;
    g.w = x1 - x0;
    g.h = y1 - y0;
    g.xoff = x0;
    g.yoff = y0;
    g.advance = static_cast<int>(std::round(adv * scale));
    if (g.advance <= 0) g.advance = (codepoint < 0x80) ? (pixel_height / 2) : pixel_height;

    if (g.w > 0 && g.h > 0) {
        g.alpha.assign(static_cast<size_t>(g.w * g.h), 0);
        stbtt_MakeGlyphBitmap(info, g.alpha.data(), g.w, g.h, g.w, scale, scale, glyph_idx);
    }

    auto res = cache_.emplace(key, std::move(g));
    return &res.first->second;
}

} // namespace dk4
