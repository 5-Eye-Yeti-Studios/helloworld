// PHAGE C native engine: the gearmulator Virus A/B/C emulation (GPLv3) driven from Kotlin,
// played through an AAudio stream.

#include <jni.h>
#include <aaudio/AAudio.h>
#include <android/log.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "virusLib/device.h"
#include "virusLib/romloader.h"
#include "virusLib/romfile.h"
#include "synthLib/plugin.h"

#define LOG_TAG "PhageC"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace
{
	constexpr int kMaxFrames = 8192;
	constexpr int kOuts = 6;	// Virus A/B/C: three stereo outputs

	struct AudioSettings
	{
		int sampleRate = 0;		// 0 = device native
		int bufferBursts = 2;	// buffer size in bursts
		int framesPerCallback = 0;	// 0 = burst size
		int perfMode = AAUDIO_PERFORMANCE_MODE_LOW_LATENCY;
		int format = AAUDIO_FORMAT_PCM_FLOAT;
		int deviceId = 0;		// 0 = default
		int sharing = AAUDIO_SHARING_MODE_EXCLUSIVE;
	};

	struct Synth
	{
		std::unique_ptr<virusLib::ROMFile> rom;
		std::unique_ptr<virusLib::Device> device;
		std::unique_ptr<synthLib::Plugin> plugin;

		std::mutex streamLock;
		AAudioStream* stream = nullptr;
		AudioSettings settings;
		std::atomic<bool> restartPending{false};

		std::vector<float> outs[kOuts];
		std::vector<float> mix;
		std::vector<synthLib::SMidiEvent> midiOutScratch;

		std::mutex midiOutLock;
		std::vector<uint8_t> midiOutBytes;	// complete messages, back to back

		std::atomic<float> gain{1.0f};
		std::atomic<float> peakL{0}, peakR{0};
		std::atomic<float> cpuLoad{0};
		std::atomic<int> xruns{0};
		std::atomic<int> actualRate{0}, actualBurst{0}, actualBuffer{0}, actualFormat{0}, actualPerf{0};
		std::atomic<int> callbacks{0};
		float scope[256] = {};
		int scopePos = 0;
		uint32_t ditherSeed = 22222;
		bool dither = true;
	};

	Synth g;

	float rnd(uint32_t& _s)
	{
		_s = _s * 1664525u + 1013904223u;
		return static_cast<float>(_s >> 8) * (1.0f / 16777216.0f);
	}

	void collectMidiOut()
	{
		g.midiOutScratch.clear();
		g.plugin->getMidiOut(g.midiOutScratch);
		if(g.midiOutScratch.empty())
			return;
		std::lock_guard lock(g.midiOutLock);
		for(const auto& e : g.midiOutScratch)
		{
			if(!e.sysex.empty())
			{
				g.midiOutBytes.insert(g.midiOutBytes.end(), e.sysex.begin(), e.sysex.end());
			}
			else if(e.a >= 0x80)
			{
				const auto st = e.a & 0xf0;
				g.midiOutBytes.push_back(e.a);
				if(st == 0xc0 || st == 0xd0) g.midiOutBytes.push_back(e.b);
				else if(e.a < 0xf0) { g.midiOutBytes.push_back(e.b); g.midiOutBytes.push_back(e.c); }
			}
		}
		if(g.midiOutBytes.size() > (1 << 20))
			g.midiOutBytes.clear();	// nobody is reading
	}

	aaudio_data_callback_result_t dataCallback(AAudioStream* _stream, void*, void* _audio, int32_t _frames)
	{
		const auto t0 = std::chrono::steady_clock::now();
		const int ch = 2;
		if(!g.plugin || _frames > kMaxFrames)
		{
			std::memset(_audio, 0, static_cast<size_t>(_frames) * ch * (AAudioStream_getFormat(_stream) == AAUDIO_FORMAT_PCM_I16 ? 2 : 4));
			return AAUDIO_CALLBACK_RESULT_CONTINUE;
		}

		synthLib::TAudioInputs ins{};
		synthLib::TAudioOutputs outs{};
		for(int i = 0; i < kOuts; ++i)
			outs[i] = g.outs[i].data();

		g.plugin->process(ins, outs, static_cast<size_t>(_frames), 120.0f, 0.0, false, false);
		collectMidiOut();

		// sum the three stereo outputs: a patch can route to any of them
		const float gain = g.gain.load();
		float pl = 0, pr = 0;
		float* m = g.mix.data();
		for(int i = 0; i < _frames; ++i)
		{
			const float l = (g.outs[0][i] + g.outs[2][i] + g.outs[4][i]) * gain;
			const float r = (g.outs[1][i] + g.outs[3][i] + g.outs[5][i]) * gain;
			m[i * 2] = l; m[i * 2 + 1] = r;
			if((i & 3) == 0) { g.scope[g.scopePos] = (l + r) * 0.5f; g.scopePos = (g.scopePos + 1) & 255; }
			pl = std::max(pl, std::fabs(l)); pr = std::max(pr, std::fabs(r));
		}
		g.peakL = std::max(pl, g.peakL.load() * 0.9f);
		g.peakR = std::max(pr, g.peakR.load() * 0.9f);

		const int n = _frames * ch;
		switch(AAudioStream_getFormat(_stream))
		{
		case AAUDIO_FORMAT_PCM_I16:
			{
				auto* o = static_cast<int16_t*>(_audio);
				for(int i = 0; i < n; ++i)
				{
					const float d = g.dither ? (rnd(g.ditherSeed) - rnd(g.ditherSeed)) : 0.0f;
					const float v = std::clamp(m[i], -1.0f, 1.0f) * 32767.0f + d;
					o[i] = static_cast<int16_t>(std::clamp(std::lrintf(v), -32768L, 32767L));
				}
			}
			break;
#if __ANDROID_API__ >= 31
		case AAUDIO_FORMAT_PCM_I24_PACKED:
			{
				auto* o = static_cast<uint8_t*>(_audio);
				for(int i = 0; i < n; ++i)
				{
					const int32_t v = static_cast<int32_t>(std::clamp(m[i], -1.0f, 1.0f) * 8388607.0f);
					o[i * 3] = static_cast<uint8_t>(v); o[i * 3 + 1] = static_cast<uint8_t>(v >> 8); o[i * 3 + 2] = static_cast<uint8_t>(v >> 16);
				}
			}
			break;
		case AAUDIO_FORMAT_PCM_I32:
			{
				auto* o = static_cast<int32_t*>(_audio);
				for(int i = 0; i < n; ++i)
					o[i] = static_cast<int32_t>(static_cast<double>(std::clamp(m[i], -1.0f, 1.0f)) * 2147483647.0);
			}
			break;
#endif
		default:
			{
				auto* o = static_cast<float*>(_audio);
				for(int i = 0; i < n; ++i)
					o[i] = std::clamp(m[i], -1.0f, 1.0f);
			}
			break;
		}

		// how much of the time we had did the emulation use?
		const auto used = std::chrono::duration<float>(std::chrono::steady_clock::now() - t0).count();
		const float budget = static_cast<float>(_frames) / static_cast<float>(std::max(1, g.actualRate.load()));
		g.cpuLoad = g.cpuLoad.load() * 0.9f + 0.1f * (used / budget);
		g.xruns = AAudioStream_getXRunCount(_stream);
		g.callbacks++;
		return AAUDIO_CALLBACK_RESULT_CONTINUE;
	}

	void closeStream()
	{
		if(g.stream)
		{
			AAudioStream_requestStop(g.stream);
			AAudioStream_close(g.stream);
			g.stream = nullptr;
		}
	}

	bool openStream();

	void errorCallback(AAudioStream*, void*, aaudio_result_t _error)
	{
		LOGE("AAudio error %d, reopening", _error);
		// can't reopen from inside the callback
		if(g.restartPending.exchange(true))
			return;
		std::thread([] {
			std::lock_guard lock(g.streamLock);
			closeStream();
			openStream();
			g.restartPending = false;
		}).detach();
	}

	bool tryOpen(int _format)
	{
		AAudioStreamBuilder* b = nullptr;
		if(AAudio_createStreamBuilder(&b) != AAUDIO_OK)
			return false;
		const auto& s = g.settings;
		AAudioStreamBuilder_setDirection(b, AAUDIO_DIRECTION_OUTPUT);
		AAudioStreamBuilder_setChannelCount(b, 2);
		AAudioStreamBuilder_setFormat(b, _format);
		AAudioStreamBuilder_setPerformanceMode(b, s.perfMode);
		AAudioStreamBuilder_setSharingMode(b, s.sharing);
		AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
		AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
		if(s.sampleRate > 0) AAudioStreamBuilder_setSampleRate(b, s.sampleRate);
		if(s.deviceId > 0) AAudioStreamBuilder_setDeviceId(b, s.deviceId);
		if(s.framesPerCallback > 0) AAudioStreamBuilder_setFramesPerDataCallback(b, s.framesPerCallback);
		AAudioStreamBuilder_setDataCallback(b, dataCallback, nullptr);
		AAudioStreamBuilder_setErrorCallback(b, errorCallback, nullptr);
		AAudioStream* st = nullptr;
		const auto r = AAudioStreamBuilder_openStream(b, &st);
		AAudioStreamBuilder_delete(b);
		if(r != AAUDIO_OK || !st)
			return false;
		g.stream = st;
		return true;
	}

	bool openStream()
	{
		if(!g.plugin)
			return false;
		// what was asked for first, then float, then 16-bit: there is always sound
		if(!tryOpen(g.settings.format) && !tryOpen(AAUDIO_FORMAT_PCM_FLOAT) && !tryOpen(AAUDIO_FORMAT_PCM_I16))
		{
			g.settings.sharing = AAUDIO_SHARING_MODE_SHARED;
			if(!tryOpen(AAUDIO_FORMAT_PCM_FLOAT))
				return false;
		}
		auto* st = g.stream;
		const int burst = AAudioStream_getFramesPerBurst(st);
		AAudioStream_setBufferSizeInFrames(st, burst * std::max(1, g.settings.bufferBursts));
		const int rate = AAudioStream_getSampleRate(st);
		g.actualRate = rate;
		g.actualBurst = burst;
		g.actualBuffer = AAudioStream_getBufferSizeInFrames(st);
		g.actualFormat = AAudioStream_getFormat(st);
		g.actualPerf = AAudioStream_getPerformanceMode(st);
		g.plugin->setHostSamplerate(static_cast<float>(rate), 0.0f);
		const int cb = AAudioStream_getFramesPerDataCallback(st);
		g.plugin->setBlockSize(static_cast<uint32_t>(cb > 0 ? cb : burst));
		AAudioStream_requestStart(st);
		LOGI("audio: %d Hz, burst %d, buffer %d, format %d, perf %d", rate, burst, g.actualBuffer.load(), g.actualFormat.load(), g.actualPerf.load());
		return true;
	}

	std::string jstr(JNIEnv* _env, jstring _s)
	{
		if(!_s) return {};
		const char* c = _env->GetStringUTFChars(_s, nullptr);
		std::string r(c);
		_env->ReleaseStringUTFChars(_s, c);
		return r;
	}
}

