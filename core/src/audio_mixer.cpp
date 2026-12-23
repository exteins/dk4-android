#include "dk4/audio_mixer.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace dk4 {

namespace {

inline uint16_t rd16(const uint8_t* p) {
    uint16_t v;
    std::memcpy(&v, p, 2);
    return v;
}

inline uint32_t rd32(const uint8_t* p) {
    uint32_t v;
    std::memcpy(&v, p, 4);
    return v;
}

float dsVolumeToGain(int ds_vol) {
    if (ds_vol <= -10000) return 0.0f;
    if (ds_vol >= 0) return 1.0f;
    // DirectSound volume is in hundredths of dB: gain = 10^(ds_vol / 2000.0)
    return std::pow(10.0f, static_cast<float>(ds_vol) / 2000.0f);
}

} // namespace

void AudioMixer::reset() {
    std::lock_guard<std::mutex> lk(mutex_);
    voices_.clear();
    next_id_ = 1;
    bgm_queue_.clear();
}

uint32_t AudioMixer::loadWavMemory(const uint8_t* data, size_t size) {
    std::lock_guard<std::mutex> lk(mutex_);
    uint32_t id = next_id_++;
    Voice v;
    v.id = id;

    if (data && size >= 44 && std::memcmp(data, "RIFF", 4) == 0 && std::memcmp(data + 8, "WAVE", 4) == 0) {
        int channels = 1, sample_rate = 22050, bits = 16;
        uint16_t audio_fmt = 1;
        const uint8_t* pcm_ptr = nullptr;
        uint32_t pcm_bytes = 0;

        size_t pos = 12;
        while (pos + 8 <= size) {
            uint32_t csize = rd32(data + pos + 4);
            size_t body = pos + 8;
            if (body + csize > size) csize = static_cast<uint32_t>(size - body);
            if (std::memcmp(data + pos, "fmt ", 4) == 0 && csize >= 16) {
                audio_fmt = rd16(data + body + 0);
                channels = rd16(data + body + 2);
                sample_rate = static_cast<int>(rd32(data + body + 4));
                bits = rd16(data + body + 14);
            } else if (std::memcmp(data + pos, "data", 4) == 0) {
                pcm_ptr = data + body;
                pcm_bytes = csize;
            }
            pos = body + csize + (csize & 1u);
        }

        if (audio_fmt == 1 && pcm_ptr && pcm_bytes > 0 && (channels == 1 || channels == 2) && sample_rate > 0) {
            v.channels = channels;
            v.sample_rate = sample_rate;
            v.step = static_cast<double>(sample_rate) / static_cast<double>(OUTPUT_RATE);
            if (bits == 16) {
                size_t samples = pcm_bytes / 2;
                v.pcm.resize(samples);
                std::memcpy(v.pcm.data(), pcm_ptr, samples * 2);
            } else if (bits == 8) {
                v.pcm.resize(pcm_bytes);
                for (size_t i = 0; i < pcm_bytes; ++i) {
                    v.pcm[i] = static_cast<int16_t>((static_cast<int>(pcm_ptr[i]) - 128) << 8);
                }
            }
        }
    }

    voices_[id] = std::move(v);
    return id;
}

void AudioMixer::closeVoice(uint32_t id) {
    std::lock_guard<std::mutex> lk(mutex_);
    voices_.erase(id);
}

void AudioMixer::playVoice(uint32_t id, bool loop) {
    std::lock_guard<std::mutex> lk(mutex_);
    auto it = voices_.find(id);
    if (it == voices_.end()) return;
    it->second.play_pos = 0.0;
    it->second.loop = loop;
    it->second.playing = !it->second.pcm.empty();
}

void AudioMixer::stopVoice(uint32_t id) {
    std::lock_guard<std::mutex> lk(mutex_);
    auto it = voices_.find(id);
    if (it != voices_.end()) it->second.playing = false;
}

bool AudioMixer::isVoicePlaying(uint32_t id) {
    std::lock_guard<std::mutex> lk(mutex_);
    auto it = voices_.find(id);
    return (it != voices_.end() && it->second.playing);
}

void AudioMixer::setVoiceVolume(uint32_t id, int ds_volume) {
    std::lock_guard<std::mutex> lk(mutex_);
    auto it = voices_.find(id);
    if (it != voices_.end()) {
        it->second.ds_volume = ds_volume;
        it->second.gain = dsVolumeToGain(ds_volume);
    }
}

int AudioMixer::getVoiceVolume(uint32_t id) {
    std::lock_guard<std::mutex> lk(mutex_);
    auto it = voices_.find(id);
    return (it != voices_.end()) ? it->second.ds_volume : 0;
}

void AudioMixer::setMasterSfxGain(float gain) {
    std::lock_guard<std::mutex> lk(mutex_);
    master_sfx_gain_ = std::clamp(gain, 0.0f, 1.0f);
}

void AudioMixer::mixStereoInt16(int16_t* out_interleaved, int num_frames) {
    if (!out_interleaved || num_frames <= 0) return;
    std::memset(out_interleaved, 0, static_cast<size_t>(num_frames) * 4);

    std::lock_guard<std::mutex> lk(mutex_);
    if (master_sfx_gain_ <= 0.0001f) return;

    for (int f = 0; f < num_frames; ++f) {
        float acc_l = 0.0f;
        float acc_r = 0.0f;
        for (auto& kv : voices_) {
            Voice& v = kv.second;
            if (!v.playing || v.pcm.empty()) continue;
            size_t total_frames = v.pcm.size() / static_cast<size_t>(v.channels);
            if (total_frames == 0) { v.playing = false; continue; }

            size_t idx = static_cast<size_t>(v.play_pos);
            if (idx >= total_frames) {
                if (v.loop) {
                    v.play_pos = std::fmod(v.play_pos, static_cast<double>(total_frames));
                    idx = static_cast<size_t>(v.play_pos);
                } else {
                    v.playing = false;
                    continue;
                }
            }
            float g = v.gain * master_sfx_gain_;
            if (v.channels == 1) {
                float s = static_cast<float>(v.pcm[idx]) * g;
                acc_l += s;
                acc_r += s;
            } else {
                acc_l += static_cast<float>(v.pcm[idx * 2 + 0]) * g;
                acc_r += static_cast<float>(v.pcm[idx * 2 + 1]) * g;
            }
            v.play_pos += v.step;
        }
        int il = std::clamp(static_cast<int>(acc_l), -32768, 32767);
        int ir = std::clamp(static_cast<int>(acc_r), -32768, 32767);
        out_interleaved[f * 2 + 0] = static_cast<int16_t>(il);
        out_interleaved[f * 2 + 1] = static_cast<int16_t>(ir);
    }
}

void AudioMixer::pushBgmCommand(BgmCommand::Action action, int track) {
    std::lock_guard<std::mutex> lk(mutex_);
    bgm_queue_.push_back({action, track});
}

BgmCommand AudioMixer::pollBgmCommand() {
    std::lock_guard<std::mutex> lk(mutex_);
    if (bgm_queue_.empty()) return {BgmCommand::NONE, -1};
    BgmCommand cmd = bgm_queue_.front();
    bgm_queue_.pop_front();
    return cmd;
}

} // namespace dk4
