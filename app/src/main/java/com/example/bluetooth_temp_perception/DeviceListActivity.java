package com.example.bluetooth_temp_perception;

import android.Manifest;

import java.util.HashSet;
import java.util.Set;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

import java.util.ArrayList;
import java.util.List;

/**
 * 蓝牙设备扫描页面（适配荣耀设备）
 */
public class DeviceListActivity extends AppCompatActivity {
    // 调试标签
    private static final String TAG = "BluetoothScan";
    // 权限请求码
    private static final int REQUEST_CODE_ALL_BLUETOOTH_PERMISSIONS = 1002;
    private static final int REQUEST_CODE_BLUETOOTH_CONNECT = 1003;
    private static final int REQUEST_CODE_ENABLE_BLUETOOTH = 1001;
    // 设置页跳转请求码
    private static final int REQUEST_CODE_APP_SETTINGS = 1005;
    // 扫描超时时间（20秒）
    private static final int SCAN_TIMEOUT_MS = 20000;
    private final Set<String> deviceMacSet = new HashSet<>(); // 用于MAC地址去重

    // UI控件
    private ListView lvDevices;
    private TextView tvScanningTip;

    // 蓝牙相关
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothLeScanner bluetoothLeScanner; // BLE扫描器
    private final List<BluetoothDevice> deviceList = new ArrayList<>();
    private final List<String> deviceNameList = new ArrayList<>();

