package com.example.bluetooth_temp_perception;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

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

import android.Manifest;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Button;
import android.widget.Toast;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;

public class MainActivity extends AppCompatActivity {
    // SPP协议固定UUID（蓝牙串口）
    private static final UUID UUID_SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final int REQUEST_DEVICE_LIST = 1001;
    private static final int PERMISSION_REQUEST_CODE = 1000;

    private CameraUtils cameraUtils;
    private PreviewView previewView;
    private Button takePhotoBtn;
    private static final int REQUEST_CAMERA_PERMISSION = 2000;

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
    private static final int MAX_POINTS = 50; // 最多显示50个数据点

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // 绑定控件
        tvTemp = findViewById(R.id.tv_temp);
        tvHumidity = findViewById(R.id.tv_humidity);
        tvStatus = findViewById(R.id.tv_status);
        chart = findViewById(R.id.chart);

        // 初始化图表
        initChart();

        // 检查蓝牙+权限
        checkBluetoothAndPermissions();
        // 初始化相机相关控件
        previewView = findViewById(R.id.previewView);
        takePhotoBtn = findViewById(R.id.btn_take_photo);

        // 初始化相机工具类
        cameraUtils = new CameraUtils(this);

        // 检查相机权限并初始化相机
        checkCameraPermission();

