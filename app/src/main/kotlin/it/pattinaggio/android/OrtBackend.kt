package it.pattinaggio.android

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import it.pattinaggio.core.FrameImage
import it.pattinaggio.core.PoseBackend
import it.pattinaggio.core.PoseOutput
import it.pattinaggio.core.RtmPoseCodec
import it.pattinaggio.core.YoloxCodec
import java.io.File
import java.nio.FloatBuffer

/**
 * Collega i due modelli ONNX (rilevatore YOLOX e posa RTMPose Halpe-26) al
 * modulo core. Le misure sul telefono dicono: CPU con XNNPACK, 4 thread.
 * Le dimensioni di ingresso si leggono dai modelli stessi, quindi vanno bene
 * sia le varianti leggere sia quelle pesanti.
 */
class OrtBackend(detectorFile: File, poseFile: File, threads: Int = 4, detectorThreads: Int = threads) : PoseBackend, AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val det: OrtSession
    private val pose: OrtSession
    private val detInName: String
    private val poseInName: String
    val detH: Int
    val detW: Int
    val poseH: Int
    val poseW: Int

    init {
        fun open(f: File, threads: Int): OrtSession {
            val o = OrtSession.SessionOptions()
            o.setIntraOpNumThreads(threads)
            o.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            return env.createSession(f.absolutePath, o)
        }
        det = open(detectorFile, detectorThreads)
        pose = open(poseFile, threads)
        detInName = det.inputNames.first()
        poseInName = pose.inputNames.first()
        val ds = (det.inputInfo[detInName]!!.info as TensorInfo).shape
        val ps = (pose.inputInfo[poseInName]!!.info as TensorInfo).shape
        require(ds.size == 4 && ps.size == 4) { "i modelli devono avere ingresso a 4 dimensioni" }
        detH = ds[2].toInt(); detW = ds[3].toInt()
        poseH = ps[2].toInt(); poseW = ps[3].toInt()
        require(detH > 0 && detW > 0 && poseH > 0 && poseW > 0) { "dimensioni di ingresso non fisse nei modelli" }
    }

    override fun detect(frame: FrameImage): List<DoubleArray> {
        val prep = YoloxCodec.preprocess(frame, detH, detW)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(prep.input), longArrayOf(1, 3, detH.toLong(), detW.toLong())).use { t ->
            det.run(mapOf(detInName to t)).use { r ->
                val out = r[0] as OnnxTensor
                val shape = (out.info as TensorInfo).shape
                val cols = shape[shape.size - 1].toInt()
                val n = shape[shape.size - 2].toInt()
                val buf = out.floatBuffer
                val arr = FloatArray(buf.remaining()); buf.get(arr)
                return YoloxCodec.postprocess(arr, n, cols, detH, detW, prep.ratio).map { it.toArray() }
            }
        }
    }

    override fun pose(frame: FrameImage, bbox: DoubleArray): PoseOutput {
        val prep = RtmPoseCodec.preprocess(frame, bbox, poseW, poseH)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(prep.input), longArrayOf(1, 3, poseH.toLong(), poseW.toLong())).use { t ->
            pose.run(mapOf(poseInName to t)).use { r ->
                val sx = r[0] as OnnxTensor
                val sy = r[1] as OnnxTensor
                val xs = (sx.info as TensorInfo).shape
                val ys = (sy.info as TensorInfo).shape
                val k = xs[1].toInt()
                val wx = xs[2].toInt()
                val wy = ys[2].toInt()
                val bx = sx.floatBuffer; val ax = FloatArray(bx.remaining()); bx.get(ax)
                val by = sy.floatBuffer; val ay = FloatArray(by.remaining()); by.get(ay)
                val d = RtmPoseCodec.decode(ax, ay, k, wx, wy, prep.center, prep.scale, poseW, poseH)
                return PoseOutput(d.xy, d.scores)
            }
        }
    }

    override fun close() {
        det.close(); pose.close()
    }
}
