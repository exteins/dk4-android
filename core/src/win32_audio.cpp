#include "dk4/win32_env.h"
#include <cstdio>

namespace dk4 {

void Win32Env::registerAudioApis() {
    // =========================================================================
    // koeicda.dll (ALL EXPORTS ARE CDECL! Caller cleans stack -> arg_bytes = 0)
    // =========================================================================
    registerApi("koeicda.dll", "CDAudioInitialize", [this](X86Cpu& c) {
        cda_current_track = -1;
        cda_playing = false;
        cda_paused = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioTerminate", [this](X86Cpu& c) {
        cda_playing = false;
        cda_paused = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioOpen", [this](X86Cpu& c) {
        // Returns non-negative drive/device handle (0 = first virtual CD drive)
        c.hleReturn(0, 0);
    });
    registerApi("koeicda.dll", "CDAudioClose", [this](X86Cpu& c) {
        cda_playing = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioPlayTrack", [this](X86Cpu& c) {
        // cdecl: (int dev, int track, ...)
        int track = static_cast<int>(c.arg(1));
        cda_current_track = track;
        cda_playing = true;
        cda_paused = false;
        cda_start_tick = getTickCount();
        std::printf("[AUDIO] CDAudioPlayTrack(dev=%u, track=%d)\n", c.arg(0), track);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioNextPlayTrack", [this](X86Cpu& c) {
        int track = static_cast<int>(c.arg(1));
        cda_current_track = track;
        cda_playing = true;
        cda_paused = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioStop", [this](X86Cpu& c) {
        cda_playing = false;
        cda_paused = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioPause", [this](X86Cpu& c) {
        cda_paused = true;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioResume", [this](X86Cpu& c) {
        cda_paused = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioIsPlaying", [this](X86Cpu& c) {
        c.hleReturn(cda_playing && !cda_paused ? 1u : 0u, 0);
    });
    registerApi("koeicda.dll", "CDAudioGetPlayingPos", [this](X86Cpu& c) {
        uint32_t out_ptr = c.arg(1);
        if (out_ptr) mem.write32(out_ptr, 0);
        c.hleReturn(cda_playing ? 1u : 0u, 0);
    });

    // =========================================================================
    // Koeidsnd.dll (ALL EXPORTS ARE CDECL! Caller cleans stack -> arg_bytes = 0)
    // =========================================================================
    registerApi("koeidsnd.dll", "DSoundInitialize", [this](X86Cpu& c) {
        // int DSoundInitialize(HWND hwnd, ...) -> returns non-zero handle / TRUE
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundTerminate", [this](X86Cpu& c) {
        dsound_slots.clear();
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundOpenMem", [this](X86Cpu& c) {
        // DSoundOpenMem(void* obj, void* mem_ptr, uint32_t size) or (mem_ptr, size)
        uint32_t id = next_dsound_id++;
        DSoundSlot slot;
        slot.id = id;
        dsound_slots[id] = std::move(slot);
        c.hleReturn(id, 0);
    });
    registerApi("koeidsnd.dll", "DSoundClose", [this](X86Cpu& c) {
        dsound_slots.erase(c.arg(0));
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundPlay", [this](X86Cpu& c) {
        uint32_t id = c.arg(0);
        auto it = dsound_slots.find(id);
        if (it != dsound_slots.end()) {
            it->second.playing = true;
            it->second.loop = (c.arg(1) != 0);
        }
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundStop", [this](X86Cpu& c) {
        auto it = dsound_slots.find(c.arg(0));
        if (it != dsound_slots.end()) it->second.playing = false;
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundIsPlaying", [this](X86Cpu& c) {
        auto it = dsound_slots.find(c.arg(0));
        c.hleReturn((it != dsound_slots.end() && it->second.playing) ? 1u : 0u, 0);
    });
    registerApi("koeidsnd.dll", "DSoundSetVolume", [this](X86Cpu& c) {
        auto it = dsound_slots.find(c.arg(0));
        if (it != dsound_slots.end()) it->second.volume = static_cast<int>(c.arg(1));
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundGetVolume", [this](X86Cpu& c) {
        auto it = dsound_slots.find(c.arg(0));
        c.hleReturn((it != dsound_slots.end()) ? static_cast<uint32_t>(it->second.volume) : 0u, 0);
    });

    // =========================================================================
    // winmm.dll / _inmm.dll (ALL STDCALL!)
    // =========================================================================
    registerApi("winmm.dll", "timeGetTime", [this](X86Cpu& c) {
        c.hleReturn(getTickCount(), 0);
    });
    registerApi("winmm.dll", "mixerGetNumDevs", [](X86Cpu& c) {
        c.hleReturn(0, 0); // 0 hardware mixers -> cleanly skips mixer volume probe
    });
    registerApi("winmm.dll", "mixerOpen", [this](X86Cpu& c) {
        uint32_t phmx = c.arg(0);
        if (phmx) mem.write32(phmx, 0x5001u);
        c.hleReturn(0, 20); // MMSYSERR_NOERROR
    });
    registerApi("winmm.dll", "mixerClose", [](X86Cpu& c) {
        c.hleReturn(0, 4);
    });
    registerApi("winmm.dll", "mixerGetDevCapsA", [](X86Cpu& c) {
        c.hleReturn(0, 12);
    });
    registerApi("winmm.dll", "mixerGetLineInfoA", [](X86Cpu& c) {
        c.hleReturn(1, 12); // MMSYSERR_ERROR
    });
    registerApi("winmm.dll", "mixerGetLineControlsA", [](X86Cpu& c) {
        c.hleReturn(1, 12);
    });
    registerApi("winmm.dll", "mixerGetControlDetailsA", [](X86Cpu& c) {
        c.hleReturn(1, 12);
    });
    registerApi("winmm.dll", "mixerSetControlDetails", [](X86Cpu& c) {
        c.hleReturn(0, 12);
    });
}

} // namespace dk4
