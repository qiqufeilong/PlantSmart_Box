package com.example.bluetooth_temp_perception;

import android.util.Base64;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Qwen多模态API调用工具类
 * 用于植物图片识别
 */
public class QwenApiUtils {
    private static final String TAG = "QwenApiUtils";
    // 替换为你的DashScope API Key
    private static final String API_KEY = "sk-f176a1988c9e474ead8035f923e19fef";
    private static final String API_URL = "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation";

    private final OkHttpClient okHttpClient;
    private final Gson gson;

    // 植物识别结果实体类
    public static class PlantRecognitionResult {
        public boolean success;
        public String errorMsg;
        public String plantName;       // 植物名称
        public String growthStatus;    // 生长状态
        public String wateringAdvice;  // 浇水建议
        public String fertilizingAdvice; // 施肥建议
        public String otherAdvice;     // 其他建议
    }

    public QwenApiUtils() {
        // 初始化OkHttp客户端
        okHttpClient = new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .build();
        gson = new Gson();
    }

    /**
     * 将图片文件转为Base64编码
     */
    private String imageToBase64(File imageFile) {
        try {
            InputStream inputStream = new FileInputStream(imageFile);
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];
            int length;
            while ((length = inputStream.read(buffer)) != -1) {
                outputStream.write(buffer, 0, length);
            }
            // 编码为Base64
            byte[] imageBytes = outputStream.toByteArray();
            String base64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP);
            inputStream.close();
            outputStream.close();
            return base64;
        } catch (Exception e) {
            Log.e(TAG, "图片转Base64失败: " + e.getMessage());
            return "";
        }
    }

    /**
     * 调用Qwen API识别植物
     * @param imageFile 植物图片文件
     * @return 识别结果
     */
    public PlantRecognitionResult recognizePlant(File imageFile) {
        PlantRecognitionResult result = new PlantRecognitionResult();

        // 检查文件
        if (!imageFile.exists() || !imageFile.isFile()) {
            result.success = false;
            result.errorMsg = "图片文件不存在";
            return result;
        }

        // 图片转Base64
        String imageBase64 = imageToBase64(imageFile);
        if (imageBase64.isEmpty()) {
            result.success = false;
            result.errorMsg = "图片编码失败";
            return result;
        }

        // 构建API请求参数
        JsonObject requestBody = new JsonObject();
        requestBody.addProperty("model", "qwen-vl-plus");
        requestBody.addProperty("result_format", "message");
        requestBody.addProperty("temperature", 0.3);
        requestBody.addProperty("max_tokens", 1000);

        // 构建messages
        JsonObject messages = new JsonObject();
        JsonObject content = new JsonObject();

        // 图片内容
        JsonObject imageContent = new JsonObject();
        imageContent.addProperty("image", "data:image/jpeg;base64," + imageBase64);

        // 提示词
        JsonObject textContent = new JsonObject();
        // 替换原来的文本块语法，使用Java 8兼容的字符串拼接
        String prompt =
                "请分析这张图片中的植物，按照以下格式返回JSON数据：\n" +
                        "{\n" +
                        "  \"plantName\": \"植物名称\",\n" +
                        "  \"growthStatus\": \"生长状态评估（健康、缺水、缺肥、有病虫害等）\",\n" +
                        "  \"wateringAdvice\": \"浇水建议（频率、水量等）\",\n" +
                        "  \"fertilizingAdvice\": \"施肥建议（肥料类型、频率等）\",\n" +
                        "  \"otherAdvice\": \"其他养护建议\"\n" +
                        "}\n" +
                        "请只返回JSON数据，不要添加任何额外文字。";
        textContent.addProperty("text", prompt);

        // 组装content
        JsonObject[] contentArray = {imageContent, textContent};
        requestBody.add("messages", gson.toJsonTree(contentArray));

        try {
            // 构建请求
            Request request = new Request.Builder()
                    .url(API_URL)
                    .addHeader("Authorization", "Bearer " + API_KEY)
                    .addHeader("Content-Type", "application/json")
                    .post(RequestBody.create(
                            MediaType.parse("application/json; charset=utf-8"),
                            gson.toJson(requestBody)
                    ))
                    .build();

            // 执行请求
            Response response = okHttpClient.newCall(request).execute();
            if (!response.isSuccessful()) {
                result.success = false;
                result.errorMsg = "API调用失败: " + response.code() + " " + response.message();
                return result;
            }

            // 解析响应
            String responseBody = response.body().string();
            Log.d(TAG, "API响应: " + responseBody);

            // 解析返回结果
            JsonObject responseJson = gson.fromJson(responseBody, JsonObject.class);
            if (responseJson.has("output")) {
                JsonObject output = responseJson.getAsJsonObject("output");
                if (output.has("choices")) {
                    JsonObject choice = output.getAsJsonArray("choices").get(0).getAsJsonObject();
                    if (choice.has("message")) {
                        JsonObject message = choice.getAsJsonObject("message");
                        String contentStr = message.get("content").getAsString();

                        // 解析植物信息
                        PlantInfo plantInfo = gson.fromJson(contentStr, PlantInfo.class);
                        result.success = true;
                        result.plantName = plantInfo.plantName;
                        result.growthStatus = plantInfo.growthStatus;
                        result.wateringAdvice = plantInfo.wateringAdvice;
                        result.fertilizingAdvice = plantInfo.fertilizingAdvice;
                        result.otherAdvice = plantInfo.otherAdvice;
                    }
                }
            }

            if (!result.success) {
                result.errorMsg = "解析响应失败";
            }

        } catch (IOException e) {
            Log.e(TAG, "API调用异常: " + e.getMessage());
            result.success = false;
            result.errorMsg = "网络异常: " + e.getMessage();
        } catch (Exception e) {
            Log.e(TAG, "解析结果异常: " + e.getMessage());
            result.success = false;
            result.errorMsg = "解析结果失败: " + e.getMessage();
        }

        return result;
    }

    // 内部类：解析植物信息
    private static class PlantInfo {
        public String plantName;
        public String growthStatus;
        public String wateringAdvice;
        public String fertilizingAdvice;
        public String otherAdvice;
    }
}