extern "C"
{
// Loads a Virus A/B/C ROM (.bin) or OS update (.mid) and boots the emulated synth.
// Returns "" on success, or an error message.
JNIEXPORT jstring JNICALL Java_com_phage_vc_NativeSynth_nInit(JNIEnv* _env, jclass, jstring _romPath)
{
	const auto path = jstr(_env, _romPath);
	{
		std::lock_guard lock(g.streamLock);
		closeStream();
	}
	g.plugin.reset();
	g.device.reset();
	g.rom.reset();

	auto rom = virusLib::ROMLoader::findROM(path, virusLib::DeviceModel::ABC);
	if(!rom.isValid())
		return _env->NewStringUTF("That file is not a Virus A, B or C ROM or OS update.");
	if(rom.isTIFamily())
		return _env->NewStringUTF("That is a Virus TI firmware. PHAGE C runs the Virus A, B and C.");

	synthLib::DeviceCreateParams p;
	p.romData = rom.getRomFileData();
	p.romName = rom.getFilename();
	p.customData = static_cast<uint32_t>(rom.getModel());
	p.preferredSamplerate = 0;
	p.hostSamplerate = 48000;
	try
	{
		g.device = std::make_unique<virusLib::Device>(p);
	}
	catch(const std::exception& e)
	{
		return _env->NewStringUTF((std::string("The emulator could not start: ") + e.what()).c_str());
	}
	if(!g.device->isValid())
	{
		g.device.reset();
		return _env->NewStringUTF("The emulator could not start with this ROM.");
	}
	g.rom = std::make_unique<virusLib::ROMFile>(std::move(rom));
	g.plugin = std::make_unique<synthLib::Plugin>(g.device.get(), [](synthLib::Device*) {});
	g.plugin->setMidiClockEnabled(false);
	for(auto& o : g.outs) o.assign(kMaxFrames, 0.0f);
	g.mix.assign(kMaxFrames * 2, 0.0f);
	g.midiOutScratch.reserve(256);
	return _env->NewStringUTF("");
}

JNIEXPORT jstring JNICALL Java_com_phage_vc_NativeSynth_nModel(JNIEnv* _env, jclass)
{
	return _env->NewStringUTF(g.rom ? g.rom->getModelName().c_str() : "");
}

// sampleRate (0 = native), bufferBursts, framesPerCallback (0 = burst), perfMode, format, deviceId, exclusive
JNIEXPORT jboolean JNICALL Java_com_phage_vc_NativeSynth_nStartAudio(JNIEnv*, jclass, jint _rate, jint _bursts, jint _frames,
	jint _perf, jint _format, jint _deviceId, jboolean _exclusive, jboolean _dither)
{
	std::lock_guard lock(g.streamLock);
	closeStream();
	g.settings.sampleRate = _rate;
	g.settings.bufferBursts = _bursts;
	g.settings.framesPerCallback = std::min(_frames, kMaxFrames);
	g.settings.perfMode = _perf;
	g.settings.format = _format;
	g.settings.deviceId = _deviceId;
	g.settings.sharing = _exclusive ? AAUDIO_SHARING_MODE_EXCLUSIVE : AAUDIO_SHARING_MODE_SHARED;
	g.dither = _dither;
	return openStream() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_phage_vc_NativeSynth_nStopAudio(JNIEnv*, jclass)
{
	std::lock_guard lock(g.streamLock);
	closeStream();
}

// Grow or shrink the output buffer while running (in bursts).
JNIEXPORT jint JNICALL Java_com_phage_vc_NativeSynth_nSetBufferBursts(JNIEnv*, jclass, jint _bursts)
{
	std::lock_guard lock(g.streamLock);
	if(!g.stream) return 0;
	g.settings.bufferBursts = _bursts;
	AAudioStream_setBufferSizeInFrames(g.stream, AAudioStream_getFramesPerBurst(g.stream) * std::max(1, (int)_bursts));
	g.actualBuffer = AAudioStream_getBufferSizeInFrames(g.stream);
	return g.actualBuffer.load();
}

// One complete MIDI message (short or sysex) for the emulated Virus.
JNIEXPORT void JNICALL Java_com_phage_vc_NativeSynth_nMidi(JNIEnv* _env, jclass, jbyteArray _msg)
{
	if(!g.plugin || !_msg) return;
	const auto len = _env->GetArrayLength(_msg);
	if(len <= 0) return;
	std::vector<uint8_t> b(static_cast<size_t>(len));
	_env->GetByteArrayRegion(_msg, 0, len, reinterpret_cast<jbyte*>(b.data()));
	synthLib::SMidiEvent ev(synthLib::MidiEventSource::Host);
	if(b[0] == 0xf0)
	{
		ev.sysex.assign(b.begin(), b.end());
	}
	else
	{
		ev.a = b[0];
		ev.b = len > 1 ? b[1] : 0;
		ev.c = len > 2 ? b[2] : 0;
	}
	g.plugin->addMidiEvent(ev);
}

// Everything the Virus sent since the last call (sysex dumps, parameter changes...).
JNIEXPORT jbyteArray JNICALL Java_com_phage_vc_NativeSynth_nReadMidiOut(JNIEnv* _env, jclass)
{
	std::vector<uint8_t> out;
	{
		std::lock_guard lock(g.midiOutLock);
		out.swap(g.midiOutBytes);
	}
	if(out.empty()) return nullptr;
	auto arr = _env->NewByteArray(static_cast<jsize>(out.size()));
	_env->SetByteArrayRegion(arr, 0, static_cast<jsize>(out.size()), reinterpret_cast<const jbyte*>(out.data()));
	return arr;
}

JNIEXPORT jint JNICALL Java_com_phage_vc_NativeSynth_nRomBanks(JNIEnv*, jclass)
{
	return g.rom ? static_cast<jint>(g.rom->getNumSingleBanks()) : 0;
}

JNIEXPORT jint JNICALL Java_com_phage_vc_NativeSynth_nPresetsPerBank(JNIEnv*, jclass)
{
	return g.rom ? g.rom->getPresetsPerBank() : 0;
}

// The 256 bytes of a ROM single (pages A and B), or null.
JNIEXPORT jbyteArray JNICALL Java_com_phage_vc_NativeSynth_nRomSingle(JNIEnv* _env, jclass, jint _bank, jint _prog)
{
	if(!g.rom) return nullptr;
	virusLib::ROMFile::TPreset p{};
	if(!g.rom->getSingle(_bank, _prog, p)) return nullptr;
	const auto size = std::min<size_t>(256, p.size());
	auto arr = _env->NewByteArray(static_cast<jsize>(size));
	_env->SetByteArrayRegion(arr, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte*>(p.data()));
	return arr;
}

JNIEXPORT void JNICALL Java_com_phage_vc_NativeSynth_nSetGain(JNIEnv*, jclass, jfloat _gain) { g.gain = _gain; }

JNIEXPORT jboolean JNICALL Java_com_phage_vc_NativeSynth_nSetDspClock(JNIEnv*, jclass, jint _percent)
{
	return g.plugin && g.plugin->setDspClockPercent(static_cast<uint32_t>(_percent)) ? JNI_TRUE : JNI_FALSE;
}

// rate, burst, buffer, format, perf, xruns, cpuLoad, peakL, peakR, callbacks, running
JNIEXPORT jfloatArray JNICALL Java_com_phage_vc_NativeSynth_nStatus(JNIEnv* _env, jclass)
{
	const float s[] = {
		(float)g.actualRate.load(), (float)g.actualBurst.load(), (float)g.actualBuffer.load(), (float)g.actualFormat.load(),
		(float)g.actualPerf.load(), (float)g.xruns.load(), g.cpuLoad.load(), g.peakL.load(), g.peakR.load(),
		(float)g.callbacks.load(), g.stream ? 1.0f : 0.0f
	};
	auto arr = _env->NewFloatArray(11);
	_env->SetFloatArrayRegion(arr, 0, 11, s);
	return arr;
}
}

extern "C" JNIEXPORT jstring JNICALL Java_com_phage_vc_NativeSynth_nOsVersion(JNIEnv* _env, jclass)
{
	return _env->NewStringUTF(g.rom ? g.rom->getOsVersion().c_str() : "");
}

extern "C" JNIEXPORT void JNICALL Java_com_phage_vc_NativeSynth_nScope(JNIEnv* _env, jclass, jfloatArray _out)
{
	float tmp[256];
	const int p = g.scopePos;
	for(int i = 0; i < 256; ++i) tmp[i] = g.scope[(p + i) & 255];
	_env->SetFloatArrayRegion(_out, 0, 256, tmp);
}
