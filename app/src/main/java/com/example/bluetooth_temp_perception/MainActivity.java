package com.example.bluetooth_temp_perception;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.bumptech.glide.Glide;
import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.components.Description;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.interfaces.datasets.ILineDataSet;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {
    // SPP协议固定UUID（蓝牙串口）
    private static final UUID UUID_SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final int REQUEST_DEVICE_LIST = 1001;
    private static final int PERMISSION_REQUEST_CODE = 1000;

    // 相机/相册相关
    private CameraUtils cameraUtils;
    private ImageView ivPreview;
    private Button selectImageBtn;
    // 权限请求码
    private static final int REQUEST_CAMERA_PERMISSION = 2000;
    private static final int REQUEST_STORAGE_PERMISSION = 2001;
    private static final int PICK_IMAGE_FROM_ALBUM = 3000;
    // 整合所有需要的存储权限
    private static final String[] STORAGE_PERMISSIONS = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            ? new String[]{Manifest.permission.READ_MEDIA_IMAGES}
            : new String[]{Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE};

    // UI控件
    private TextView tvTemp, tvHumidity, tvStatus;
    private LineChart chart;

    // 蓝牙相关
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothSocket bluetoothSocket;
    private InputStream inputStream;
    private String deviceMac;

    // 数据解析+绘图
    private Handler handler = new Handler(Looper.getMainLooper());
    private List<String> buffer = new ArrayList<>();
    private List<Entry> tempEntries = new ArrayList<>();
    private List<Entry> humidityEntries = new ArrayList<>();
    private float xValue = 0f;
    private static final int MAX_POINTS = 50;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 绑定控件
        tvTemp = findViewById(R.id.tv_temp);
        tvHumidity = findViewById(R.id.tv_humidity);
        tvStatus = findViewById(R.id.tv_status);
        chart = findViewById(R.id.chart);
        ivPreview = findViewById(R.id.iv_preview);
        selectImageBtn = findViewById(R.id.btn_take_photo);

        // 初始化图表
        initChart();

        // 先检查蓝牙权限，再初始化图片相关功能
        checkBluetoothAndPermissions();

        // 初始化相机工具类
        cameraUtils = new CameraUtils(this);

        // 检查并申请图片相关权限（相机+存储）
        checkImagePermissions();

        // 设置选择图片按钮点击事件
        selectImageBtn.setOnClickListener(v -> showImageSelectDialog());
    }

    /**
     * 检查图片相关权限（相机+存储）
     */
    private void checkImagePermissions() {
        // 检查相机权限
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA},
                    REQUEST_CAMERA_PERMISSION);
        }

        // 检查存储权限
        boolean storagePermissionGranted = true;
        for (String perm : STORAGE_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                storagePermissionGranted = false;
                break;
            }
        }
        if (!storagePermissionGranted) {
            ActivityCompat.requestPermissions(this, STORAGE_PERMISSIONS, REQUEST_STORAGE_PERMISSION);
        }
    }

    /**
     * 弹出选择弹窗：拍照 / 从相册选取
     */
    private void showImageSelectDialog() {
        // 先检查存储权限
        boolean hasStoragePermission = true;
        for (String perm : STORAGE_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                hasStoragePermission = false;
                break;
            }
        }

        if (!hasStoragePermission) {
            // 引导用户开启存储权限
            new AlertDialog.Builder(this)
                    .setTitle("需要存储权限")
                    .setMessage("访问相册和保存照片需要存储权限，请授予权限")
                    .setPositiveButton("去开启", (dialog, which) -> {
                        ActivityCompat.requestPermissions(this, STORAGE_PERMISSIONS, REQUEST_STORAGE_PERMISSION);
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }

        // 权限已授予，显示选择弹窗
        new AlertDialog.Builder(this)
                .setTitle("选择图片方式")
                .setItems(new String[]{"拍照", "从相册选取"}, (dialog, which) -> {
                    if (which == 0) {
                        // 检查相机权限
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                                != PackageManager.PERMISSION_GRANTED) {
                            ActivityCompat.requestPermissions(this,
                                    new String[]{Manifest.permission.CAMERA},
                                    REQUEST_CAMERA_PERMISSION);
                            return;
                        }
                        // 检查相机是否准备好
                        if (cameraUtils != null && cameraUtils.isCameraReady()) {
                            takePhoto();
                        } else {
                            Toast.makeText(this, "相机正在初始化，请稍等", Toast.LENGTH_SHORT).show();
                            // 延迟重试
                            new Handler().postDelayed(() -> {
                                if (cameraUtils.isCameraReady()) {
                                    takePhoto();
                                } else {
                                    Toast.makeText(this, "相机初始化失败，无法拍照", Toast.LENGTH_SHORT).show();
                                }
                            }, 1000);
                        }
                    } else {
                        openAlbum();
                    }
                })
                .setCancelable(true)
                .show();
    }

    /**
     * 打开系统相册（修复：添加Intent Flag）
     */
    private void openAlbum() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); // 授予临时读取权限
        startActivityForResult(intent, PICK_IMAGE_FROM_ALBUM);
    }

    // 拍照功能
    private void takePhoto() {
        cameraUtils.takePhoto(new CameraUtils.PhotoCallback() {
            @Override
            public void onPhotoSaved(Uri uri) {
                Toast.makeText(MainActivity.this, "照片已保存", Toast.LENGTH_SHORT).show();
                handleSelectedImage(uri);
            }

            @Override
            public void onError(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    /**
     * 统一处理选中的图片
     */
    private void handleSelectedImage(Uri imageUri) {
        Log.d("ImageSelect", "选中的图片Uri: " + imageUri);
        Toast.makeText(this, "已选择图片", Toast.LENGTH_SHORT).show();

        // 修复：添加错误处理
        Glide.with(this)
                .load(imageUri)
                .centerCrop()
                .error(android.R.drawable.ic_menu_gallery) // 加载失败显示默认图片
                .into(ivPreview);
    }

    /**
     * 初始化曲线图（原有逻辑保留）
     */
    private void initChart() {
        chart.setTouchEnabled(true);
        chart.setDragEnabled(true);
        chart.setScaleEnabled(true);
        chart.setPinchZoom(true);
        chart.setDoubleTapToZoomEnabled(true);
        chart.setDrawGridBackground(false);

        Description description = new Description();
        description.setText("温湿度实时曲线");
        description.setTextSize(12f);
        chart.setDescription(description);

        XAxis xAxis = chart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setDrawGridLines(false);
        xAxis.setGranularity(1f);
        xAxis.setTextSize(10f);
        xAxis.setAxisMinimum(0f);
        xAxis.setAxisMaximum(MAX_POINTS);

        com.github.mikephil.charting.components.YAxis leftAxis = chart.getAxisLeft();
        leftAxis.setDrawGridLines(true);
        leftAxis.setGridColor(0x33000000);
        leftAxis.setAxisMinimum(0f);
        leftAxis.setAxisMaximum(100f);
        leftAxis.setTextSize(10f);
        chart.getAxisRight().setEnabled(false);

        chart.getLegend().setEnabled(true);
        chart.getLegend().setTextSize(12f);
        chart.getLegend().setVerticalAlignment(com.github.mikephil.charting.components.Legend.LegendVerticalAlignment.TOP);
        chart.getLegend().setHorizontalAlignment(com.github.mikephil.charting.components.Legend.LegendHorizontalAlignment.RIGHT);
        chart.getLegend().setOrientation(com.github.mikephil.charting.components.Legend.LegendOrientation.HORIZONTAL);
        chart.getLegend().setDrawInside(false);

        LineDataSet tempSet = new LineDataSet(tempEntries, "温度(℃)");
        tempSet.setColor(0xFFFF5252);
        tempSet.setLineWidth(2.5f);
        tempSet.setDrawValues(false);
        tempSet.setDrawCircles(true);
        tempSet.setCircleColor(0xFFFF5252);
        tempSet.setCircleRadius(3f);
        tempSet.setCircleHoleRadius(1.5f);
        tempSet.setMode(LineDataSet.Mode.CUBIC_BEZIER);
        tempSet.setCubicIntensity(0.2f);

        LineDataSet humiditySet = new LineDataSet(humidityEntries, "湿度(%)");
        humiditySet.setColor(0xFF4CAF50);
        humiditySet.setLineWidth(2.5f);
        humiditySet.setDrawValues(false);
        humiditySet.setDrawCircles(true);
        humiditySet.setCircleColor(0xFF4CAF50);
        humiditySet.setCircleRadius(3f);
        humiditySet.setCircleHoleRadius(1.5f);
        humiditySet.setMode(LineDataSet.Mode.CUBIC_BEZIER);
        humiditySet.setCubicIntensity(0.2f);

        List<ILineDataSet> dataSets = new ArrayList<>();
        dataSets.add(tempSet);
        dataSets.add(humiditySet);
        LineData lineData = new LineData(dataSets);
        chart.setData(lineData);
        chart.invalidate();
    }

    /**
     * 检查蓝牙状态和权限（原有逻辑保留）
     */
    private void checkBluetoothAndPermissions() {
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "手机不支持蓝牙", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        if (!bluetoothAdapter.isEnabled()) {
            Toast.makeText(this, "请开启蓝牙", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        String[] permissions;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions = new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            };
        } else {
            permissions = new String[]{
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_ADMIN,
                    Manifest.permission.ACCESS_FINE_LOCATION
            };
        }

        boolean needRequest = false;
        for (String perm : permissions) {
            if (ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                needRequest = true;
                break;
            }
        }
        if (needRequest) {
            ActivityCompat.requestPermissions(this, permissions, PERMISSION_REQUEST_CODE);
        } else {
            startDeviceListActivity();
        }
    }

    /**
     * 跳转到设备选择页面（原有逻辑保留）
     */
    private void startDeviceListActivity() {
        Intent intent = new Intent(this, DeviceListActivity.class);
        startActivityForResult(intent, REQUEST_DEVICE_LIST);
    }

    /**
     * 结果处理（原有逻辑保留）
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_DEVICE_LIST && resultCode == RESULT_OK) {
            if (data != null) {
                deviceMac = data.getStringExtra("DEVICE_MAC");
                if (deviceMac == null || deviceMac.isEmpty()) {
                    tvStatus.setText("未获取到设备MAC地址");
                    tvStatus.setTextColor(0xFFFF4444);
                    return;
                }
                connectBluetoothModule(deviceMac);
            }
        }
        else if (requestCode == PICK_IMAGE_FROM_ALBUM && resultCode == RESULT_OK && data != null) {
            Uri selectedImageUri = data.getData();
            if (selectedImageUri != null) {
                handleSelectedImage(selectedImageUri);
            } else {
                Toast.makeText(this, "未选择图片", Toast.LENGTH_SHORT).show();
            }
        }
        else if (requestCode == REQUEST_DEVICE_LIST) {
            tvStatus.setText("未选择蓝牙设备");
            tvStatus.setTextColor(0xFFFF4444);
        }
    }

    /**
     * 连接蓝牙模块（原有逻辑保留）
     */
    private void connectBluetoothModule(String macAddress) {
        new Thread(() -> {
            try {
                BluetoothDevice device = bluetoothAdapter.getRemoteDevice(macAddress);
                if (device == null) {
                    handler.post(() -> {
                        tvStatus.setText("未找到蓝牙设备：" + macAddress);
                        tvStatus.setTextColor(0xFFFF4444);
                    });
                    return;
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    return;
                }

                bluetoothSocket = device.createRfcommSocketToServiceRecord(UUID_SPP);
                if (bluetoothAdapter.isDiscovering()) {
                    bluetoothAdapter.cancelDiscovery();
                }
                bluetoothSocket.connect();

                inputStream = bluetoothSocket.getInputStream();
                handler.post(() -> {
                    tvStatus.setText("已连接linvor模块：" + device.getName() + "（" + macAddress + "）");
                    tvStatus.setTextColor(0xFF4CAF50);
                });

                readBluetoothData();

            } catch (IOException e) {
                handler.post(() -> {
                    tvStatus.setText("蓝牙连接失败：" + e.getMessage());
                    tvStatus.setTextColor(0xFFFF4444);
                });
                if (bluetoothSocket != null) {
                    try {
                        bluetoothSocket.close();
                    } catch (IOException ex) {
                        ex.printStackTrace();
                    }
                }
            }
        }).start();
    }

    /**
     * 读取蓝牙数据（原有逻辑保留）
     */
    private void readBluetoothData() {
        new Thread(() -> {
            byte[] bufferByte = new byte[1024];
            int bytesRead;
            while (bluetoothSocket != null && bluetoothSocket.isConnected()) {
                try {
                    bytesRead = inputStream.read(bufferByte);
                    if (bytesRead > 0) {
                        for (int i = 0; i < bytesRead; i++) {
                            String hex = String.format("%02X", bufferByte[i]);
                            buffer.add(hex);
                        }

                        parseDataFrame();

                        if (buffer.size() > 100) {
                            buffer = buffer.subList(buffer.size() - 50, buffer.size());
                        }
                    }
                } catch (IOException e) {
                    handler.post(() -> {
                        tvStatus.setText("数据读取失败：" + e.getMessage());
                    });
                    break;
                }
            }
        }).start();
    }

    /**
     * 解析温湿度数据（原有逻辑保留）
     */
    private void parseDataFrame() {
        while (buffer.size() >= 9) {
            int frameStart = -1;
            for (int i = 0; i <= buffer.size() - 5; i++) {
                if (buffer.get(i).equals("BB") &&
                        buffer.get(i+1).equals("FF") &&
                        buffer.get(i+2).equals("06") &&
                        buffer.get(i+3).equals("00") &&
                        buffer.get(i+4).equals("03")) {
                    frameStart = i;
                    break;
                }
            }

            if (frameStart == -1) {
                buffer.remove(0);
                continue;
            }

            List<String> frame = buffer.subList(frameStart, frameStart + 9);
            buffer = buffer.subList(frameStart + 9, buffer.size());

            try {
                int humiLow = Integer.parseInt(frame.get(5), 16);
                int humiHigh = Integer.parseInt(frame.get(6), 16);
                int tempLow = Integer.parseInt(frame.get(7), 16);
                int tempHigh = Integer.parseInt(frame.get(8), 16);

                int humiRaw = (humiHigh << 8) | humiLow;
                int tempRaw = (tempHigh << 8) | tempLow;

                double temperature = tempRaw * 0.01 - 42.0;
                double humidityLinear = -4.0 + 0.0405 * humiRaw - 2.8e-6 * (humiRaw * humiRaw);
                double humidity = humidityLinear + (temperature - 25.0) * (0.01 + 0.00008 * humiRaw);

                double finalTemp = Math.max(-40.0, Math.min(123.8, temperature));
                finalTemp = Math.round(finalTemp * 10) / 10.0;

                double finalHumi = Math.max(0.0, Math.min(100.0, humidity));
                finalHumi = Math.round(finalHumi * 10) / 10.0;

                double finalTempFinal = finalTemp;
                double finalHumiFinal = finalHumi;
                handler.post(() -> {
                    tvTemp.setText("温度：" + finalTempFinal + " ℃");
                    tvHumidity.setText("湿度：" + finalHumiFinal + " %");

                    tempEntries.add(new Entry(xValue, (float) finalTempFinal));
                    humidityEntries.add(new Entry(xValue, (float) finalHumiFinal));

                    if (tempEntries.size() > MAX_POINTS) {
                        tempEntries.remove(0);
                        humidityEntries.remove(0);
                        chart.getXAxis().setAxisMinimum(xValue - MAX_POINTS + 1);
                        chart.getXAxis().setAxisMaximum(xValue + 1);
                    }

                    LineData data = chart.getData();
                    if (data != null) {
                        ((LineDataSet) data.getDataSetByIndex(0)).setValues(tempEntries);
                        ((LineDataSet) data.getDataSetByIndex(1)).setValues(humidityEntries);
                        data.notifyDataChanged();
                        chart.notifyDataSetChanged();
                        chart.invalidate();
                    }

                    xValue += 1f;
                });

            } catch (Exception e) {
                handler.post(() -> {
                    tvStatus.setText("数据解析失败：" + e.getMessage());
                });
            }
        }
    }

    /**
     * 权限申请回调（修复：完善存储权限处理）
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);

        // 蓝牙权限
        if (requestCode == PERMISSION_REQUEST_CODE) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                startDeviceListActivity();
            } else {
                Toast.makeText(this, "请授予蓝牙权限", Toast.LENGTH_LONG).show();
                finish();
            }
        }
        // 相机权限
        else if (requestCode == REQUEST_CAMERA_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "相机权限已授予，可正常拍照", Toast.LENGTH_SHORT).show();
                // 重新初始化相机
                if (cameraUtils != null) {
                    new Handler().postDelayed(() -> {
                        if (!cameraUtils.isCameraReady()) {
                            Toast.makeText(this, "相机正在重新初始化...", Toast.LENGTH_SHORT).show();
                        }
                    }, 500);
                }
            } else {
                // 引导用户手动开启权限
                new AlertDialog.Builder(this)
                        .setTitle("相机权限被拒绝")
                        .setMessage("拍照功能需要相机权限，请前往设置开启")
                        .setPositiveButton("去设置", (dialog, which) -> {
                            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                            Uri uri = Uri.fromParts("package", getPackageName(), null);
                            intent.setData(uri);
                            startActivity(intent);
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        }
        // 存储权限
        else if (requestCode == REQUEST_STORAGE_PERMISSION) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                Toast.makeText(this, "存储权限已授予，可访问相册", Toast.LENGTH_SHORT).show();
            } else {
                // 引导用户手动开启权限
                new AlertDialog.Builder(this)
                        .setTitle("存储权限被拒绝")
                        .setMessage("访问相册和保存照片需要存储权限，请前往设置开启")
                        .setPositiveButton("去设置", (dialog, which) -> {
                            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                            Uri uri = Uri.fromParts("package", getPackageName(), null);
                            intent.setData(uri);
                            startActivity(intent);
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        }
    }

    /**
     * 释放资源（原有逻辑保留）
     */
    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            if (inputStream != null) {
                inputStream.close();
            }
            if (bluetoothSocket != null) {
                bluetoothSocket.close();
            }
            if (cameraUtils != null) {
                cameraUtils.release();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
}