    // 工具类
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private int scanRetryCount = 0; // 扫描重试次数
    private boolean isBleScanStarted = false; // BLE扫描标记

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_device_list);

        // 初始化UI
        initView();
        // 注册蓝牙广播接收器（经典蓝牙扫描用）
        registerBluetoothReceiver();
        // 初始化蓝牙适配器
        initBluetoothAdapter();
        // 延迟100ms启动扫描（避免页面加载冲突）
        mainHandler.postDelayed(this::checkPermissionsAndStartScan, 100);
        // 设置扫描超时逻辑
        setScanTimeoutLogic();
    }

    /**
     * 初始化UI控件
     */
    private void initView() {
        lvDevices = findViewById(R.id.lv_devices);
        tvScanningTip = findViewById(R.id.tv_scanning_tip);

        // 设备列表适配器
        ArrayAdapter<String> deviceAdapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_list_item_1,
                deviceNameList
        );
        lvDevices.setAdapter(deviceAdapter);

        // 列表项点击事件（返回选中设备的MAC地址）
        lvDevices.setOnItemClickListener((parent, view, position, id) -> {
            if (position < deviceList.size()) {
                BluetoothDevice selectedDevice = deviceList.get(position);
                returnDeviceMac(selectedDevice.getAddress());
            }
        });

        tvScanningTip.setText("正在初始化蓝牙扫描...");
    }

    /**
     * 初始化蓝牙适配器（兼容BLE）
     */
    private void initBluetoothAdapter() {
        // 获取蓝牙管理器
        BluetoothManager bluetoothManager = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        if (bluetoothManager == null) {
            Toast.makeText(this, "设备不支持蓝牙功能", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        bluetoothAdapter = bluetoothManager.getAdapter();
        // 检查设备是否支持蓝牙
        if (bluetoothAdapter == null) {
            Toast.makeText(this, "当前设备无蓝牙模块", Toast.LENGTH_LONG).show();
            finish();
        } else {
            // 获取BLE扫描器（Android 5.0+）
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                bluetoothLeScanner = bluetoothAdapter.getBluetoothLeScanner();
            }
            // 检查蓝牙是否开启
            checkBluetoothEnabled();
        }
    }

    /**
     * 检查蓝牙是否开启，未开启则请求开启
     */
    private void checkBluetoothEnabled() {
        if (!bluetoothAdapter.isEnabled()) {
            requestEnableBluetooth();
        }
    }

    /**
     * 请求开启蓝牙（修复权限检查）
     */
    private void requestEnableBluetooth() {
        // Android 12+ 开启蓝牙需要BLUETOOTH_CONNECT权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                // 权限未授予，先申请
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.BLUETOOTH_CONNECT},
                        REQUEST_CODE_BLUETOOTH_CONNECT
                );
                return;
            }
        }

        // 权限已授予，请求开启蓝牙
        Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
        startActivityForResult(enableBtIntent, REQUEST_CODE_ENABLE_BLUETOOTH);
    }

    private void checkPermissionsAndStartScan() {
        List<String> missingPermissions = getMissingBluetoothPermissions();

        if (missingPermissions.isEmpty()) {
            // 重点修改：优先启动经典蓝牙扫描（因为linvor是经典蓝牙设备）
            startClassicBluetoothScan();
        } else {
            ActivityCompat.requestPermissions(
                    this,
                    missingPermissions.toArray(new String[0]),
                    REQUEST_CODE_ALL_BLUETOOTH_PERMISSIONS
            );
        }
    }

    /**
     * 获取缺失的蓝牙权限（移除ADVERTISE权限）
     */
    private List<String> getMissingBluetoothPermissions() {
        List<String> missingPermissions = new ArrayList<>();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Android 12+权限（仅保留扫描和连接）
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                missingPermissions.add(Manifest.permission.BLUETOOTH_SCAN);
            }
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missingPermissions.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        } else {
            // 低版本权限（位置权限）
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                missingPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION);
            }
        }

        return missingPermissions;
    }

    /**
     * 启动BLE扫描（优先）
     */
    private void startBleScan() {
        // 检查BLE支持
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP || bluetoothLeScanner == null) {
            tvScanningTip.setText("设备不支持BLE，使用经典蓝牙扫描");
            startClassicBluetoothScan();
            return;
        }

        // 检查扫描权限
        if (!checkScanPermission()) {
            Toast.makeText(this, "蓝牙扫描权限缺失，无法启动扫描", Toast.LENGTH_LONG).show();
            return;
        }

        try {
            // BLE扫描设置（适配荣耀设备）
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY) // 低延迟模式
                    .build();
            // 扫描所有BLE设备
            List<ScanFilter> filters = new ArrayList<>();
            bluetoothLeScanner.startScan(filters, settings, scanCallback);
            isBleScanStarted = true;
            tvScanningTip.setText("BLE扫描已启动（20秒超时），正在搜索设备...");
            Log.d(TAG, "BLE扫描启动成功");
        } catch (SecurityException e) {
            Log.e(TAG, "BLE扫描权限错误", e);
            // 回退到经典蓝牙扫描
            startClassicBluetoothScan();
        }
    }

    /**
     * BLE扫描回调
     */
    private final ScanCallback scanCallback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            super.onScanResult(callbackType, result);
            BluetoothDevice device = result.getDevice();
            // 处理发现的设备
            handleFoundDevice(device);
        }

        @Override
        public void onScanFailed(int errorCode) {
            super.onScanFailed(errorCode);
            Log.e(TAG, "BLE扫描失败，错误码：" + errorCode);
            tvScanningTip.setText("BLE扫描失败，切换到经典蓝牙扫描...");
            // 回退到经典蓝牙扫描
            startClassicBluetoothScan();
        }
    };

    private void startClassicBluetoothScan() {
        // 补充：检查经典蓝牙必须的BLUETOOTH_ADMIN权限
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.BLUETOOTH_ADMIN},
                    1004 // 新增请求码
            );
            return;
        }

        // 原有逻辑保持不变
        if (!checkScanPermission()) {
            Toast.makeText(this, "蓝牙扫描权限缺失，无法启动扫描", Toast.LENGTH_LONG).show();
            return;
        }

        if (bluetoothAdapter == null || !bluetoothAdapter.isEnabled()) {
            tvScanningTip.setText("蓝牙未开启，无法启动扫描");
            scanRetryCount = 0;
            return;
        }

        if (bluetoothAdapter.isDiscovering()) {
            bluetoothAdapter.cancelDiscovery();
            Log.d(TAG, "停止已有蓝牙扫描");
            mainHandler.postDelayed(this::startDiscoveryWithRetry, 500);
        } else {
            startDiscoveryWithRetry();
        }
    }

    /**
     * 经典蓝牙扫描启动失败重试（最多3次）
     */
    private void startDiscoveryWithRetry() {
        // 超过重试次数，停止重试并引导用户
        if (scanRetryCount >= 3) {
            tvScanningTip.setText("扫描启动失败（已重试3次）");
            Log.e(TAG, "蓝牙扫描启动失败，已重试3次");
            scanRetryCount = 0;
            // 显示荣耀设备权限引导
            showHonorBluetoothPermissionGuide();
            return;
        }

        // 实时检查扫描权限
        if (!checkScanPermission()) {
            Toast.makeText(this, "缺少蓝牙扫描权限", Toast.LENGTH_LONG).show();
            scanRetryCount = 0;
            return;
        }

        // 启动扫描
        boolean scanStarted = bluetoothAdapter.startDiscovery();
        if (scanStarted) {
            tvScanningTip.setText("经典蓝牙扫描已启动（20秒超时），正在搜索设备...");
            Log.d(TAG, "蓝牙扫描启动成功（第" + (scanRetryCount + 1) + "次）");
            scanRetryCount = 0;
        } else {
            scanRetryCount++;
            Log.e(TAG, "蓝牙扫描启动失败，正在重试（第" + scanRetryCount + "次）");
            tvScanningTip.setText("扫描启动失败，重试中（" + scanRetryCount + "/3）...");
            // 延迟1秒重试
            mainHandler.postDelayed(this::startDiscoveryWithRetry, 1000);
        }
    }

    /**
     * 检查扫描权限（实时检查）
     */
    private boolean checkScanPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
        } else {
            return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        }
    }

    /**
     * 设置扫描超时逻辑
     */
    private void setScanTimeoutLogic() {
        mainHandler.postDelayed(() -> {
            Log.d(TAG, "扫描超时，已发现设备数：" + deviceList.size());
            if (deviceList.isEmpty()) {
                tvScanningTip.setText("扫描超时，未发现蓝牙设备（请检查模块是否可发现）");
                stopAllScan();
            }
        }, SCAN_TIMEOUT_MS);
    }

    /**
     * 停止所有扫描（BLE+经典蓝牙）
     */
    private void stopAllScan() {
        // 停止BLE扫描
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && bluetoothLeScanner != null && isBleScanStarted) {
            try {
                bluetoothLeScanner.stopScan(scanCallback);
                isBleScanStarted = false;
            } catch (SecurityException e) {
                Log.e(TAG, "停止BLE扫描失败", e);
            }
        }
