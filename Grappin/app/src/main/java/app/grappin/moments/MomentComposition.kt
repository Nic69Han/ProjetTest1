package app.grappin.moments

import android.graphics.Matrix
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbMatrix
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import java.nio.ByteBuffer

/** Fades the music in and out (16-bit PCM only: anything else passes untouched). */
@OptIn(UnstableApi::class)
internal class MusicFadeProcessor(private val totalMs: Long) : BaseAudioProcessor() {
    private var frames = 0L
    private var rate = 0
    private var channels = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Inactive (the sound goes through as it is) rather than an error that would stop the whole film.
        if (inputAudioFormat.encoding != androidx.media3.common.C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        rate = inputAudioFormat.sampleRate; channels = inputAudioFormat.channelCount
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val out = replaceOutputBuffer(inputBuffer.remaining())
        val bytes = inputBuffer.remaining()
        var i = 0
        while (i + 2 * channels <= bytes) {
            val ms = frames * 1000 / rate
            val g = MomentMotion.musicGain(ms, totalMs)
            for (ch in 0 until channels) out.putShort((inputBuffer.getShort().toInt() * g).toInt().toShort())
            frames++
            i += 2 * channels
        }
        // A partial frame at the end (not expected) is copied as is.
        while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
        out.flip()
    }

    override fun onReset() { frames = 0 }
    override fun onFlush() { frames = 0 }
}

/** Turns a [RenderPlan] into a Media3 Composition: one sequence of pictures and clips, one of music. */
@OptIn(UnstableApi::class)
object MomentComposition {
    private const val FRAME_RATE = 30

    /** Zoom and pan of a photo; the time it receives is read with [MomentMotion.localMs]. */
    private class KenBurns(private val motion: Motion, private val startMs: Long, private val durationMs: Long) : MatrixTransformation {
        override fun getMatrix(presentationTimeUs: Long): Matrix {
            val local = MomentMotion.localMs(presentationTimeUs / 1000, startMs)
            val p = MomentMotion.placement(motion, if (durationMs > 0) local.toFloat() / durationMs else 0f)
            return Matrix().apply { postScale(p.scale, p.scale); postTranslate(p.dx, p.dy) }
        }
    }

    /** Fades a piece up from black at its start and down at its end (a dip to black between two pieces). */
    private class Fade(private val startMs: Long, private val durationMs: Long, private val fadeIn: Boolean, private val fadeOut: Boolean) : RgbMatrix {
        override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
            val local = MomentMotion.localMs(presentationTimeUs / 1000, startMs)
            val b = MomentMotion.brightness(local, durationMs, fadeIn, fadeOut)
            return floatArrayOf(b, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 1f)
        }
    }

    private fun visualEffects(plan: RenderPlan, motion: Motion, startMs: Long, durationMs: Long, first: Boolean, last: Boolean) =
        Effects(
            emptyList(),
            buildList {
                add(Presentation.createForWidthAndHeight(plan.width, plan.height, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
                if (motion != Motion.NONE) add(KenBurns(motion, startMs, durationMs))
                add(Fade(startMs, durationMs, fadeIn = true, fadeOut = true))
            },
        )

    /**
     * [endCard]: the picture of the end card. [music]: the audio file (null = no music). The sound of the clips is left out: the film is
     * its music. The video track carries no metadata of the originals (see MomentRenderer's muxer).
     */
    fun build(plan: RenderPlan, endCard: Uri, music: Uri?, musicDurationMs: Long): Composition {
        val tl = plan.timeline
        val items = ArrayList<EditedMediaItem>()
        var at = 0L
        tl.segments.forEachIndexed { index, s ->
            val uri = Uri.parse(s.item.location)
            val e = if (s.item.video) {
                val mi = MediaItem.Builder().setUri(uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.sourceStartMs).setEndPositionMs(s.sourceStartMs + s.durationMs).build(),
                ).build()
                EditedMediaItem.Builder(mi).setRemoveAudio(true).setEffects(visualEffects(plan, Motion.NONE, at, s.durationMs, index == 0, false)).build()
            } else {
                val mi = MediaItem.Builder().setUri(uri).setImageDurationMs(s.durationMs).build()
                EditedMediaItem.Builder(mi).setDurationUs(s.durationMs * 1000).setFrameRate(FRAME_RATE).setRemoveAudio(true)
                    .setEffects(visualEffects(plan, s.motion, at, s.durationMs, index == 0, false)).build()
            }
            items += e
            at += s.durationMs
        }
        val endItem = EditedMediaItem.Builder(MediaItem.Builder().setUri(endCard).setImageDurationMs(tl.endCardMs).build())
            .setDurationUs(tl.endCardMs * 1000).setFrameRate(FRAME_RATE).setRemoveAudio(true)
            .setEffects(visualEffects(plan, Motion.NONE, at, tl.endCardMs, false, true)).build()
        items += endItem
        val sequences = ArrayList<EditedMediaItemSequence>()
        sequences += EditedMediaItemSequence(items)
        if (music != null) {
            val total = tl.totalMs
            val avail = if (musicDurationMs > 0) musicDurationMs - tl.musicStartMs else total
            val len = minOf(total, avail.coerceAtLeast(1_000))
            val mi = MediaItem.Builder().setUri(music).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setStartPositionMs(tl.musicStartMs).setEndPositionMs(tl.musicStartMs + len).build(),
            ).build()
            val audio = EditedMediaItem.Builder(mi).setRemoveVideo(true).setEffects(Effects(listOf(MusicFadeProcessor(total)), emptyList())).build()
            // A track shorter than the film plays again until the pictures end.
            sequences += EditedMediaItemSequence.Builder(audio).setIsLooping(len < total).build()
        }
        // The film is SDR: an HDR clip (HLG / PQ from the camera) is tone-mapped. Kept as HDR, a film that starts with such a clip would
        // refuse every photo after it (SDR pictures cannot go into an HDR output).
        return Composition.Builder(sequences).setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL).build()
    }
}
