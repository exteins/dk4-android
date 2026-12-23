#pragma once
#include "dk4/audio_mixer.h"
#include <atomic>

namespace dk4 {

// Lightweight Android AAudio pull-mode output loaded dynamically via dlopen("libaaudio.so")
// (zero link-time dependency on API 26+, gracefully no-ops on older Android APIs).
class AAudioOutput {
public:
    AAudioOutput() = default;
    ~AAudioOutput() { stop(); }

    bool start(AudioMixer* mixer);
    void stop();
    void setPaused(bool paused);

private:
    bool openStream();
    void closeStream();

    AudioMixer* mixer_ = nullptr;
    void* lib_ = nullptr;
    void* stream_ = nullptr;
    std::atomic<bool> running_{false};
    std::atomic<bool> paused_{false};
};

} // namespace dk4
