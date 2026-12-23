#pragma once
#include <cstdint>
#include <string>
#include <vector>

namespace dk4 {

// Writes an ARGB8888 pixel buffer (0xAARRGGBB) to a standard 24-bit/32-bit PNG file using zlib.
bool writePngArgb(const std::string& path, int width, int height, const std::vector<uint32_t>& argb);

} // namespace dk4
