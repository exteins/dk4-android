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

class FontRenderer {
public:
    FontRenderer();
    ~FontRenderer();

    bool loadFromFile(const std::string& path);
    bool loadFromMemory(const uint8_t* data, size_t size);
    bool isLoaded() const { return loaded_; }

    const GlyphBitmap* getGlyph(uint32_t codepoint, int pixel_height);
    int getAscent(int pixel_height) const;

private:
    struct Impl;
    Impl* impl_ = nullptr;
    bool loaded_ = false;
    std::vector<uint8_t> ttf_buf_;
    std::unordered_map<uint64_t, GlyphBitmap> cache_;
};

} // namespace dk4