/// 停止经典蓝牙扫描
        if (bluetoothAdapter != null) {
            boolean isDiscovering = false;
            try {
                // 先安全检查是否正在扫描（分版本做权限检查）
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                        isDiscovering = bluetoothAdapter.isDiscovering();
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED) {
                        isDiscovering = bluetoothAdapter.isDiscovering();
                    }
                } else {
                    // 低版本无需动态权限
                    isDiscovering = bluetoothAdapter.isDiscovering();
                }

                // 只有确认正在扫描，才尝试停止
                if (isDiscovering) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                            bluetoothAdapter.cancelDiscovery();
                        }
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADMIN) == PackageManager.PERMISSION_GRANTED) {
                            bluetoothAdapter.cancelDiscovery();
                        }
                    } else {
                        bluetoothAdapter.cancelDiscovery();
                    }
                    Log.d(TAG, "停止经典蓝牙扫描");
                }
            } catch (SecurityException e) {
                // 捕获所有权限相关异常，避免崩溃
                Log.e(TAG, "检查/停止蓝牙扫描失败：权限不足", e);
            }
        }
    }

    /**
     * 注册蓝牙广播接收器（经典蓝牙用）
     */
    private void registerBluetoothReceiver() {
        IntentFilter filter = new IntentFilter();
        filter.addAction(BluetoothDevice.ACTION_FOUND); // 发现设备
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED); // 扫描开始
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED); // 扫描结束
        registerReceiver(bluetoothReceiver, filter);
        Log.d(TAG, "蓝牙广播接收器已注册");
    }

    /**
     * 蓝牙广播接收器（处理经典蓝牙扫描结果）
     */
    private final BroadcastReceiver bluetoothReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;

            Log.d(TAG, "收到蓝牙广播：" + action);

            switch (action) {
                case BluetoothAdapter.ACTION_DISCOVERY_STARTED:
                    mainHandler.post(() -> tvScanningTip.setText("经典蓝牙扫描中...已发现设备：0"));
                    break;
                case BluetoothDevice.ACTION_FOUND:
                    BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (device != null) {
                        // ======== 核心修复：添加权限检查 ========
                        String devName = "未知";
                        try {
                            // Android 12+ 需要 BLUETOOTH_CONNECT 权限才能获取设备名称
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                if (ActivityCompat.checkSelfPermission(DeviceListActivity.this,
                                        Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                                    devName = device.getName() == null ? "未知" : device.getName();
                                } else {
                                    // 无权限时，只显示MAC地址，不获取名称
                                    devName = "无权限获取名称";
                                }
                            } else {
                                // 低版本无需单独检查CONNECT权限
                                devName = device.getName() == null ? "未知" : device.getName();
                            }
                        } catch (SecurityException e) {
                            // 捕获权限异常，避免崩溃
                            Log.e(TAG, "获取设备名称权限异常", e);
                            devName = "权限异常";
                        }

                        // 打印设备信息（包含MAC，方便识别linvor）
                        Log.d(TAG, "经典蓝牙发现设备：名称=" + devName + "，MAC=" + device.getAddress());
                        handleFoundDevice(device);
                    }
                    break;
                case BluetoothAdapter.ACTION_DISCOVERY_FINISHED:
                    mainHandler.post(() -> {
                        if (deviceList.isEmpty()) {
                            tvScanningTip.setText("扫描完成，未发现蓝牙设备（请检查模块）");
                        } else {
                            tvScanningTip.setText("扫描完成，共发现" + deviceList.size() + "个设备");
                        }
                        Log.d(TAG, "扫描结束，总发现设备数：" + deviceList.size());
                    });
                    break;
            }
        }
    };

    /**
     * 统一处理发现的蓝牙设备（移除linvor自动匹配）
     */
    private void handleFoundDevice(BluetoothDevice device) {
        // 检查连接权限（Android 12+）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                return;
            }
        }

        String macAddress = device.getAddress();
        // 使用MAC地址去重，避免重复添加
        if (macAddress == null || deviceMacSet.contains(macAddress)) {
            return;
        }

        mainHandler.post(() -> {
            deviceMacSet.add(macAddress);
            deviceList.add(device);

            // 优化设备名称显示，让未知设备更易识别
            String deviceName = device.getName() == null ? "未知设备 - " + macAddress : device.getName();
            String deviceInfo = "名称：" + deviceName + " | MAC：" + macAddress;
            deviceNameList.add(deviceInfo);

            // 刷新列表
            ((ArrayAdapter<String>) lvDevices.getAdapter()).notifyDataSetChanged();
            tvScanningTip.setText("扫描中...已发现设备：" + deviceList.size());
            Log.d(TAG, "发现设备：" + deviceInfo);

            // 移除自动匹配linvor的逻辑，改为手动选择
            // 注释掉下面这部分代码
        /*
        if (deviceName != null && deviceName.toLowerCase().contains("linvor")) {
            stopAllScan();
            returnDeviceMac(device.getAddress());
        }
        */
        });
    }

    /**
     * 显示荣耀设备权限引导弹窗
     */
    private void showHonorBluetoothPermissionGuide() {
        new AlertDialog.Builder(this)
                .setTitle("荣耀设备权限提示")
                .setMessage("请在系统设置中开启本应用的「蓝牙访问权限」：\n设置 → 应用 → 蓝牙温湿度 → 权限 → 蓝牙 → 允许")
                .setPositiveButton("去设置", (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    Uri uri = Uri.fromParts("package", getPackageName(), null);
                    intent.setData(uri);
                    startActivityForResult(intent, REQUEST_CODE_APP_SETTINGS);
                })
                .setNegativeButton("取消", null)
                .setCancelable(false)
                .show();
    }

    /**
     * 返回选中设备的MAC地址给上一个页面（增加日志）
     */
    private void returnDeviceMac(String macAddress) {
        Log.d(TAG, "用户选择了设备：" + macAddress);
        Toast.makeText(this, "正在连接设备：" + macAddress, Toast.LENGTH_SHORT).show();

        Intent resultIntent = new Intent();
        resultIntent.putExtra("DEVICE_MAC", macAddress);
        setResult(RESULT_OK, resultIntent);
        finish();
    }
    /**
     * 检查是否勾选了"不再询问"（权限被永久拒绝）
     */
    private boolean isPermissionPermanentlyDenied(String permission) {
        return !ActivityCompat.shouldShowRequestPermissionRationale(this, permission);
    }

    /**
     * 权限申请结果回调
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        switch (requestCode) {
            case 1004:
                if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    startClassicBluetoothScan();
                } else {
                    Toast.makeText(this, "需要BLUETOOTH_ADMIN权限才能扫描经典蓝牙设备", Toast.LENGTH_LONG).show();
                }
                break;

            case REQUEST_CODE_ALL_BLUETOOTH_PERMISSIONS:
                // 检查所有权限是否授予
                boolean allGranted = true;
                for (int result : grantResults) {
                    if (result != PackageManager.PERMISSION_GRANTED) {
                        allGranted = false;
                        break;
                    }
                }
                if (allGranted) {
                    startBleScan();
                } else {
                    // 检查是否有权限被永久拒绝
                    boolean isPermanentDenied = false;
                    for (String permission : permissions) {
                        if (isPermissionPermanentlyDenied(permission)) {
                            isPermanentDenied = true;
                            break;
                        }
                    }
                    if (isPermanentDenied) {
                        showHonorBluetoothPermissionGuide();
                    } else {
                        Toast.makeText(this, "蓝牙权限被拒绝，无法扫描设备", Toast.LENGTH_LONG).show();
                        finish();
                    }
                }
                break;
            case REQUEST_CODE_BLUETOOTH_CONNECT:
                // 蓝牙连接权限申请结果
                if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    // 权限授予后，再次请求开启蓝牙
                    requestEnableBluetooth();
                } else {
                    if (isPermissionPermanentlyDenied(Manifest.permission.BLUETOOTH_CONNECT)) {
                        showHonorBluetoothPermissionGuide();
                    } else {
                        Toast.makeText(this, "需要蓝牙连接权限才能开启蓝牙", Toast.LENGTH_LONG).show();
                        finish();
                    }
                }
                break;
        }
    }

    /**
     * 蓝牙开启/设置页跳转结果回调
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CODE_ENABLE_BLUETOOTH) {
            if (resultCode == RESULT_OK) {
                // 蓝牙开启成功，启动扫描
                checkPermissionsAndStartScan();
            } else {
                Toast.makeText(this, "请开启蓝牙后重试", Toast.LENGTH_LONG).show();
                finish();
            }
        } else if (requestCode == REQUEST_CODE_APP_SETTINGS) {
            // 从设置页返回后，重新检查权限并启动扫描
            checkPermissionsAndStartScan();
            Toast.makeText(this, "权限已更新，重新启动扫描", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 页面销毁时释放资源
     */
    @Override
    protected void onDestroy() {
        super.onDestroy();
        // 停止所有扫描
        stopAllScan();
        // 注销广播接收器
        try {
            unregisterReceiver(bluetoothReceiver);
        } catch (IllegalArgumentException e) {
            Log.e(TAG, "广播接收器已注销", e);
        }
        // 清空所有延迟任务
        mainHandler.removeCallbacksAndMessages(null);
    }
}