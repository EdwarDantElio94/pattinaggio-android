package it.pattinaggio.android

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import it.pattinaggio.core.FrameImage

/** Lettura in sequenza dei fotogrammi di un video, con fps e numero di fotogrammi. */
class VideoFrames(private val context: Context, private val uri: Uri) : AutoCloseable {

    val frameCount: Int
    val fps: Double
    private val retriever = MediaMetadataRetriever()

    init {
        // Conto i fotogrammi e ricavo gli fps dai tempi del file (senza decodificare).
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, uri, null)
            var track = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { track = i; break }
            }
            require(track >= 0) { "il file non contiene un video" }
            ex.selectTrack(track)
            var n = 0
            var minT = Long.MAX_VALUE
            var maxT = Long.MIN_VALUE
            while (true) {
                val t = ex.sampleTime
                if (t < 0) break
                n++
                if (t < minT) minT = t
                if (t > maxT) maxT = t
                if (!ex.advance()) break
            }
            frameCount = n
            fps = if (n > 1 && maxT > minT) (n - 1) * 1_000_000.0 / (maxT - minT) else 30.0
        } finally {
            ex.release()
        }
        retriever.setDataSource(context, uri)
    }

    fun frame(index: Int): FrameImage? {
        val bmp = if (Build.VERSION.SDK_INT >= 28) retriever.getFrameAtIndex(index)
        else retriever.getFrameAtTime((index / fps * 1_000_000).toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
        bmp ?: return null
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        return FrameImage(px, w, h)
    }

    override fun close() { retriever.release() }
}
