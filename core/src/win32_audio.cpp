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
        audio_mixer.pushBgmCommand(BgmCommand::STOP);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioOpen", [](X86Cpu& c) {
        c.hleReturn(0, 0);
    });
    registerApi("koeicda.dll", "CDAudioClose", [this](X86Cpu& c) {
        cda_playing = false;
        audio_mixer.pushBgmCommand(BgmCommand::STOP);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioPlayTrack", [this](X86Cpu& c) {
        int track = static_cast<int>(c.arg(1));
        cda_current_track = track;
        cda_playing = true;
        cda_paused = false;
        cda_start_tick = getTickCount();
        audio_mixer.pushBgmCommand(BgmCommand::PLAY, track);
        std::printf("[AUDIO] CDAudioPlayTrack(dev=%u, track=%d)\n", c.arg(0), track);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioNextPlayTrack", [this](X86Cpu& c) {
        int track = static_cast<int>(c.arg(1));
        cda_current_track = track;
        cda_playing = true;
        cda_paused = false;
        audio_mixer.pushBgmCommand(BgmCommand::PLAY, track);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioStop", [this](X86Cpu& c) {
        cda_playing = false;
        cda_paused = false;
        audio_mixer.pushBgmCommand(BgmCommand::STOP);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioPause", [this](X86Cpu& c) {
        cda_paused = true;
        audio_mixer.pushBgmCommand(BgmCommand::PAUSE);
        c.hleReturn(1, 0);
    });
    registerApi("koeicda.dll", "CDAudioResume", [this](X86Cpu& c) {
        cda_paused = false;
        audio_mixer.pushBgmCommand(BgmCommand::RESUME);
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
    // Verified calling signatures:
    //   DSoundInitialize(hwnd, flags) -> hDSound
    //   DSoundOpenMem(hDSound, lpWavMem, dwSize) -> hVoice
    //   DSoundPlay(hVoice, bLoop)
    //   DSoundStop(hVoice) / DSoundClose(hVoice) / DSoundIsPlaying(hVoice)
    //   DSoundSetVolume(hVoice, vol) / DSoundGetVolume(hVoice)
    // =========================================================================
    registerApi("koeidsnd.dll", "DSoundInitialize", [](X86Cpu& c) {
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundTerminate", [this](X86Cpu& c) {
        audio_mixer.reset();
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundOpenMem", [this](X86Cpu& c) {
        uint32_t wav_ptr = c.arg(1);
        uint32_t wav_sz = c.arg(2);
        const uint8_t* raw = (wav_ptr && wav_sz > 0) ? mem.ptr(wav_ptr, wav_sz) : nullptr;
        uint32_t id = audio_mixer.loadWavMemory(raw, raw ? wav_sz : 0);
        c.hleReturn(id, 0);
    });
    registerApi("koeidsnd.dll", "DSoundClose", [this](X86Cpu& c) {
        audio_mixer.closeVoice(c.arg(0));
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundPlay", [this](X86Cpu& c) {
        audio_mixer.playVoice(c.arg(0), c.arg(1) != 0);
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundStop", [this](X86Cpu& c) {
        audio_mixer.stopVoice(c.arg(0));
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundIsPlaying", [this](X86Cpu& c) {
        c.hleReturn(audio_mixer.isVoicePlaying(c.arg(0)) ? 1u : 0u, 0);
    });
    registerApi("koeidsnd.dll", "DSoundSetVolume", [this](X86Cpu& c) {
        audio_mixer.setVoiceVolume(c.arg(0), static_cast<int>(c.arg(1)));
        c.hleReturn(1, 0);
    });
    registerApi("koeidsnd.dll", "DSoundGetVolume", [this](X86Cpu& c) {
        c.hleReturn(static_cast<uint32_t>(audio_mixer.getVoiceVolume(c.arg(0))), 0);
    });

    // =========================================================================
    // winmm.dll / _inmm.dll (ALL STDCALL!)
    // =========================================================================
    registerApi("winmm.dll", "timeGetTime", [this](X86Cpu& c) {
        c.hleReturn(getTickCount(), 0);
    });
    registerApi("winmm.dll", "mixerGetNumDevs", [](X86Cpu& c) {
        c.hleReturn(0, 0);
    });
    registerApi("winmm.dll", "mixerOpen", [this](X86Cpu& c) {
        uint32_t phmx = c.arg(0);
        if (phmx) mem.write32(phmx, 0x5001u);
        c.hleReturn(0, 20);
    });
    registerApi("winmm.dll", "mixerClose", [](X86Cpu& c) { c.hleReturn(0, 4); });
    registerApi("winmm.dll", "mixerGetDevCapsA", [](X86Cpu& c) { c.hleReturn(0, 12); });
    registerApi("winmm.dll", "mixerGetLineInfoA", [](X86Cpu& c) { c.hleReturn(1, 12); });
    registerApi("winmm.dll", "mixerGetLineControlsA", [](X86Cpu& c) { c.hleReturn(1, 12); });
    registerApi("winmm.dll", "mixerGetControlDetailsA", [](X86Cpu& c) { c.hleReturn(1, 12); });
    registerApi("winmm.dll", "mixerSetControlDetails", [](X86Cpu& c) { c.hleReturn(0, 12); });
}

} // namespace dk4
