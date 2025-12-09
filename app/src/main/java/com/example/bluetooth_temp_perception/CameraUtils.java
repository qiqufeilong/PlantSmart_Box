package com.example.bluetooth_temp_perception;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.Log;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CameraUtils {
    private final Context context;
    private ImageCapture imageCapture;
    private final ExecutorService cameraExecutor;
    private final ListenableFuture<ProcessCameraProvider> cameraProviderFuture;
    private boolean isCameraInitialized = false;

    public interface PhotoCallback {
        void onPhotoSaved(Uri uri);
        void onError(String message);
    }

    public CameraUtils(Context context) {
        this.context = context;
        this.cameraExecutor = Executors.newSingleThreadExecutor();
        this.cameraProviderFuture = ProcessCameraProvider.getInstance(context);

        // 初始化相机（无预览）
        initCamera();
    }

    /**
     * 初始化相机（无预览，仅用于拍照）
     */
    private void initCamera() {
        cameraProviderFuture.addListener(() -> {
            try {
                ProcessCameraProvider cameraProvider = cameraProviderFuture.get();

                // 仅初始化拍照用例，无需预览
                imageCapture = new ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build();

                // 绑定相机生命周期（关键：使用Activity作为LifecycleOwner）
                CameraSelector cameraSelector = new CameraSelector.Builder()
                        .requireLensFacing(CameraSelector.LENS_FACING_BACK)
                        .build();

                // 解绑并重新绑定（仅绑定imageCapture）
                cameraProvider.unbindAll();
                cameraProvider.bindToLifecycle(
                        (LifecycleOwner) context,
                        cameraSelector,
                        imageCapture);

                isCameraInitialized = true;
                Log.d("CameraUtils", "相机初始化成功（无预览模式）");

            } catch (Exception e) {
                Log.e("CameraUtils", "相机初始化失败", e);
                isCameraInitialized = false;
            }
        }, ContextCompat.getMainExecutor(context));
    }

    /**
     * 拍照功能（修复：检查相机是否初始化完成）
     */
    public void takePhoto(PhotoCallback callback) {
        // 检查相机是否初始化
        if (!isCameraInitialized || imageCapture == null) {
            callback.onError("相机未准备好，请稍后重试");
            return;
        }

        // 创建文件名
        String name = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                .format(new Date());

        ContentValues contentValues = new ContentValues();
        contentValues.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        contentValues.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");

        // 适配Android 10+的Scoped Storage
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            contentValues.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/PlantSmart");
        }

        ImageCapture.OutputFileOptions outputOptions = new ImageCapture.OutputFileOptions
                .Builder(context.getContentResolver(),
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                contentValues)
                .build();

        // 执行拍照
        imageCapture.takePicture(
                outputOptions,
                ContextCompat.getMainExecutor(context),
                new ImageCapture.OnImageSavedCallback() {
                    @Override
                    public void onImageSaved(ImageCapture.OutputFileResults output) {
                        Uri savedUri = output.getSavedUri();
                        if (savedUri != null) {
                            callback.onPhotoSaved(savedUri);
                        } else {
                            callback.onError("照片保存失败：未获取到Uri");
                        }
                    }

                    @Override
                    public void onError(ImageCaptureException e) {
                        callback.onError("拍照失败: " + e.getMessage());
                    }
                }
        );
    }

    /**
     * 释放资源
     */
    public void release() {
        cameraExecutor.shutdown();
        isCameraInitialized = false;
    }

    /**
     * 检查相机是否已初始化
     */
    public boolean isCameraReady() {
        return isCameraInitialized;
    }
}