        // 设置拍照按钮点击事件
        takePhotoBtn.setOnClickListener(v -> takePhoto());
    }

    // 检查相机权限
    private void checkCameraPermission() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA},
                    REQUEST_CAMERA_PERMISSION);
        } else {
            cameraUtils.startCamera(previewView);
        }
    }



    // 拍照功能
    private void takePhoto() {
        cameraUtils.takePhoto(new CameraUtils.PhotoCallback() {
            @Override
            public void onPhotoSaved(Uri uri) {
                Toast.makeText(MainActivity.this, "照片已保存: " + uri, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }



    /**
     * 初始化曲线图（美化版）
     */
    private void initChart() {
        // 基础配置
        chart.setTouchEnabled(true);
        chart.setDragEnabled(true);
        chart.setScaleEnabled(true);
        chart.setPinchZoom(true);
        chart.setDoubleTapToZoomEnabled(true);
        chart.setDrawGridBackground(false); // 关闭网格背景

        // 描述文本
        Description description = new Description();
        description.setText("温湿度实时曲线");
        description.setTextSize(12f);
        chart.setDescription(description);

        // X轴配置
        XAxis xAxis = chart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setDrawGridLines(false); // 关闭X轴网格线
        xAxis.setGranularity(1f); // 刻度间隔为1
        xAxis.setTextSize(10f);
        xAxis.setAxisMinimum(0f);
        xAxis.setAxisMaximum(MAX_POINTS); // 固定显示50个数据点

        // Y轴配置（左侧）
        com.github.mikephil.charting.components.YAxis leftAxis = chart.getAxisLeft();
        leftAxis.setDrawGridLines(true);
        leftAxis.setGridColor(0x33000000); // 浅灰色网格线
        leftAxis.setAxisMinimum(0f);
        leftAxis.setAxisMaximum(100f);
        leftAxis.setTextSize(10f);
        chart.getAxisRight().setEnabled(false); // 关闭右侧Y轴

        // 图例配置
        chart.getLegend().setEnabled(true);
        chart.getLegend().setTextSize(12f);
        chart.getLegend().setVerticalAlignment(com.github.mikephil.charting.components.Legend.LegendVerticalAlignment.TOP);
        chart.getLegend().setHorizontalAlignment(com.github.mikephil.charting.components.Legend.LegendHorizontalAlignment.RIGHT);
        chart.getLegend().setOrientation(com.github.mikephil.charting.components.Legend.LegendOrientation.HORIZONTAL);
        chart.getLegend().setDrawInside(false);

        // 温度曲线配置（红色平滑曲线）
        LineDataSet tempSet = new LineDataSet(tempEntries, "温度(℃)");
        tempSet.setColor(0xFFFF5252); // 亮红色
        tempSet.setLineWidth(2.5f);
        tempSet.setDrawValues(false);
        tempSet.setDrawCircles(true); // 显示数据点
        tempSet.setCircleColor(0xFFFF5252);
        tempSet.setCircleRadius(3f);
        tempSet.setCircleHoleRadius(1.5f);
        tempSet.setMode(LineDataSet.Mode.CUBIC_BEZIER); // 平滑曲线
        tempSet.setCubicIntensity(0.2f); // 平滑程度

        // 湿度曲线配置（绿色平滑曲线）
        LineDataSet humiditySet = new LineDataSet(humidityEntries, "湿度(%)");
        humiditySet.setColor(0xFF4CAF50); // 亮绿色
        humiditySet.setLineWidth(2.5f);
        humiditySet.setDrawValues(false);
        humiditySet.setDrawCircles(true); // 显示数据点
        humiditySet.setCircleColor(0xFF4CAF50);
        humiditySet.setCircleRadius(3f);
        humiditySet.setCircleHoleRadius(1.5f);
        humiditySet.setMode(LineDataSet.Mode.CUBIC_BEZIER); // 平滑曲线
        humiditySet.setCubicIntensity(0.2f); // 平滑程度

        // 绑定数据
        List<ILineDataSet> dataSets = new ArrayList<>();
        dataSets.add(tempSet);
        dataSets.add(humiditySet);
        LineData lineData = new LineData(dataSets);
        chart.setData(lineData);
        chart.invalidate();
    }

    /**
     * 检查蓝牙状态和权限
     */
    private void checkBluetoothAndPermissions() {
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        // 检查蓝牙是否可用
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

        // 动态申请权限（Android 6.0+）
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
            if (ActivityCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED) {
                needRequest = true;
                break;
            }
        }
        if (needRequest) {
            ActivityCompat.requestPermissions(this, permissions, PERMISSION_REQUEST_CODE);
        } else {
            // 权限已授予，跳转到设备列表页面
            startDeviceListActivity();
        }
    }

    /**
     * 跳转到设备选择页面
     */
    private void startDeviceListActivity() {
        Intent intent = new Intent(this, DeviceListActivity.class);
        startActivityForResult(intent, REQUEST_DEVICE_LIST);
    }

    /**
     * 设备选择页面返回结果处理
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_DEVICE_LIST && resultCode == RESULT_OK) {
            // 获取选中设备的MAC地址
            if (data != null) {
                deviceMac = data.getStringExtra("DEVICE_MAC");
                if (deviceMac == null || deviceMac.isEmpty()) {
                    tvStatus.setText("未获取到设备MAC地址");
                    tvStatus.setTextColor(0xFFFF4444);
                    return;
                }
                // 连接蓝牙模块
                connectBluetoothModule(deviceMac);
            }
        } else {
            tvStatus.setText("未选择蓝牙设备");
            tvStatus.setTextColor(0xFFFF4444);
        }
    }

    /**
     * 连接蓝牙从模块（linvor）
     */
    private void connectBluetoothModule(String macAddress) {
        new Thread(() -> {
            try {
                // 获取蓝牙设备（通过MAC地址）
                BluetoothDevice device = bluetoothAdapter.getRemoteDevice(macAddress);
                if (device == null) {
                    handler.post(() -> {
                        tvStatus.setText("未找到蓝牙设备：" + macAddress);
                        tvStatus.setTextColor(0xFFFF4444);
                    });
                    return;
                }

                // 申请连接权限（Android 12+）
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    return;
                }

                // 建立SPP连接
                bluetoothSocket = device.createRfcommSocketToServiceRecord(UUID_SPP);
                // 关闭扫描（避免干扰连接）
                if (bluetoothAdapter.isDiscovering()) {
                    bluetoothAdapter.cancelDiscovery();
                }
                bluetoothSocket.connect();

                // 连接成功，获取输入流
                inputStream = bluetoothSocket.getInputStream();
                handler.post(() -> {
                    tvStatus.setText("已连接linvor模块：" + device.getName() + "（" + macAddress + "）");
                    tvStatus.setTextColor(0xFF4CAF50);
                });

                // 循环读取数据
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
     * 读取蓝牙模块数据
     */
    private void readBluetoothData() {
        new Thread(() -> {
            byte[] bufferByte = new byte[1024];
            int bytesRead;
            while (bluetoothSocket != null && bluetoothSocket.isConnected()) {
                try {
                    // 读取字节数据
                    bytesRead = inputStream.read(bufferByte);
                    if (bytesRead > 0) {
                        // 字节转十六进制字符串
                        for (int i = 0; i < bytesRead; i++) {
                            String hex = String.format("%02X", bufferByte[i]);
                            buffer.add(hex);
                        }

                        // 解析数据帧
                        parseDataFrame();

                        // 限制缓冲区大小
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
     * 解析温湿度数据帧（复刻Python逻辑）
     */
    private void parseDataFrame() {
        while (buffer.size() >= 9) {
            // 查找帧头 BB FF 06 00 03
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

            // 提取完整帧
            List<String> frame = buffer.subList(frameStart, frameStart + 9);
            buffer = buffer.subList(frameStart + 9, buffer.size());

            try {
                // 解析字节
                int humiLow = Integer.parseInt(frame.get(5), 16);
                int humiHigh = Integer.parseInt(frame.get(6), 16);
                int tempLow = Integer.parseInt(frame.get(7), 16);
                int tempHigh = Integer.parseInt(frame.get(8), 16);

                int humiRaw = (humiHigh << 8) | humiLow;
                int tempRaw = (tempHigh << 8) | tempLow;

                // 温湿度计算公式
                double temperature = tempRaw * 0.01 - 42.0;
                double humidityLinear = -4.0 + 0.0405 * humiRaw - 2.8e-6 * (humiRaw * humiRaw);
                double humidity = humidityLinear + (temperature - 25.0) * (0.01 + 0.00008 * humiRaw);

                // 范围限制+四舍五入
                double finalTemp = Math.max(-40.0, Math.min(123.8, temperature));
                finalTemp = Math.round(finalTemp * 10) / 10.0;

                double finalHumi = Math.max(0.0, Math.min(100.0, humidity));
                finalHumi = Math.round(finalHumi * 10) / 10.0;

                // 更新UI和图表
                double finalTempFinal = finalTemp;
                double finalHumiFinal = finalHumi;
                handler.post(() -> {
                    // 显示数值
                    tvTemp.setText("温度：" + finalTempFinal + " ℃");
                    tvHumidity.setText("湿度：" + finalHumiFinal + " %");

                    // 更新曲线
                    tempEntries.add(new Entry(xValue, (float) finalTempFinal));
                    humidityEntries.add(new Entry(xValue, (float) finalHumiFinal));

                    // 限制数据点数量
                    if (tempEntries.size() > MAX_POINTS) {
                        tempEntries.remove(0);
                        humidityEntries.remove(0);
                        // 让X轴跟随最新数据滚动
                        chart.getXAxis().setAxisMinimum(xValue - MAX_POINTS + 1);
                        chart.getXAxis().setAxisMaximum(xValue + 1);
                    }

                    // 刷新图表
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
     * 权限申请回调
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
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
        if (requestCode == REQUEST_CAMERA_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                cameraUtils.startCamera(previewView);
            } else {
                Toast.makeText(this, "需要相机权限才能使用拍照功能", Toast.LENGTH_SHORT).show();
            }
        }
    }

    /**
     * 关闭蓝牙连接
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