package pl.winyl.listening

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import pl.winyl.core.audio.Decimator
import pl.winyl.core.audio.MIC_SAMPLE_RATE

/** Dźwięk 11025 Hz; ostatnia próbka padła o [endedAtMs]. */
class Sound(val samples: FloatArray, val endedAtMs: Long)

class MicBusy : IOException("Mikrofon jest zajęty")

/**
 * Zbieranie tego przepływu włącza mikrofon, a przerwanie go wyłącza. Kolejka jest bez limitu, bo rozpoznawanie
 * bywa wolniejsze od nagrywania, a zgubiony fragment przesunąłby czas. Zgodę na mikrofon trzeba mieć wcześniej.
 */
@SuppressLint("MissingPermission")
fun microphone(context: Context, nowMs: () -> Long): Flow<Sound> = flow {
    val format = AudioFormat.ENCODING_PCM_16BIT
    val minimumBytes = AudioRecord.getMinBufferSize(MIC_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, format)
    val record = AudioRecord(
        audioSource(context),
        MIC_SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        format,
        maxOf(minimumBytes, HARDWARE_BUFFER_BYTES),
    )
    try {
        if (record.state != AudioRecord.STATE_INITIALIZED) throw MicBusy()
        record.startRecording()
        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicBusy()
        val decimator = Decimator()
        val buffer = ShortArray(CHUNK_SAMPLES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = record.read(buffer, 0, buffer.size)
            // W czasie rozmowy telefonicznej system podaje samą ciszę, zamiast zgłosić błąd.
            if (count <= 0 || record.isSilencedBySystem()) throw MicBusy()
            emit(Sound(decimator.process(buffer, count), nowMs()))
        }
    } finally {
        record.release()
    }
}.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

/** Dźwięk bez poprawiania przez telefon: odszumianie i wyrównywanie głośności są robione pod mowę i psują muzykę. */
private fun audioSource(context: Context): Int {
    val manager = context.getSystemService(AudioManager::class.java)
    val isUnprocessedSupported = manager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
    return if (isUnprocessedSupported) MediaRecorder.AudioSource.UNPROCESSED
    else MediaRecorder.AudioSource.VOICE_RECOGNITION
}

private fun AudioRecord.isSilencedBySystem() =
    Build.VERSION.SDK_INT >= 29 && activeRecordingConfiguration?.isClientSilenced == true

/** Ok. 0,1 s. */
private const val CHUNK_SAMPLES = 4096

/** Ok. 2 s zapasu, gdy system na chwilę nie da procesora. */
private const val HARDWARE_BUFFER_BYTES = 2 * 2 * MIC_SAMPLE_RATE
