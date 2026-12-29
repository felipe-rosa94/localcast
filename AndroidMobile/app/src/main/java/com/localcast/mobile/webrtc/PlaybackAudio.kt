package com.localcast.mobile.webrtc

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.util.Log
import org.webrtc.audio.JavaAudioDeviceModule

private const val SAMPLE_RATE = 48000

class PlaybackAudio(
    context: Context,
    private val projection: MediaProjection,
    private val onFailure: () -> Unit
) {
    val module: JavaAudioDeviceModule = JavaAudioDeviceModule.builder(context)
        .setInputSampleRate(SAMPLE_RATE)
        .setUseStereoInput(true)
        .setAudioSource(MediaRecorder.AudioSource.MIC)
        .setUseHardwareAcousticEchoCanceler(false)
        .setUseHardwareNoiseSuppressor(false)
        .setAudioRecordStateCallback(object : JavaAudioDeviceModule.AudioRecordStateCallback {
            override fun onWebRtcAudioRecordStart() = replaceMicrophone()
            override fun onWebRtcAudioRecordStop() = module.setMicrophoneMute(true)
        })
        .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
            override fun onWebRtcAudioRecordInitError(message: String?) = fail(message)
            override fun onWebRtcAudioRecordStartError(
                code: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                message: String?
            ) = fail(message)
            override fun onWebRtcAudioRecordError(message: String?) = fail(message)
        })
        .createAudioDeviceModule()
        .apply { setMicrophoneMute(true) }

    private fun fail(message: String?) {
        Log.e(TAG, "audio failure: $message")
        onFailure()
    }

    @SuppressLint("MissingPermission", "DiscouragedPrivateApi")
    private fun replaceMicrophone() {
        module.setMicrophoneMute(true)
        var playback: AudioRecord? = null
        try {
            val holder = JavaAudioDeviceModule::class.java.getDeclaredField("audioInput")
                .apply { isAccessible = true }
                .get(module)!!
            val field = holder.javaClass.getDeclaredField("audioRecord").apply { isAccessible = true }
            val record = createPlaybackRecord()
            playback = record
            record.startRecording()
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            val microphone = field.get(holder) as AudioRecord
            field.set(holder, record)
            check(field.get(holder) === record)
            microphone.stop()
            microphone.release()
            module.setMicrophoneMute(false)
            Log.i(TAG, "playback capture active")
        } catch (e: Exception) {
            playback?.release()
            fail(e.toString())
        }
    }

    @SuppressLint("MissingPermission")
    private fun createPlaybackRecord(): AudioRecord {
        val capture = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        return AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minimum * 2, SAMPLE_RATE / 100 * 4 * 8))
            .setAudioPlaybackCaptureConfig(capture)
            .build()
    }

    private companion object {
        const val TAG = "PlaybackAudio"
    }
}
