package com.fastshare.app.camera

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import com.fastshare.app.BuildConfig
import com.fastshare.app.gesture.HandFrame
import com.fastshare.app.gesture.HandObservation
import com.fastshare.app.gesture.HandObservationMapper
import com.fastshare.app.gesture.Landmark
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Front camera + MediaPipe Hand Landmarker (LIVE_STREAM) feeding [HandObservation]s.
 *
 * Privacy and lifecycle rules:
 * - The camera runs only between [start] and [stop]; ON_STOP of the owner stops it.
 * - Frames are analysed in memory and released at once. Nothing is recorded or uploaded.
 * - Analysis keeps only the latest frame on one worker thread, closed in [stop].
 *
 * Not verified on a physical device yet (no phone attached); see docs/HARDWARE_TEST_PROTOCOL.md.
 */
class HandTrackingController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val mapper: HandObservationMapper,
    private val onObservation: (HandObservation) -> Unit,
    private val onError: (Throwable) -> Unit,
    private val delegate: Delegate = Delegate.CPU
) : DefaultLifecycleObserver {

    private var executor: ExecutorService? = null
    private var resources: TrackingResources? = null

    @Volatile
    private var landmarker: HandLandmarker? = null
    private var provider: ProcessCameraProvider? = null
    private var analysis: ImageAnalysis? = null
    private var cameraState: LiveData<CameraState>? = null
    private var stateObserver: Observer<CameraState>? = null
    private val rotation = AtomicInteger(0)
    private var lastTimestampMs = 0L

    // Each start() is one generation; results of a stopped generation are dropped (audit B-2).
    private val generation = AtomicInteger(0)
    private val resultLock = Any()

    val stats = FrameStats()

    @Volatile
    var isRunning: Boolean = false
        private set

    /** Call on the main thread. */
    /** [previewView] null: no on-screen preview, the camera only feeds hand tracking. */
    fun start(previewView: PreviewView? = null) {
        if (isRunning) return
        isRunning = true
        val gen = generation.incrementAndGet()
        lifecycleOwner.lifecycle.addObserver(this)
        val exec = Executors.newSingleThreadExecutor()
        executor = exec
        val res = TrackingResources(exec)
        resources = res
        try {
            val lm = createLandmarker(gen)
            landmarker = lm
            res.landmarker = AutoCloseable { lm.close() }
        } catch (e: Exception) {
            stop()
            onError(CameraFailureException(CameraFailure.MODEL, e))
            return
        } catch (e: LinkageError) {
            // ExceptionInInitializerError / UnsatisfiedLinkError from the MediaPipe native graph.
            stop()
            onError(CameraFailureException(CameraFailure.MODEL, e))
            return
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (!isRunning) return@addListener
            try {
                val p = future.get()
                provider = p
                val preview = previewView?.let { v ->
                    Preview.Builder().build().also { it.setSurfaceProvider(v.surfaceProvider) }
                }
                val a = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                a.setAnalyzer(exec) { proxy -> analyze(proxy) }
                analysis = a
                p.unbindAll()
                if (!p.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) throw CameraFailureException(CameraFailure.NO_CAMERA)
                val camera = if (preview != null) {
                    p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, preview, a)
                } else {
                    p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_FRONT_CAMERA, a)
                }
                val live = camera.cameraInfo.cameraState
                val observer = Observer<CameraState> { state -> onCameraState(state) }
                live.observe(lifecycleOwner, observer)
                cameraState = live
                stateObserver = observer
                res.attachBinder { p.unbindAll() }
            } catch (e: Exception) {
                stop()
                onError(e)
            }
        }, ContextCompat.getMainExecutor(context))
    }

    /** Call on the main thread. Safe to call repeatedly. */
    fun stop() {
        isRunning = false
        synchronized(resultLock) {
            generation.incrementAndGet()
            mapper.reset()
        }
        stateObserver?.let { cameraState?.removeObserver(it) }
        stateObserver = null
        cameraState = null
        analysis?.clearAnalyzer()
        analysis = null
        provider?.unbindAll()
        provider = null
        // Unbind, then close the landmarker on the analysis thread after any frame still running, once (audit B-2).
        landmarker = null
        executor = null
        resources?.release()
        resources = null
        stats.reset()
        lifecycleOwner.lifecycle.removeObserver(this)
    }

    /** A camera taken by another app or blocked by policy stops Hand Mode with a typed error. */
    private fun onCameraState(state: CameraState) {
        val error = state.error ?: return
        val kind = CameraFailures.fromStateError(error.code) ?: return
        if (!isRunning) return
        stop()
        onError(CameraFailureException(kind, error.cause))
    }

    override fun onStop(owner: LifecycleOwner) {
        stop()
    }

    /** GPU is tried only on SUPPORTED devices; if it cannot start, fall back to CPU. */
    private fun createLandmarker(gen: Int): HandLandmarker = try {
        buildLandmarker(delegate, gen)
    } catch (e: Exception) {
        if (delegate == Delegate.GPU) buildLandmarker(Delegate.CPU, gen) else throw e
    } catch (e: LinkageError) {
        if (delegate == Delegate.GPU) buildLandmarker(Delegate.CPU, gen) else throw e
    }

    private fun buildLandmarker(useDelegate: Delegate, gen: Int): HandLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .setDelegate(useDelegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ -> onResult(result, gen) }
            .setErrorListener { e -> onError(e) }
            .build()
        return HandLandmarker.createFromOptions(context, options)
    }

    private fun analyze(proxy: ImageProxy) {
        try {
            val lm = landmarker ?: return
            if (!isRunning) return
            rotation.set(proxy.imageInfo.rotationDegrees)
            val bitmap = proxy.toBitmap()
            var ts = SystemClock.uptimeMillis()
            if (ts <= lastTimestampMs) ts = lastTimestampMs + 1
            lastTimestampMs = ts
            stats.onSubmit(ts, SystemClock.uptimeMillis())
            lm.detectAsync(BitmapImageBuilder(bitmap).build(), ts)
        } catch (e: Exception) {
            onError(e)
        } finally {
            proxy.close()
        }
    }

    private fun onResult(result: HandLandmarkerResult, gen: Int) {
        synchronized(resultLock) {
            // A result of a stopped session must never reach the gesture machine (audit B-2).
            if (gen != generation.get() || !isRunning) return
            val ts = result.timestampMs()
            stats.onResult(ts, SystemClock.uptimeMillis())
            val hands = result.landmarks()
            val observation = if (hands.isEmpty() || hands[0].size != HandFrame.LANDMARK_COUNT) {
                mapper.noHand(ts)
            } else {
                val points = hands[0].map { Landmark(it.x().toDouble(), it.y().toDouble(), it.z().toDouble()) }
                // MediaPipe already filters by hand presence; handedness score is its classification confidence.
                val score = result.handedness().firstOrNull()?.firstOrNull()?.score()?.toDouble() ?: 0.0
                mapper.map(HandFrame(points, score, ts), rotation.get(), mirror = true, leadMs = predictionLeadMs())
            }
            if (BuildConfig.DEBUG) {
                val fps = stats.fps()
                val latency = stats.meanLatencyMs()
                if (fps != null && latency != null && ts % 60L == 0L) Log.d(TAG, "measured fps=%.1f latencyMs=%.1f".format(fps, latency))
            }
            onObservation(observation)
        }
    }

    /** Look-ahead that hides the measured frame-to-result latency; the pose tracker caps it at 50 ms. */
    private fun predictionLeadMs(): Long = stats.meanLatencyMs()?.toLong() ?: 0L

    companion object {
        const val MODEL_ASSET = "hand_landmarker.task"
        private const val TAG = "HandTracking"
    }
}
