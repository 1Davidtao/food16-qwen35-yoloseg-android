// Created for Yuke guided pot alignment capture.
package com.alibaba.mnnllm.android.chat.input

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.alibaba.mnnllm.android.R
import com.alibaba.mnnllm.android.databinding.ActivityPotGuidedCameraBinding
import com.alibaba.mnnllm.android.utils.FileUtils
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class PotGuidedCameraActivity : AppCompatActivity() {
    private lateinit var binding: ActivityPotGuidedCameraBinding
    private lateinit var outputFile: File
    private lateinit var cameraExecutor: ExecutorService
    private var imageCapture: ImageCapture? = null
    private var isCapturing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPotGuidedCameraBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val outputPath = intent.getStringExtra(EXTRA_OUTPUT_PATH)
        if (outputPath.isNullOrEmpty()) {
            finishWithCancel()
            return
        }
        outputFile = File(outputPath)
        FileUtils.ensureParentDirectoriesExist(outputFile)
        cameraExecutor = Executors.newSingleThreadExecutor()

        binding.buttonClose.setOnClickListener { finishWithCancel() }
        binding.buttonCapture.setOnClickListener { capturePhoto() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_SHORT).show()
            finishWithCancel()
            return
        }

        startCamera()
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            try {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(binding.cameraPreview.surfaceProvider)
                }
                imageCapture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setTargetRotation(binding.root.display?.rotation ?: Surface.ROTATION_0)
                    .build()

                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageCapture
                )
            } catch (exc: Exception) {
                Log.e(TAG, "Failed to start guided camera", exc)
                Toast.makeText(this, R.string.no_camera_app_found, Toast.LENGTH_SHORT).show()
                finishWithCancel()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun capturePhoto() {
        if (isCapturing) return
        val capture = imageCapture ?: return
        isCapturing = true
        binding.buttonCapture.isEnabled = false
        binding.captureProgress.visibility = View.VISIBLE

        val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()
        capture.takePicture(
            outputOptions,
            cameraExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exc: ImageCaptureException) {
                    Log.e(TAG, "Guided photo capture failed", exc)
                    runOnUiThread {
                        isCapturing = false
                        binding.buttonCapture.isEnabled = true
                        binding.captureProgress.visibility = View.GONE
                        Toast.makeText(
                            this@PotGuidedCameraActivity,
                            R.string.camera_capture_failed,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    runOnUiThread {
                        setResult(Activity.RESULT_OK)
                        finish()
                    }
                }
            }
        )
    }

    private fun finishWithCancel() {
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PotGuidedCamera"
        const val EXTRA_OUTPUT_PATH = "extra_output_path"
    }
}
