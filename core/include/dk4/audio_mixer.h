#pragma once
#include <cstdint>
#include <deque>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace dk4 {

struct BgmCommand {
    enum Action : int { NONE = 0, PLAY = 1, STOP = 2, PAUSE = 3, RESUME = 4 };
    Action action = NONE;
    int track = -1;
};

class AudioMixer {
public:
    static constexpr int OUTPUT_RATE = 44100;

    void reset();

    // Load a WAV/RIFF memory buffer and return a voice ID (0 on failure).
    uint32_t loadWavMemory(const uint8_t* data, size_t size);
    void closeVoice(uint32_t id);
    void playVoice(uint32_t id, bool loop);
    void stopVoice(uint32_t id);
    bool isVoicePlaying(uint32_t id);
    void setVoiceVolume(uint32_t id, int ds_volume); // DirectSound hundredths of dB (-10000..0)
    int getVoiceVolume(uint32_t id);

    // Pull-mode stereo int16_t mixer (safe to call from AAudio callback thread)
    void mixStereoInt16(int16_t* out_interleaved, int num_frames);

    // Master SFX volume (0.0 .. 1.0)
    void setMasterSfxGain(float gain);

    // BGM command queue (koeicda.dll -> Android MediaPlayer / host player)
    void pushBgmCommand(BgmCommand::Action action, int track = -1);
    BgmCommand pollBgmCommand();

private:
    struct Voice {
        uint32_t id = 0;
        std::vector<int16_t> pcm; // stereo interleaved at original sample_rate (or mono)
        int channels = 1;
        int sample_rate = 22050;
        double play_pos = 0.0; // in source frames
        double step = 0.5;     // sample_rate / OUTPUT_RATE
        int ds_volume = 0;     // -10000..0
        float gain = 1.0f;
        bool playing = false;
        bool loop = false;
    };

    std::mutex mutex_;
    std::unordered_map<uint32_t, Voice> voices_;
    uint32_t next_id_ = 1;
    float master_sfx_gain_ = 1.0f;
    std::deque<BgmCommand> bgm_queue_;
};

} // namespace dk4
