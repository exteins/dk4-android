#include "dk4/png_writer.h"
#include <cstdio>
#include <vector>
#include <zlib.h>

namespace dk4 {

namespace {

void writeBE32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>((v >> 24) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 16) & 0xFF));
    out.push_back(static_cast<uint8_t>((v >> 8) & 0xFF));
    out.push_back(static_cast<uint8_t>(v & 0xFF));
}

void writeChunk(std::vector<uint8_t>& out, const char type[4], const uint8_t* data, size_t len) {
    writeBE32(out, static_cast<uint32_t>(len));
    size_t type_pos = out.size();
    out.insert(out.end(), type, type + 4);
    if (len > 0) out.insert(out.end(), data, data + len);
    uLong crc = crc32(0L, Z_NULL, 0);
    crc = crc32(crc, out.data() + type_pos, static_cast<uInt>(4 + len));
    writeBE32(out, static_cast<uint32_t>(crc));
}

} // namespace

bool writePngArgb(const std::string& path, int width, int height, const std::vector<uint32_t>& argb) {
    if (width <= 0 || height <= 0) return false;
    if (static_cast<size_t>(width) * static_cast<size_t>(height) > argb.size()) return false;

    // Build raw scanlines: filter byte (0) + RGB per pixel (24-bit opaque RGB)
    size_t row_bytes = 1 + static_cast<size_t>(width) * 3;
    std::vector<uint8_t> raw(row_bytes * static_cast<size_t>(height));
    for (int y = 0; y < height; ++y) {
        uint8_t* dst = raw.data() + static_cast<size_t>(y) * row_bytes;
        dst[0] = 0; // filter None
        const uint32_t* src = argb.data() + static_cast<size_t>(y) * static_cast<size_t>(width);
        for (int x = 0; x < width; ++x) {
            uint32_t c = src[x];
            dst[1 + x * 3 + 0] = static_cast<uint8_t>((c >> 16) & 0xFF); // R
            dst[1 + x * 3 + 1] = static_cast<uint8_t>((c >> 8) & 0xFF);  // G
            dst[1 + x * 3 + 2] = static_cast<uint8_t>(c & 0xFF);         // B
        }
    }

    uLongf comp_cap = compressBound(static_cast<uLong>(raw.size()));
    std::vector<uint8_t> comp(comp_cap);
    if (compress2(comp.data(), &comp_cap, raw.data(), static_cast<uLong>(raw.size()), 6) != Z_OK) {
        return false;
    }
    comp.resize(comp_cap);

    std::vector<uint8_t> png;
    static const uint8_t sig[8] = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    png.insert(png.end(), sig, sig + 8);

    std::vector<uint8_t> ihdr;
    writeBE32(ihdr, static_cast<uint32_t>(width));
    writeBE32(ihdr, static_cast<uint32_t>(height));
    ihdr.push_back(8); // bit depth
    ihdr.push_back(2); // color type: Truecolor RGB
    ihdr.push_back(0); // compression
    ihdr.push_back(0); // filter
    ihdr.push_back(0); // interlace
    writeChunk(png, "IHDR", ihdr.data(), ihdr.size());
    writeChunk(png, "IDAT", comp.data(), comp.size());
    writeChunk(png, "IEND", nullptr, 0);

    FILE* fp = std::fopen(path.c_str(), "wb");
    if (!fp) return false;
    bool ok = std::fwrite(png.data(), 1, png.size(), fp) == png.size();
    std::fclose(fp);
    return ok;
}

} // namespace dk4
