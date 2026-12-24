#pragma once
#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace dk4 {

std::vector<uint32_t> decodeCp949(const uint8_t* data, size_t len);

struct GlyphBitmap {
    int w = 0;
    int h = 0;
    int xoff = 0;
    int yoff = 0;
    int advance = 0;
    std::vector<uint8_t> alpha; // w * h grayscale 0..255
};

struct FontTuning {
    int bold_max_px = 14;         // Use bold face when pixel_height <= bold_max_px (12px menus/sidebar/status)
    float small_scale = 1.08f;    // Slight scale boost for <=14px UI legibility
    float large_scale = 1.00f;    // Standard scale for 15px+ dialogue text
    float gamma_small = 0.52f;    // High-contrast gamma for crisp 12px white-on-dark UI text
    float gamma_large = 0.72f;    // Smooth anti-aliasing gamma for 16px+ dialogue text
    int solid_cut_small = 140;    // Snap dense 12px stroke cores to 100% solid alpha
    int ckey_threshold = 68;      // Threshold when drawing on color-keyed sprite backgrounds
};

class FontRenderer {
public:
    FontRenderer();
    ~FontRenderer();

    bool loadFromFile(const std::string& path);
    bool loadFromMemory(const uint8_t* data, size_t size);
    bool loadBoldFromFile(const std::string& path);
    bool loadBoldFromMemory(const uint8_t* data, size_t size);
    bool isLoaded() const { return loaded_; }
    bool hasBold() const { return bold_loaded_; }

    void setTuning(const FontTuning& t);
    const FontTuning& tuning() const { return tuning_; }
    const uint8_t* smallAlphaLut() const { return small_lut_; }
    const uint8_t* largeAlphaLut() const { return large_lut_; }

    const GlyphBitmap* getGlyph(uint32_t codepoint, int pixel_height);
    int getAscent(int pixel_height) const;

private:
    void rebuildLuts();
    struct Impl;
    Impl* impl_ = nullptr;
    Impl* bold_impl_ = nullptr;
    bool loaded_ = false;
    bool bold_loaded_ = false;
    FontTuning tuning_{};
    uint8_t small_lut_[256]{};
    uint8_t large_lut_[256]{};
    std::vector<uint8_t> ttf_buf_;
    std::vector<uint8_t> bold_ttf_buf_;
    std::unordered_map<uint64_t, GlyphBitmap> cache_;
};

} // namespace dk4
